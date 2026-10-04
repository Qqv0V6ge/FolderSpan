package com.folderspan.service.webui

import com.folderspan.service.http.archive.*
import com.folderspan.service.http.server.linkshare.*
import com.folderspan.service.session.*
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

/** Owns framing/credit and file bodies, but never owns business authorization or tasks. */
internal class PlatformDeviceTransport(
    private val owner: PlatformDeviceChannel,
    private val session: WebUiPlatformSession,
    options: WebUiDeviceTransportOpen,
) {
    private val job = SupervisorJob(session.scope.coroutineContext[Job])
    private val scope = CoroutineScope(session.scope.coroutineContext + job)
    private val transport = DeviceSessionTransport(owner.channel, options.sendPlan, options.receivePlan, options.isClient,
        onPing = { events.send(DeviceSessionFrames.ping(it)) })
    val connection = transport.connection as DeviceSessionConnection
    private val events = Channel<DeviceSessionFrame>(options.receivePlan.frameQueueCapacity())
    private val mutex = Mutex()
    private val pollMutex = Mutex()
    private val opening = mutableMapOf<Int, CompletableDeferred<Unit>>()
    private val routes = mutableMapOf<Int, CompletableDeferred<PlatformDeviceTransfer?>>()
    private val transfers = mutableMapOf<Int, PlatformDeviceTransfer>()
    private val queueCapacity = options.receivePlan.streamFrameQueueCapacity()
    private val maxTransfers = minOf(options.sendPlan.maxFileStreams, options.receivePlan.maxFileStreams)

    init {
        transport.start(scope)
        scope.launch {
            try {
                for (frame in connection.incomingEvents) {
                    when (frame.type) {
                        DeviceSessionFrameType.Open -> {
                            val open = runCatching { DeviceSessionProtocol.decodeStreamOpen(frame.payload) }.getOrNull()
                            if (open?.kind == DEVICE_SESSION_STREAM_WRITE || open?.kind == DEVICE_SESSION_STREAM_ARCHIVE_WRITE) {
                                mutex.withLock { routes.getOrPut(frame.streamId) { CompletableDeferred() } }
                            }
                            events.send(frame)
                        }
                        DeviceSessionFrameType.Data -> {
                            val route = mutex.withLock { routes[frame.streamId] }
                            if (route == null) events.send(frame)
                            else {
                                val transfer = route.await()
                                try {
                                    transfer?.input?.send(frame.payload)
                                } catch (_: ClosedSendChannelException) {
                                    if (transfer?.archiveFailed == true) connection.sendWindowUpdate(frame.streamId, frame.payload.size)
                                    else runCatching { connection.sendRst(frame.streamId) }
                                } catch (error: CancellationException) {
                                    currentCoroutineContext().ensureActive()
                                    if (transfer?.archiveFailed == true) connection.sendWindowUpdate(frame.streamId, frame.payload.size)
                                    else runCatching { connection.sendRst(frame.streamId) }
                                }
                            }
                        }
                        DeviceSessionFrameType.Trailer, DeviceSessionFrameType.Rst -> {
                            val error = if (frame.type == DeviceSessionFrameType.Rst) DeviceSessionIoException("stream reset: ${frame.streamId}") else null
                            mutex.withLock {
                                routes.remove(frame.streamId)?.complete(null)
                                transfers[frame.streamId]?.input?.close(error)
                            }
                            events.send(frame)
                        }
                        else -> events.send(frame)
                    }
                }
            } catch (error: Throwable) {
                events.close(error)
                if (error is CancellationException) throw error
            } finally {
                withContext(NonCancellable) {
                    mutex.withLock {
                        routes.values.forEach { it.completeExceptionally(DeviceSessionClosedException()) }
                        transfers.values.forEach { it.input.close(DeviceSessionClosedException()) }
                    }
                    events.close()
                    owner.close()
                    job.cancel()
                }
            }
        }
    }

    suspend fun poll(): LinkShareHttpResponse = pollMutex.withLock {
        val first = withTimeoutOrNull(WEB_UI_POLL_TIMEOUT_MS) { events.receiveCatching() }
        val frames = buildList {
            first?.getOrNull()?.let(::add)
            if (isNotEmpty()) repeat(15) { events.tryReceive().getOrNull()?.let(::add) }
        }
        first?.exceptionOrNull()?.let { throw it }
        LinkShareHttpResponse.bytes(bytes = DeviceSessionFrames.encodeAll(frames),
            headers = listOf(LinkShareHttpHeader("X-FolderSpan-End", (first?.isClosed == true).toString())))
    }

    suspend fun operate(input: WebUiDeviceOperation): WebUiDeviceOperationResult {
        require(input.streamId >= 0)
        return when (input.operation) {
            "allocate" -> {
                val allocated = CompletableDeferred<Int>()
                val ready = CompletableDeferred<Unit>()
                scope.launch {
                    try {
                        connection.openStream(input.payload) { id ->
                            mutex.withLock { opening[id] = ready }
                            allocated.complete(id)
                            ready.await()
                        }
                    } catch (error: Throwable) {
                        allocated.completeExceptionally(error)
                    }
                }
                WebUiDeviceOperationResult(streamId = allocated.await())
            }
            "start" -> {
                val ready = mutex.withLock { opening.remove(input.streamId) }
                requireNotNull(ready) { "unknown pending stream" }.complete(Unit)
                WebUiDeviceOperationResult()
            }
            "accept" -> WebUiDeviceOperationResult(accepted = connection.acceptRemoteStream(input.streamId))
            "data" -> { connection.sendData(input.streamId, input.payload); WebUiDeviceOperationResult() }
            "control-frame" -> { connection.sendControlFrame(input.payload); WebUiDeviceOperationResult() }
            "trailer" -> { connection.sendTrailer(input.streamId, input.payload); WebUiDeviceOperationResult() }
            "window" -> { require(input.value >= 0); connection.sendWindowUpdate(input.streamId, input.value); WebUiDeviceOperationResult() }
            "reset" -> {
                mutex.withLock {
                    opening.remove(input.streamId)?.cancel()
                    routes.remove(input.streamId)?.complete(null)
                    transfers[input.streamId]?.cancel()
                }
                connection.sendRst(input.streamId, input.value)
                WebUiDeviceOperationResult()
            }
            "ping" -> WebUiDeviceOperationResult(payload = connection.ping(input.payload))
            "go-away" -> { connection.goAway(); WebUiDeviceOperationResult() }
            else -> error("unknown device transport operation")
        }
    }

    suspend fun transfer(request: DeviceSessionHostTransfer): String {
        require(request.streamId > 0)
        val receiving = request.kind == DeviceSessionHostTransferKind.ReceiveFile || request.kind == DeviceSessionHostTransferKind.ReceiveArchive || request.kind == DeviceSessionHostTransferKind.Relay
        val checked = when (request.kind) {
            DeviceSessionHostTransferKind.Relay -> {
                require(request.targetStreamId > 0)
                val target = session.resource(request.targetHandle) as? PlatformDeviceChannel ?: error("not a device channel")
                requireNotNull(target.transport) { "relay target transport not started" }
                require(request.startOffset >= 0 && request.endOffset >= request.startOffset)
                request
            }
            DeviceSessionHostTransferKind.SendFile, DeviceSessionHostTransferKind.ReceiveFile -> {
                require(request.fileSize >= 0 && request.startOffset >= 0 && request.endOffset >= request.startOffset && request.endOffset <= request.fileSize)
                request.copy(path = checkedPlatformPath(request.path, allowMissing = receiving, rejectSymbolicLinks = true))
            }
            DeviceSessionHostTransferKind.SendArchive -> {
                val read = requireNotNull(request.archiveRead)
                require(read.entries.size in 1..FOLDER_SPAN_ARCHIVE_MAX_ENTRIES)
                require(FolderSpanArchiveStreamCapabilities.local().supports(read.options))
                request.copy(archiveRead = read.copy(entries = read.entries.map { if (it.directory) it else it.copy(sourcePath = checkedPlatformPath(it.sourcePath, rejectSymbolicLinks = true)) }))
            }
            DeviceSessionHostTransferKind.ReceiveArchive -> {
                val write = requireNotNull(request.archiveWrite)
                require(write.expectedEntries in 1..FOLDER_SPAN_ARCHIVE_MAX_ENTRIES && write.expectedFileBytes in 0..FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES)
                request.copy(archiveWrite = write.copy(destinationRootPath = checkedPlatformPath(write.destinationRootPath, allowMissing = true, rejectSymbolicLinks = true)))
            }
        }
        val transfer = PlatformDeviceTransfer(checked, this, session, scope, queueCapacity)
        mutex.withLock {
            require(request.streamId !in transfers) { "stream already has a transfer" }
            check(transfers.size < maxTransfers) { "device transfer capacity reached" }
            transfers[request.streamId] = transfer
        }
        val handle = session.own(transfer) {
            transfer.close()
            mutex.withLock {
                transfers.remove(request.streamId)
                // Keep dropping late body frames until the peer terminates this stream.
                routes[request.streamId]?.let {
                    it.complete(null)
                    routes[request.streamId] = CompletableDeferred(null)
                }
            }
        }
        if (receiving) mutex.withLock {
            routes.getOrPut(request.streamId) { CompletableDeferred() }.complete(transfer)
            opening[request.streamId]?.complete(Unit)
        }
        transfer.start()
        return handle
    }

    suspend fun close() {
        owner.close()
        job.cancelAndJoin()
    }
}

internal class PlatformDeviceTransfer(
    private val request: DeviceSessionHostTransfer,
    private val transport: PlatformDeviceTransport,
    private val session: WebUiPlatformSession,
    private val scope: CoroutineScope,
    capacity: Int,
) {
    val input = Channel<ByteArray>(capacity)
    private val mutex = Mutex()
    private val progress = linkedMapOf<String, Long>()
    private val running = kotlinx.coroutines.flow.MutableStateFlow(true)
    private var result = FolderSpanArchiveTransferResult()
    private var error = ""
    private var complete = false
    private var worker: Job? = null
    @Volatile var archiveFailed = false
        private set

    fun start() {
        worker = scope.launch {
            try {
                result = when (request.kind) {
                    DeviceSessionHostTransferKind.SendFile -> sendFile()
                    DeviceSessionHostTransferKind.ReceiveFile -> receiveFile()
                    DeviceSessionHostTransferKind.SendArchive -> sendArchive()
                    DeviceSessionHostTransferKind.ReceiveArchive -> receiveArchive()
                    DeviceSessionHostTransferKind.Relay -> relay()
                }
            } catch (failure: Throwable) {
                result = failure.completedArchiveTransferResult()
                error = failure.message.orEmpty().ifBlank { "device file transfer failed" }
                archiveFailed = request.kind == DeviceSessionHostTransferKind.ReceiveArchive && failure !is CancellationException
                // The browser sends an archive trailer containing committed entries on failure.
                if (!archiveFailed) withContext(NonCancellable) { runCatching { transport.connection.sendRst(request.streamId) } }
                if (failure is CancellationException) throw failure
            } finally {
                withContext(NonCancellable) {
                    input.cancel()
                    mutex.withLock { complete = true }
                }
            }
        }
    }

    private suspend fun awaitRunning() { running.first { it }; currentCoroutineContext().ensureActive() }
    private suspend fun report(path: String, bytes: Int) { mutex.withLock { progress[path] = (progress[path] ?: 0L) + bytes } }

    private suspend fun sendFile(): FolderSpanArchiveTransferResult {
        FileUtils.readFileRangeChunks(FileAccessPermission.Allowed, request.path, request.startOffset, request.endOffset, 256L * 1024).buffer(1).collect { item ->
            awaitRunning()
            val bytes = item.getOrThrow().second
            transport.connection.sendData(request.streamId, bytes)
            report(request.path, bytes.size)
        }
        return FolderSpanArchiveTransferResult(listOf(request.path), request.endOffset - request.startOffset)
    }

    private suspend fun receiveFile(): FolderSpanArchiveTransferResult {
        val existed = PathUtils.exists(FileAccessPermission.Allowed, request.path)
        var received = 0L
        withIncompleteDeviceSessionTargetCleanup(request.path, existed) {
            FileUtils.writeByteStream(FileAccessPermission.Allowed, request.path, request.fileSize, request.startOffset,
                request.endOffset - request.startOffset, DEVICE_SESSION_MAX_PAYLOAD_BYTES,
                readNext = { buffer, length ->
                    awaitRunning()
                    val next = input.receiveCatching()
                    next.exceptionOrNull()?.let { throw it }
                    val chunk = next.getOrNull() ?: return@writeByteStream -1
                    awaitRunning()
                    require(chunk.size <= length) { "device file stream exceeds declared range" }
                    chunk.copyInto(buffer)
                    chunk.size
                }, onBytesWritten = { _, bytes ->
                    received += bytes
                    report(request.path, bytes)
                    transport.connection.sendWindowUpdate(request.streamId, bytes)
                }).getOrThrow()
            // The sender must terminate the stream, including an empty file, before it is committed.
            val extra = input.receiveCatching()
            extra.exceptionOrNull()?.let { throw it }
            require(extra.isClosed) { "device file stream exceeds declared range" }
            require(received == request.endOffset - request.startOffset) { "incomplete device file stream" }
        }
        return FolderSpanArchiveTransferResult(listOf(request.path), received)
    }

    private suspend fun sendArchive(): FolderSpanArchiveTransferResult {
        val read = requireNotNull(request.archiveRead)
        ArchiveStreamEncoder.encode(read.entries, read.options) { entry ->
            flow {
                if (!entry.directory) {
                    val info = FileUtils.getFile(FileAccessPermission.Allowed, entry.sourcePath).getOrThrow()
                    require(!info.isDirectory && info.size == entry.size) { "archive source changed while planning" }
                    FileUtils.readFileChunks(FileAccessPermission.Allowed, entry.sourcePath, FOLDER_SPAN_ARCHIVE_BUFFER_BYTES.toLong()).buffer(1).collect { item ->
                        awaitRunning()
                        val bytes = item.getOrThrow().second
                        emit(bytes)
                        report(entry.relativePath, bytes.size)
                    }
                }
            }
        }.collect { bytes -> awaitRunning(); transport.connection.sendData(request.streamId, bytes) }
        return FolderSpanArchiveTransferResult(read.entries.map { it.relativePath }, read.entries.filterNot { it.directory }.sumOf { it.size })
    }

    private suspend fun relay(): FolderSpanArchiveTransferResult {
        val target = requireNotNull((session.resource(request.targetHandle) as PlatformDeviceChannel).transport)
        var received = 0L
        val chunks = flow {
            for (chunk in input) {
                awaitRunning()
                emit(chunk)
                received += chunk.size
                transport.connection.sendWindowUpdate(request.streamId, chunk.size)
                report(request.path, chunk.size)
            }
        }
        val stream = request.archiveRead?.let { validateArchiveRelayPrelude(chunks, it.options) } ?: chunks
        stream.collect { bytes -> target.connection.sendData(request.targetStreamId, bytes) }
        if (request.archiveRead == null) require(received == request.endOffset - request.startOffset) { "relay stream length mismatch" }
        return FolderSpanArchiveTransferResult(committedFileBytes = received)
    }

    private suspend fun prepare(path: String, size: Long, directory: Boolean) {
        checkedPlatformPath(path, allowMissing = true, rejectSymbolicLinks = true)
        if (request.callbackId.isNotBlank()) session.callback(request.callbackId, "device-prepare-entry",
            platformJson.encodeToString(WebUiDevicePrepareEntry(path, size, directory)))
    }

    private suspend fun receiveArchive(): FolderSpanArchiveTransferResult = supervisorScope {
        val write = requireNotNull(request.archiveWrite)
        val extractor = ArchiveEntryExtractor(this, write.destinationRootPath,
            prepareDirectory = { path -> prepare(path, 0, true); FileUtils.createFolder(FileAccessPermission.Allowed, path).getOrThrow() },
            prepareFile = { path, size -> prepare(path, size, false) })
        val decoded = ArchiveStreamDecoder.decode(
            chunks = flow { for (chunk in input) { awaitRunning(); emit(chunk); transport.connection.sendWindowUpdate(request.streamId, chunk.size) } },
            sink = object : FolderSpanArchiveEntrySink by extractor {
                override suspend fun abort(header: FolderSpanArchiveEntryHeader, cause: Throwable) {
                    withContext(NonCancellable) { extractor.abort(header, cause) }
                }
            },
            onFileBytes = { path, bytes -> report(path, bytes) },
        )
        require(decoded.completedRelativePaths.size == write.expectedEntries && decoded.committedFileBytes == write.expectedFileBytes) { "archive committed entries or bytes do not match request" }
        decoded
    }

    suspend fun status(pause: Boolean): WebUiDeviceTransferStatus {
        delay(200)
        if (pause) running.value = false
        return mutex.withLock { WebUiDeviceTransferStatus(complete, progress.toMap(), result, error) }
    }
    fun resume() { running.value = true }
    fun cancel() { worker?.cancel(); input.cancel() }
    suspend fun close() {
        if (!mutex.withLock { complete }) {
            cancel()
            withContext(NonCancellable) { runCatching { transport.connection.sendRst(request.streamId) } }
        }
        worker?.join()
    }
}

internal suspend fun deviceStreamPlatformRequest(request: LinkShareHttpRequest, session: WebUiPlatformSession): LinkShareHttpResponse {
    if (request.path.endsWith("/transfers")) {
        val transfer = session.resource(requireNotNull(request.query("handle"))) as? PlatformDeviceTransfer ?: error("not a device transfer")
        return when (request.method) {
            "GET" -> platformResponse(transfer.status(request.query("pause") == "true"))
            "POST" -> { transfer.resume(); platformResponse(true) }
            else -> LinkShareHttpResponse.text(404, "unknown device transfer operation")
        }
    }
    val channel = session.resource(requireNotNull(request.query("handle"))) as? PlatformDeviceChannel ?: error("not a device channel")
    val operation = request.query("operation")
    if (request.method == "POST" && operation == null) {
        val options = request.platformBody<WebUiDeviceTransportOpen>()
        for (plan in listOf(options.sendPlan, options.receivePlan)) require(plan.sessionWindowBytes <= DEVICE_SESSION_WIDE_WINDOW_BYTES && plan.maxFileStreams <= DEVICE_SESSION_MAX_ACTIVE_STREAMS)
        channel.readMutex.withLock {
            check(channel.transport == null) { "device transport already started" }
            channel.transport = PlatformDeviceTransport(channel, session, options)
        }
        return platformResponse(true)
    }
    val transport = requireNotNull(channel.transport) { "device transport not started" }
    return when (request.method to operation) {
        "GET" to "events" -> transport.poll()
        "POST" to "control" -> platformResponse(transport.operate(request.platformBody()))
        "POST" to "transfer" -> platformResponse(WebUiHandle(transport.transfer(request.platformBody())))
        else -> LinkShareHttpResponse.text(404, "unknown device stream operation")
    }
}
