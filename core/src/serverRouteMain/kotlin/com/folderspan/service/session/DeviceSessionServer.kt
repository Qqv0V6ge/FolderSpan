package com.folderspan.service.session

import com.folderspan.exception.AuthorityException
import com.folderspan.getSocketDevice
import com.folderspan.routes.RawHttpApiDispatcher
import com.folderspan.routes.evaluateDeviceConnect
import com.folderspan.service.data.AppendToFileRequest
import com.folderspan.service.data.CopyPathControlRequest
import com.folderspan.service.data.CopyPathRequest
import com.folderspan.service.data.CreateBookmarkRequest
import com.folderspan.service.data.CreateDirectoryRequest
import com.folderspan.service.data.CreateFileRequest
import com.folderspan.service.data.CreateFolderRequest
import com.folderspan.service.data.DeleteBookmarkRequest
import com.folderspan.service.data.DeleteDirectoryRequest
import com.folderspan.service.data.DeleteRequest
import com.folderspan.service.data.DeviceConnectRequest
import com.folderspan.service.data.DeviceConnectResponse
import com.folderspan.service.data.DeviceThemeRequest
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.data.EmptyRequest
import com.folderspan.service.data.GetFileByPathAndNameRequest
import com.folderspan.service.data.GetFileByPathRequest
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.PathExistsRequest
import com.folderspan.service.data.ReadBytesRequest
import com.folderspan.service.data.ReadFileLinesRequest
import com.folderspan.service.data.RenameRequest
import com.folderspan.service.data.ReorderBookmarksRequest
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.UpdateBookmarkRequest
import com.folderspan.service.data.WriteBytesStreamRequest
import com.folderspan.service.data.toSerializableResult
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageLiveEndpoint
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.newDeviceMessageId
import com.folderspan.ui.state.device.DeviceTokenFingerprint
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.ui.theme.toSerializable
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.TimeSource

private const val DEVICE_SESSION_FILE_READ_BLOCK_BYTES = 256 * 1024

internal class DeviceSessionServer(
    private val dispatcher: RawHttpApiDispatcher,
    private val channel: DeviceSessionByteChannel,
    private val remoteHost: String?,
    private val scope: CoroutineScope,
) {
    private val sessionPlan = DeviceSessionWindowPlan.fromMemory()
    private val writeLocks = HashMap<String, Mutex>()
    private val writeLocksMutex = Mutex()
    private val incomingWritesMutex = Mutex()
    private val fileStreamSlots = Semaphore(sessionPlan.maxFileStreams)
    private val transport = DeviceSessionTransport(
        channel = channel,
        sendPlan = sessionPlan,
        receivePlan = sessionPlan,
        isClient = false,
        onPing = {
            boundDeviceId?.let { deviceId -> dispatcher.deviceState.markRemoteDeviceConnected(deviceId) }
        },
    )
    private val controlEndpoint = DeviceSessionControlEndpoint(
        connection = transport.connection,
        role = DeviceSessionEndpointRole.Server,
        scope = scope,
        requestHandler = DeviceSessionRequestHandler(::dispatchRpc),
        onResponseSent = { _, response ->
            if (response.status == DEVICE_SESSION_RPC_UNAUTHORIZED && boundToken != null) {
                LogKit.w("设备会话未授权，发送 GOAWAY: remote=$remoteHost")
                transport.connection.goAway()
            }
        },
    )
    private val incomingWrites = HashMap<Int, IncomingWrite>()
    private val incomingMessageStreams = HashMap<Int, DeviceSessionIncomingStream>()
    private val controlAssembler = DeviceSessionControlAssembler()
    private var messageHandler: DeviceSessionMessageHandler? = null
    private var messageEndpointIdentity: DeviceMessageEndpointIdentity? = null
    @Volatile
    private var boundToken: String? = null
    @Volatile
    private var boundDeviceId: String? = null

    suspend fun run() {
        LogKit.i("设备会话服务端开始: remote=$remoteHost")
        val job = transport.start(scope)
        try {
            for (frame in transport.connection.incomingEvents) {
                handleFrame(frame)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            LogKit.e("device session server failed: ${error.message}", error)
            runCatching { transport.connection.goAway() }
        } finally {
            LogKit.i("设备会话服务端结束: remote=$remoteHost device=$boundDeviceId")
            cleanupMessageEndpoint()
            boundToken?.let { token ->
                boundDeviceId?.let { deviceId ->
                    dispatcher.deviceCertificateState.removeDeviceToken(deviceId)
                }
            }
            controlEndpoint.close()
            transport.close()
            job.cancel()
        }
    }

    private suspend fun handleFrame(frame: DeviceSessionFrame) {
        when (frame.type) {
            DeviceSessionFrameType.Data -> {
                if (frame.streamId == DEVICE_SESSION_CONTROL_STREAM_ID) {
                    val messages = try {
                        controlAssembler.push(frame.payload)
                    } catch (error: DeviceSessionIoException) {
                        LogKit.w("设备会话控制消息组装失败: ${error.message}")
                        emptyList()
                    }
                    messages.forEach { message -> handleControl(message) }
                } else {
                    val write = incomingWritesMutex.withLock { incomingWrites[frame.streamId] }
                    if (write != null) {
                        if (!write.enqueue(frame.payload)) {
                            incomingWritesMutex.withLock { incomingWrites.remove(frame.streamId) }
                            runCatching { transport.connection.sendRst(frame.streamId) }
                        }
                    } else {
                        val messageStream = incomingMessageStreams[frame.streamId]
                        if (messageStream != null) {
                            try {
                                messageStream.onData(frame.payload)
                                transport.connection.sendWindowUpdate(frame.streamId, frame.payload.size)
                            } catch (error: Throwable) {
                                incomingMessageStreams.remove(frame.streamId)
                                messageStream.onReset()
                                transport.connection.sendRst(frame.streamId)
                            }
                        }
                    }
                }
            }
            DeviceSessionFrameType.Open -> handleOpen(frame)
            DeviceSessionFrameType.Trailer -> {
                LogKit.d("设备会话收到 trailer: stream=${frame.streamId}")
                incomingWritesMutex.withLock { incomingWrites.remove(frame.streamId) }?.let { write ->
                    write.closeInput()
                    runCatching { write.completed.await() }
                        .onFailure { error ->
                            LogKit.w(
                                "设备会话写流收尾失败: stream=${frame.streamId} message=${error.message}",
                            )
                        }
                }
                incomingMessageStreams.remove(frame.streamId)?.onTrailer(frame.payload)
            }
            DeviceSessionFrameType.Rst -> {
                LogKit.w("设备会话收到 RST: stream=${frame.streamId}")
                incomingWritesMutex.withLock { incomingWrites.remove(frame.streamId) }?.closeInput(
                    DeviceSessionIoException("stream reset: ${frame.streamId}"),
                )
                incomingMessageStreams.remove(frame.streamId)?.onReset()
            }
            DeviceSessionFrameType.GoAway -> {
                LogKit.w("设备会话收到 GOAWAY: remote=$remoteHost")
                transport.close()
            }
            else -> Unit
        }
    }

    private suspend fun handleControl(payload: ByteArray) {
        controlEndpoint.handle(payload)
    }

    private suspend fun dispatchRpc(request: DeviceSessionControlRequest): DeviceSessionControlResponse {
        if (!isDeviceSessionRpcAllowedBeforeAuthorization(request.method)) {
            val token = boundToken
            if (token.isNullOrBlank() || !dispatcher.deviceCertificateState.isTokenValid(token)) {
                return DeviceSessionControlResponse(
                    requestId = request.requestId,
                    status = DEVICE_SESSION_RPC_UNAUTHORIZED,
                    errorMessage = "未授权",
                )
            }
            dispatcher.deviceState.markRemoteDeviceConnected(boundDeviceId.orEmpty())
        }
        return when (request.method) {
            DEVICE_SESSION_RPC_IDENTIFY -> ok(request, ProtoBufCodec.encode(getSocketDevice()))
            DEVICE_SESSION_RPC_CONNECT -> handleConnect(request)
            DEVICE_SESSION_RPC_THEME -> ok(request, ProtoBufCodec.encode(handleTheme(request.payload)))
            DEVICE_SESSION_RPC_LIST_PATH -> result(request, dispatcher.pathService.list(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_ROOT_PATHS -> result(request, dispatcher.pathService.rootPaths(requireToken()))
            DEVICE_SESSION_RPC_PATH_EXISTS -> result(request, dispatcher.pathService.exists(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_CREATE_DIRECTORY -> result(request, dispatcher.pathService.createDirectory(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_DELETE_DIRECTORY -> result(request, dispatcher.pathService.deleteDirectory(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_CREATE_FOLDERS,
            DEVICE_SESSION_RPC_CREATE_EMPTY_DIRECTORIES -> batchBooleanResult(request, dispatcher.fileService.createFolders(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_CREATE_FILES -> batchBooleanResult(request, dispatcher.fileService.createFiles(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_RENAME -> batchBooleanResult(request, dispatcher.fileService.renames(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_DELETE -> batchBooleanResult(request, dispatcher.fileService.deletes(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_COPY_PATH -> handleCopy(request)
            DEVICE_SESSION_RPC_COPY_CONTROL -> result(request, dispatcher.fileCopyService.controlCopy(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_GET_FILE_BY_PATH -> result(request, dispatcher.fileService.getFileByPath(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_GET_FILE_INFO_BY_PATH -> result(request, dispatcher.fileService.getFileInfoByPath(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_GET_FILE_BY_PATH_AND_NAME -> result(request, dispatcher.fileService.getFileByPathAndName(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_GET_FILE_INFO_BY_PATH_AND_NAME -> result(request, dispatcher.fileService.getFileInfoByPathAndName(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_READ_FILE_LINES -> result(request, dispatcher.fileService.readFileLines(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_APPEND_TO_FILE -> result(request, dispatcher.fileService.appendToFile(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_BOOKMARK_LIST -> result(request, dispatcher.bookmarkService.getBookmarks(requireToken()))
            DEVICE_SESSION_RPC_BOOKMARK_CREATE -> result(request, dispatcher.bookmarkService.createBookmark(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_BOOKMARK_UPDATE -> result(request, dispatcher.bookmarkService.updateBookmark(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_BOOKMARK_DELETE -> result(request, dispatcher.bookmarkService.deleteBookmark(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_BOOKMARK_REORDER -> result(request, dispatcher.bookmarkService.reorderBookmarks(requireToken(), ProtoBufCodec.decode(request.payload)))
            DEVICE_SESSION_RPC_BEGIN_MESSAGE,
            DEVICE_SESSION_RPC_COMMIT_MESSAGE -> messageHandler?.handle(request) ?: DeviceSessionControlResponse(
                requestId = request.requestId,
                status = DEVICE_SESSION_RPC_UNAUTHORIZED,
                errorMessage = "未授权",
            )
            else -> DeviceSessionControlResponse(
                requestId = request.requestId,
                status = DEVICE_SESSION_RPC_NOT_FOUND,
                errorMessage = request.method,
            )
        }
    }

    private suspend fun handleConnect(request: DeviceSessionControlRequest): DeviceSessionControlResponse {
        val body = ProtoBufCodec.decode<DeviceConnectRequest>(request.payload)
        val response = dispatcher.evaluateDeviceConnect(
            body = body,
            fingerprint = DeviceTokenFingerprint(
                deviceId = body.device.id,
                clientIp = remoteHost,
                userAgent = DEVICE_SESSION_ALPN,
            ),
        )
        if (response.token.isNotBlank()) {
            boundToken = response.token
            boundDeviceId = body.device.id
            registerMessageEndpoint(body.device.id, response.token)
            LogKit.i("设备会话已绑定 token: device=${body.device.id} remote=$remoteHost")
        } else {
            LogKit.w("设备会话 Connect 未发放 token: device=${body.device.id} type=${response.connectType}")
        }
        val sessionResponse = DeviceSessionConnectResponse(
            connection = response,
            maxFileStreams = sessionPlan.maxFileStreams,
            recommendedChunkBytes = sessionPlan.recommendedChunkBytes(),
        )
        return DeviceSessionControlResponse(
            requestId = request.requestId,
            status = DEVICE_SESSION_RPC_OK,
            payload = ProtoBufCodec.encode(sessionResponse),
        )
    }

    private fun handleTheme(payload: ByteArray): DeviceThemeResponse {
        val body = ProtoBufCodec.decode<DeviceThemeRequest>(payload)
        val colorScheme = dispatcher.mainState.currentColorSchemes.value?.let { item ->
            if (body.isDark) item.dark else item.light
        } ?: getDefaultColorScheme(body.isDark)
        return DeviceThemeResponse(colorScheme.toSerializable())
    }

    private suspend fun handleCopy(request: DeviceSessionControlRequest): DeviceSessionControlResponse {
        val body = ProtoBufCodec.decode<CopyPathRequest>(request.payload)
        val result = dispatcher.fileCopyService.copyPath(requireToken(), body) { _ -> }
        return result(request, result)
    }

    private suspend fun handleOpen(frame: DeviceSessionFrame) {
        val open = runCatching { DeviceSessionProtocol.decodeStreamOpen(frame.payload) }.getOrNull() ?: run {
            LogKit.w("设备会话 OPEN 无法解码: stream=${frame.streamId}")
            transport.connection.sendRst(frame.streamId)
            return
        }
        val token = boundToken
        if (token.isNullOrBlank() || !dispatcher.deviceCertificateState.isTokenValid(token)) {
            LogKit.w("设备会话 OPEN 未授权: stream=${frame.streamId} kind=${open.kind}")
            transport.connection.sendRst(frame.streamId)
            return
        }
        LogKit.i("设备会话 OPEN: stream=${frame.streamId} kind=${open.kind} path=${open.path} size=${open.fileSize} offset=${open.startOffset}")
        when (open.kind) {
            DEVICE_SESSION_STREAM_WRITE -> startFileStreamOrReject(frame.streamId, open.kind) {
                startWrite(frame.streamId, token, open)
            }
            DEVICE_SESSION_STREAM_READ -> startFileStreamOrReject(frame.streamId, open.kind) {
                startRead(frame.streamId, token, open)
            }
            DEVICE_SESSION_STREAM_MANIFEST -> {
                transport.connection.sendTrailer(frame.streamId)
            }
            DEVICE_SESSION_STREAM_MESSAGE_BODY -> {
                val incoming = messageHandler?.open(frame.streamId, open)
                if (incoming == null) {
                    transport.connection.sendRst(frame.streamId)
                } else {
                    incomingMessageStreams[frame.streamId] = incoming
                }
            }
            else -> transport.connection.sendRst(frame.streamId)
        }
    }

    private suspend fun startFileStreamOrReject(
        streamId: Int,
        kind: String,
        start: suspend () -> Unit,
    ) {
        if (!fileStreamSlots.tryAcquire()) {
            LogKit.w(
                "设备会话文件流超过并发上限: stream=$streamId kind=$kind " +
                    "limit=${sessionPlan.maxFileStreams}",
            )
            transport.connection.sendRst(streamId)
            return
        }
        try {
            start()
        } catch (error: Throwable) {
            fileStreamSlots.release()
            throw error
        }
    }

    private suspend fun registerMessageEndpoint(deviceId: String, token: String) {
        cleanupMessageEndpoint()
        val identity = DeviceMessageEndpointIdentity(
            peerDeviceId = deviceId,
            transport = DeviceMessageTransport.Session,
            connectionId = newDeviceMessageId(),
        )
        val handler = DeviceSessionMessageHandler(
            endpointIdentity = identity,
            coordinator = dispatcher.deviceState.incomingDeviceMessageCoordinator,
        )
        val client = SessionDeviceMessageClient(
            endpointIdentity = identity,
            rpcCall = controlEndpoint::rpc,
            openBodyStream = ::openMessageBodyStream,
        )
        messageEndpointIdentity = identity
        messageHandler = handler
        dispatcher.deviceState.deviceMessageEndpointRegistry.register(
            DeviceMessageLiveEndpoint(
                identity = identity,
                client = client,
                isAuthorized = {
                    boundToken == token && dispatcher.deviceCertificateState.isTokenValid(token)
                },
            ),
        )
    }

    private suspend fun cleanupMessageEndpoint() {
        val identity = messageEndpointIdentity ?: return
        dispatcher.deviceState.incomingDeviceMessageCoordinator.discardEndpoint(identity)
        dispatcher.deviceState.deviceMessageEndpointRegistry.unregister(identity)
        if (messageEndpointIdentity == identity) {
            messageEndpointIdentity = null
            messageHandler = null
        }
    }

    private suspend fun openMessageBodyStream(
        messageId: String,
        data: Flow<ByteArray>,
    ) {
        val streamId = transport.connection.openStream(
            DeviceSessionProtocol.encodeStreamOpen(
                DeviceSessionStreamOpen(
                    kind = DEVICE_SESSION_STREAM_MESSAGE_BODY,
                    payload = ProtoBufCodec.encode(DeviceSessionMessageBodyOpen(messageId)),
                ),
            ),
        )
        try {
            data.collect { chunk ->
                if (chunk.isNotEmpty()) transport.connection.sendData(streamId, chunk)
            }
            transport.connection.sendTrailer(streamId)
        } catch (error: Throwable) {
            runCatching { transport.connection.sendRst(streamId) }
            throw error
        }
    }

    private suspend fun startWrite(streamId: Int, token: String, open: DeviceSessionStreamOpen) {
        val lock = writeLocksMutex.withLock {
            writeLocks.getOrPut(open.path) { Mutex() }
        }
        val incomingWrite = IncomingWrite(
            queueCapacity = sessionPlan.streamFrameQueueCapacity(),
            onBytesPersisted = { bytesWritten ->
                transport.connection.sendWindowUpdate(streamId, bytesWritten)
            },
        )
        incomingWritesMutex.withLock { incomingWrites[streamId] = incomingWrite }
        scope.launch {
            try {
                lock.withLock {
                    val prepared = dispatcher.fileService.prepareWriteBytes(
                        authToken = token,
                        request = WriteBytesStreamRequest(
                            fileSize = open.fileSize,
                            blockIndex = 0L,
                            blockLength = (open.endOffset - open.startOffset).coerceAtLeast(0L),
                            path = open.path,
                            blockStartOffset = open.startOffset,
                        ),
                        maxBlockLength = Long.MAX_VALUE,
                    ).getOrElse { error ->
                        LogKit.w("设备会话写流准备失败: stream=$streamId path=${open.path} message=${error.message}")
                        transport.connection.sendRst(streamId)
                        throw error
                    }
                    LogKit.i("设备会话写流落盘: stream=$streamId path=${prepared.path} offset=${prepared.blockOffset} length=${prepared.blockLength}")
                    FileUtils.writeByteStream(
                        permission = FileAccessPermission.Allowed,
                        path = prepared.path,
                        fileSize = prepared.fileSize,
                        startOffset = prepared.blockOffset,
                        expectedBytes = prepared.blockLength,
                        bufferSize = DEVICE_SESSION_MAX_PAYLOAD_BYTES,
                        readNext = { buffer, length ->
                            val chunk = incomingWrite.data.receiveCatching().getOrNull()
                                ?: return@writeByteStream -1
                            val copy = minOf(length, chunk.size)
                            chunk.copyInto(buffer, endIndex = copy)
                            copy
                        },
                        onBytesWritten = { _, bytesWritten ->
                            incomingWrite.acknowledgePersisted(bytesWritten)
                        },
                    ).getOrThrow()
                }
                incomingWrite.completed.complete(Unit)
                incomingWritesMutex.withLock { incomingWrites.remove(streamId) }
                transport.connection.sendTrailer(streamId)
                LogKit.i("设备会话写流完成: stream=$streamId path=${open.path}")
            } catch (error: CancellationException) {
                incomingWritesMutex.withLock { incomingWrites.remove(streamId) }
                incomingWrite.fail(error)
                throw error
            } catch (error: Throwable) {
                incomingWritesMutex.withLock { incomingWrites.remove(streamId) }
                LogKit.e("设备会话写流失败: stream=$streamId path=${open.path} message=${error.message}", error)
                incomingWrite.fail(error)
                runCatching { transport.connection.sendRst(streamId) }
            } finally {
                fileStreamSlots.release()
            }
        }
    }

    private suspend fun startRead(streamId: Int, token: String, open: DeviceSessionStreamOpen) {
        scope.launch {
            val started = TimeSource.Monotonic.markNow()
            var bytesSent = 0L
            var sendDataDuration = Duration.ZERO
            try {
                val prepared = dispatcher.fileService.prepareReadBytes(
                    authToken = token,
                    request = ReadBytesRequest(
                        path = open.path,
                        startOffset = open.startOffset,
                        endOffset = open.endOffset,
                    ),
                    maxRangeLength = Long.MAX_VALUE,
                ).getOrThrow()
                LogKit.i("设备会话读流开始: stream=$streamId path=${prepared.path} start=${prepared.startOffset} end=${prepared.endOffset}")
                FileUtils.readFileRangeChunks(
                    permission = FileAccessPermission.Allowed,
                    path = prepared.path,
                    start = prepared.startOffset,
                    end = prepared.endOffset,
                    chunkSize = DEVICE_SESSION_FILE_READ_BLOCK_BYTES.toLong(),
                ).collect { chunkResult ->
                    val chunk = chunkResult.getOrThrow().second
                    if (chunk.isNotEmpty()) {
                        val sendStarted = TimeSource.Monotonic.markNow()
                        transport.connection.sendData(streamId, chunk)
                        sendDataDuration += sendStarted.elapsedNow()
                        bytesSent += chunk.size.toLong()
                    }
                }
                transport.connection.sendTrailer(streamId)
                val durationMs = started.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L)
                val bytesPerSecond = bytesSent * 1000L / durationMs
                LogKit.i(
                    "event=device_session_read_completed stream=$streamId bytes=$bytesSent " +
                        "durationMs=$durationMs bytesPerSecond=$bytesPerSecond " +
                        "sendDataMs=${sendDataDuration.inWholeMilliseconds}"
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                LogKit.e(
                    "event=device_session_read_failed stream=$streamId bytes=$bytesSent " +
                        "durationMs=${started.elapsedNow().inWholeMilliseconds} " +
                        "sendDataMs=${sendDataDuration.inWholeMilliseconds} message=${error.message}",
                    error,
                )
                runCatching { transport.connection.sendRst(streamId) }
            } finally {
                fileStreamSlots.release()
            }
        }
    }

    private fun requireToken(): String = boundToken ?: throw AuthorityException("未授权")

    private fun ok(request: DeviceSessionControlRequest, payload: ByteArray): DeviceSessionControlResponse {
        return DeviceSessionControlResponse(
            requestId = request.requestId,
            status = DEVICE_SESSION_RPC_OK,
            payload = payload,
        )
    }

    private inline fun <reified T> result(
        request: DeviceSessionControlRequest,
        value: Result<T>,
    ): DeviceSessionControlResponse {
        return if (value.isSuccess) {
            DeviceSessionControlResponse(
                requestId = request.requestId,
                status = DEVICE_SESSION_RPC_OK,
                payload = ProtoBufCodec.encode(value.toSerializableResult()),
            )
        } else {
            val error = value.exceptionOrNull() ?: Exception("rpc failed")
            DeviceSessionControlResponse(
                requestId = request.requestId,
                status = rpcStatus(error),
                errorMessage = error.message.orEmpty(),
            )
        }
    }

    private fun batchBooleanResult(
        request: DeviceSessionControlRequest,
        value: Result<List<Result<Boolean>>>,
    ): DeviceSessionControlResponse {
        return result(request, value.toSerializableBooleanBatchResult())
    }

    private fun rpcStatus(error: Throwable): Int {
        return when (error) {
            is AuthorityException -> DEVICE_SESSION_RPC_FORBIDDEN
            is IllegalArgumentException -> DEVICE_SESSION_RPC_BAD_REQUEST
            else -> DEVICE_SESSION_RPC_INTERNAL
        }
    }

}

internal class IncomingWrite(
    queueCapacity: Int,
    private val onBytesPersisted: suspend (Int) -> Unit,
) {
    val data = Channel<ByteArray>(capacity = queueCapacity.coerceAtLeast(1))
    val completed = CompletableDeferred<Unit>()
    private val inputClosed = CompletableDeferred<Unit>()

    suspend fun enqueue(chunk: ByteArray): Boolean {
        return try {
            select {
                inputClosed.onAwait { false }
                data.onSend(chunk) { true }
            }
        } catch (_: ClosedSendChannelException) {
            false
        }
    }

    suspend fun acknowledgePersisted(bytesWritten: Int) {
        require(bytesWritten >= 0) { "bytesWritten must be non-negative" }
        if (bytesWritten > 0) onBytesPersisted(bytesWritten)
    }

    fun closeInput(cause: Throwable? = null) {
        inputClosed.complete(Unit)
        data.close(cause)
    }

    fun fail(error: Throwable) {
        closeInput(error)
        completed.completeExceptionally(error)
    }
}
