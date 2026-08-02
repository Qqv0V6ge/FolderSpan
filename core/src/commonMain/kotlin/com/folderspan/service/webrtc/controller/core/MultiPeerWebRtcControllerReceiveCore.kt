package com.folderspan.service.webrtc.controller.core

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.*
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.security.ContainedDestination
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.time.Duration.Companion.milliseconds

private enum class PendingStripedChunkDecision {
    UnknownTransfer,
    TransferBudgetExceeded,
    PreMetadataPayload,
}

private data class ExpiredPendingReceiveState(
    val transferId: String,
    val target: MultiPeerWebRtcControllerCore.IncomingFileTarget?,
    val channels: List<WebRtcDataChannel>,
    val activeState: MultiPeerWebRtcControllerCore.ReceiveTransferState? = null,
)

private data class FinalizedIncomingFileTransfer(
    val channelsToClose: List<WebRtcDataChannel>,
    val result: Result<Boolean>,
)

private data class ClosedInboundStreamDecision(
    val remainingStreams: Int,
    val state: MultiPeerWebRtcControllerCore.ReceiveTransferState?,
    val pendingTarget: MultiPeerWebRtcControllerCore.IncomingFileTarget?,
)

private const val MAX_COPY_PROGRESS_REQUEST_ID_BYTES = 512
private const val MAX_COPY_PROGRESS_SESSION_INSTANCE_ID_BYTES = 256
private const val FILE_STREAM_FINAL_RESULT_NOTIFY_TIMEOUT_MS = 750L

internal fun finalizeInMemoryReceiveResult(
    success: Boolean,
    errorMessage: String,
    canPublish: () -> Boolean,
): Result<Boolean> {
    val publishAllowed = canPublish()
    return if (success && publishAllowed) {
        Result.success(true)
    } else {
        Result.failure(
            IllegalStateException(
                when {
                    !publishAllowed -> "接收任务已取消"
                    else -> errorMessage.ifBlank { "接收文件失败" }
                }
            )
        )
    }
}

internal fun isWebRtcChunkWithinDeclaredTransferSize(
    offset: Long,
    payloadSize: Long,
    totalBytes: Long,
): Boolean {
    return offset >= 0L &&
        payloadSize > 0L &&
        totalBytes >= 0L &&
        offset <= totalBytes &&
        payloadSize <= totalBytes - offset
}

private fun WebRtcCopyProgressOwner.isStructurallyValid(): Boolean {
    return generation >= 0 &&
        authorizationEpoch >= 0L &&
        contextEpoch >= 0L &&
        sessionInstanceId.isNotBlank() &&
        sessionInstanceId.encodeToByteArray().size <=
        MAX_COPY_PROGRESS_SESSION_INSTANCE_ID_BYTES &&
        sessionInstanceId.all { character ->
            character.isLetterOrDigit() || character == '-' || character == '_'
        }
}

private fun isValidCopyProgressRequestId(requestId: String): Boolean {
    return requestId.isNotBlank() &&
        requestId.encodeToByteArray().size <= MAX_COPY_PROGRESS_REQUEST_ID_BYTES &&
        requestId.none { character -> character.code < 0x20 || character.code == 0x7F }
}

internal suspend fun <T> withWebRtcStreamWriteAuthorization(
    expectedGeneration: Int,
    currentGeneration: () -> Int,
    revalidatePath: suspend () -> Result<String>,
    write: suspend (String) -> Result<T>,
): Result<T> {
    if (currentGeneration() != expectedGeneration) {
        return Result.failure(IllegalStateException("连接已重置"))
    }
    val initiallyAuthorizedPath = revalidatePath().getOrElse { return Result.failure(it) }
    if (currentGeneration() != expectedGeneration) {
        return Result.failure(IllegalStateException("连接已重置"))
    }
    val finallyAuthorizedPath = revalidatePath().getOrElse { return Result.failure(it) }
    if (currentGeneration() != expectedGeneration) {
        return Result.failure(IllegalStateException("连接已重置"))
    }
    if (finallyAuthorizedPath != initiallyAuthorizedPath) {
        return Result.failure(IllegalStateException("流式写入目标已变化"))
    }
    return write(finallyAuthorizedPath)
}

@OptIn(ExperimentalSerializationApi::class)
abstract class MultiPeerWebRtcControllerReceiveCore(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerSendCore(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    private val incomingFilePublishMutexes = List(64) { Mutex() }

    override suspend fun handleIncomingData(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?,
        sourceChannel: WebRtcDataChannel?,
        ingressPeerAccessTokenOwner: WebRtcPeerAccessTokenOwner,
    ) {
        if (
            payload.isEmpty() ||
            currentPeerSession(session.remoteId) !== session ||
            !isPeerSessionAuthorized(session) ||
            !isCurrentPeerAccessTokenOwner(
                session = session,
                owner = ingressPeerAccessTokenOwner,
                requireConnectedAndAuthorized = false,
            ) ||
            generation != session.generation ||
            generation != session.receiveStateGeneration
        ) {
            return
        }
        val controlChannel = sourceChannel ?: session.primaryChannel()
        val isCurrentControlFrameOwner =
            controlChannel != null &&
                isCurrentPrimaryChannelOwner(session, generation, controlChannel)
        when (payload[0]) {
            frameKeepAlive -> return
            frameMeta -> {
                if (!isCurrentControlFrameOwner) return
                handleMetaFrame(
                    session,
                    payload,
                    generation,
                    controlChannel!!,
                    ingressPeerAccessTokenOwner,
                )
            }
            frameChunk -> {
                if (
                    sourceChannel != null &&
                    !isCurrentInboundDataChannelOwner(
                        session = session,
                        generation = generation,
                        role = role,
                        channel = sourceChannel,
                        streamInfo = streamInfo,
                    )
                ) {
                    return
                }
                handleChunkFrame(
                    session,
                    payload,
                    generation,
                    role,
                    label,
                    streamInfo,
                    sourceChannel,
                )
            }
            frameDeviceRpc -> {
                if (!isCurrentControlFrameOwner) return
                handleDeviceRpcFrame(
                    session,
                    payload,
                    generation,
                    controlChannel!!,
                    ingressPeerAccessTokenOwner,
                )
            }
            frameCopyProgress -> {
                if (!isCurrentControlFrameOwner) return
                handleCopyProgressFrame(session, payload, generation)
            }
            frameTransport -> {
                if (!isCurrentControlFrameOwner) return
                handleTransportFrame(
                    session = session,
                    payload = payload,
                    generation = generation,
                    sourceChannel = controlChannel!!,
                    role = role,
                    label = label,
                    ingressPeerAccessTokenOwner = ingressPeerAccessTokenOwner,
                )
            }
            frameFileStreamControl -> {
                if (!isCurrentControlFrameOwner) return
                handleFileStreamControlFrame(
                    session,
                    payload,
                    generation,
                    controlChannel!!,
                    ingressPeerAccessTokenOwner,
                )
            }
        }
    }

    private suspend fun isCurrentInboundDataChannelOwner(
        session: PeerSession,
        generation: Int,
        role: ChannelRole,
        channel: WebRtcDataChannel,
        streamInfo: StreamLabelInfo?,
    ): Boolean {
        if (
            currentPeerSession(session.remoteId) !== session ||
            !isPeerSessionAuthorized(session) ||
            !session.isConnectionGenerationActive(generation) ||
            session.receiveStateGeneration != generation
        ) {
            return false
        }
        return when (role) {
            ChannelRole.Control -> session.ownsActiveChannel(
                expectedGeneration = generation,
                channel = channel,
                role = ChannelRole.Control,
                isPersistentPayloadChannel = false,
            )
            ChannelRole.Legacy -> session.ownsActiveChannel(
                expectedGeneration = generation,
                channel = channel,
                role = ChannelRole.Legacy,
                isPersistentPayloadChannel = false,
            )
            ChannelRole.Stream -> {
                if (isWebRtcPersistentPayloadChannelLabel(channel.label)) {
                    session.ownsActiveChannel(
                        expectedGeneration = generation,
                        channel = channel,
                        role = ChannelRole.Stream,
                        isPersistentPayloadChannel = true,
                    )
                } else {
                    val transferId = streamInfo?.transferId ?: return false
                    session.receiveMutex.withLock {
                        session.isConnectionGenerationActive(generation) &&
                            session.receiveStateGeneration == generation &&
                            session.inboundStreamChannels[transferId]
                                ?.any { binding ->
                                    binding.channel === channel &&
                                        binding.transferId == transferId &&
                                        binding.ownerGeneration == generation &&
                                        (
                                            (
                                                binding.receiveTransferState == null &&
                                                    session.receiveTransfers[transferId] == null
                                                ) ||
                                                session.receiveTransfers[transferId] ===
                                                    binding.receiveTransferState
                                            )
                                } == true
                    }
                }
            }
        }
    }

    private suspend fun handleCopyProgressFrame(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
    ) {
        if (payload.size > RemoteCopyProgressPolicy.MAX_FRAME_BYTES) {
            LogKit.w("远程复制进度帧超过大小限制")
            return
        }
        val envelope = runCatching {
            decodeWebRtcCopyProgressEnvelope(payload.copyOfRange(1, payload.size))
        }.getOrElse { error ->
            LogKit.w("复制进度帧解码失败: ${error.message}")
            return
        }
        runCatching {
            RemoteCopyProgressPolicy.validate(payload.size, envelope.progress)
        }.onFailure { error ->
            LogKit.w("远程复制进度帧校验失败: ${error.message}")
        }.getOrElse { return }
        val owner = envelope.owner
        if (
            !owner.isStructurallyValid() ||
            !isValidCopyProgressRequestId(envelope.requestId) ||
            owner.generation != generation
        ) {
            return
        }
        val exactOwner = WebRtcPeerAccessTokenOwner(
            remoteId = session.remoteId,
            generation = owner.generation,
            sessionInstanceId = owner.sessionInstanceId,
            authorizationEpoch = owner.authorizationEpoch,
            contextEpoch = owner.contextEpoch,
        )
        val key = WebRtcCopyProgressRequestKey(
            requestId = envelope.requestId,
            remoteId = session.remoteId,
            generation = owner.generation,
            sessionInstanceId = owner.sessionInstanceId,
            authorizationEpoch = owner.authorizationEpoch,
            contextEpoch = owner.contextEpoch,
        )
        val channel = pendingCopyProgressMutex.withLock {
            if (
                !isCurrentPeerAccessTokenOwner(session, exactOwner) ||
                session.receiveStateGeneration != generation
            ) {
                null
            } else {
                pendingCopyProgressChannels[key]
            }
        } ?: return
        channel.trySend(envelope.progress)
        if (envelope.progress.done) {
            val removed = pendingCopyProgressMutex.withLock {
                if (pendingCopyProgressChannels[key] === channel) {
                    pendingCopyProgressChannels.remove(key)
                    true
                } else {
                    false
                }
            }
            if (removed) channel.close()
        }
    }

    private suspend fun handleFileStreamControlFrame(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
        responseChannel: WebRtcDataChannel,
        requestOwner: WebRtcPeerAccessTokenOwner,
    ) {
        if (!isCurrentPrimaryChannelOwner(session, generation, responseChannel)) return
        val envelope = runCatching {
            decodeWebRtcFileStreamControlEnvelope(payload.copyOfRange(1, payload.size))
        }.getOrElse { error ->
            LogKit.w("文件流控制帧解码失败: remote=${session.remoteId} msg=${error.message}")
            return
        }
        val startsTransfer =
            envelope.type == WebRtcFileStreamControlType.PrepareReceive ||
                envelope.type == WebRtcFileStreamControlType.RequestSend
        val transferKey = WebRtcFileStreamTransferKey(
            remoteId = session.remoteId,
            generation = generation,
            transferId = envelope.transferId,
            sessionInstanceId = session.sessionInstanceId,
        )
        if (
            !startsTransfer &&
            !isFileStreamTransferControlOwnedBy(
                transferId = envelope.transferId,
                remoteId = session.remoteId,
                generation = generation,
                ownerSession = session,
            )
        ) {
            LogKit.w(
                "拒绝其他对端会话的文件流控制帧: remote=${session.remoteId} " +
                    "generation=$generation transferId=${envelope.transferId} type=${envelope.type}"
            )
            return
        }
        if (
            envelope.type == WebRtcFileStreamControlType.PayloadReady ||
            envelope.type == WebRtcFileStreamControlType.TransferResult ||
            envelope.type == WebRtcFileStreamControlType.PayloadComplete ||
            envelope.type.isTransferControlCommand() ||
            envelope.type.isTransferControlResult()
        ) {
            LogKit.i(
                "文件流控制帧接收: remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} success=${envelope.success} error=${envelope.errorMessage}"
            )
        }

        when (envelope.type) {
            WebRtcFileStreamControlType.PrepareReceive ->
                handlePrepareReceiveFileRequest(
                    session,
                    envelope,
                    generation,
                    responseChannel,
                    requestOwner,
                )
            WebRtcFileStreamControlType.PrepareReceiveResult,
            WebRtcFileStreamControlType.RequestSendResult -> {
                pendingFileStreamReadyMutex.withLock {
                    pendingFileStreamReady.remove(transferKey)
                }?.complete(envelope)
            }
            WebRtcFileStreamControlType.PayloadReady -> {
                pendingFileStreamPayloadReadyMutex.withLock {
                    pendingFileStreamPayloadReady.remove(transferKey)
                }?.complete(envelope)
            }
            WebRtcFileStreamControlType.RequestSend ->
                handleRequestSendFile(
                    session,
                    envelope,
                    generation,
                    responseChannel,
                    requestOwner,
                )
            WebRtcFileStreamControlType.PayloadComplete ->
                handlePayloadComplete(session, envelope, generation, responseChannel)
            WebRtcFileStreamControlType.TransferResult -> {
                var overflowedChannel: Channel<WebRtcFileStreamControlEnvelope>? = null
                pendingFileStreamResultMutex.withLock {
                    val channel = pendingFileStreamResults[transferKey]
                        ?: return@withLock
                    val admission = channel.trySend(envelope)
                    if (admission.isFailure) {
                        if (pendingFileStreamResults[transferKey] === channel) {
                            pendingFileStreamResults.remove(transferKey)
                        }
                        if (!admission.isClosed) {
                            overflowedChannel = channel
                        }
                    }
                }
                overflowedChannel?.let { channel ->
                    channel.cancel(
                        CancellationException(
                            "QUEUE_FRAMES: 文件流结果帧超过每个传输的队列限制",
                        ),
                    )
                    LogKit.w(
                        "文件流结果帧队列已拒绝溢出: remote=${session.remoteId} " +
                            "transferId=${envelope.transferId}",
                    )
                }
            }
            WebRtcFileStreamControlType.PauseTransfer,
            WebRtcFileStreamControlType.ResumeTransfer,
            WebRtcFileStreamControlType.CancelTransfer ->
                handleTransferControlCommand(session, envelope, generation, responseChannel)
            WebRtcFileStreamControlType.PauseTransferResult,
            WebRtcFileStreamControlType.ResumeTransferResult,
            WebRtcFileStreamControlType.CancelTransferResult -> {
                pendingFileStreamControlResultMutex.withLock {
                    pendingFileStreamControlResults.remove(
                        WebRtcFileStreamControlResultWaiterKey(
                            transfer = transferKey,
                            resultType = envelope.type,
                        )
                    )
                }?.complete(envelope)
            }
        }
    }

    private suspend fun handlePrepareReceiveFileRequest(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        generation: Int,
        responseChannel: WebRtcDataChannel,
        requestOwner: WebRtcPeerAccessTokenOwner,
    ) {
        if (
            !WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = envelope.transferId,
                totalBytes = envelope.fileSize,
                streams = 1,
                chunkSize = null,
            )
        ) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "接收传输参数无效"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        if (
            !isIssuedPeerAccessTokenValid(
                session = session,
                expectedOwner = requestOwner,
                presentedToken = envelope.authToken,
            )
        ) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "访问令牌不属于当前对端会话"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        val service = fileService ?: run {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "当前设备未启用文件 RPC"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        val admitted = session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration ||
                session.receiveTransferBudget.isAdmitted(envelope.transferId) ||
                session.receiveTransfers.containsKey(envelope.transferId) ||
                session.pendingIncomingFileTargets.containsKey(envelope.transferId)
            ) {
                false
            } else {
                session.receiveTransferBudget.tryAdmit(envelope.transferId).also { accepted ->
                    if (accepted) {
                        trackPendingReceiveDeadlineLocked(session, envelope.transferId)
                    }
                }
            }
        }
        if (!admitted) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "接收传输数量超过安全上限或任务已存在"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        val controlState = runCatching {
            registerFileStreamTransferControl(
                transferId = envelope.transferId,
                remoteId = session.remoteId,
                generation = generation,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                ownerChannel = responseChannel,
                peerAccessTokenOwner = requestOwner,
                locallyIssuedAuthToken = envelope.authToken,
            )
        }.getOrElse {
            releasePendingReceiveAdmissionIfCurrent(
                session = session,
                transferId = envelope.transferId,
                generation = generation,
            )
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "传输 ID 已属于其他对端会话"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        val prepared = service.prepareStreamWrite(
            authToken = envelope.authToken,
            path = envelope.path,
            fileSize = envelope.fileSize,
        ).getOrElse { error ->
            releasePendingReceiveAdmissionIfCurrent(
                session = session,
                transferId = envelope.transferId,
                generation = generation,
            )
            unregisterFileStreamTransferControl(controlState)
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = error.message ?: "准备接收失败"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        val baseTarget = prepareIncomingFileTarget(
            finalPath = prepared.path,
            totalBytes = envelope.fileSize.coerceAtLeast(0L),
            transferId = envelope.transferId,
            secureDestination = prepared.destination,
        )
        val authorizedWriter = object : IncomingFileChunkWriter {
            private suspend fun revalidatedPath(): Result<String> {
                if (
                    !session.isConnectionGenerationActive(generation) ||
                    generation != session.receiveStateGeneration ||
                    !isIssuedPeerAccessTokenValid(
                        session = session,
                        expectedOwner = requestOwner,
                        presentedToken = envelope.authToken,
                    )
                ) {
                    return Result.failure(
                        IllegalStateException("对端会话授权已失效")
                    )
                }
                return service.revalidatePreparedStreamWrite(envelope.authToken, prepared)
            }

            override suspend fun prepare(path: String, fileSize: Long): Result<Boolean> {
                return withWebRtcStreamWriteAuthorization(
                    expectedGeneration = generation,
                    currentGeneration = {
                        if (session.isConnectionGenerationActive(generation)) {
                            generation
                        } else {
                            -1
                        }
                    },
                    revalidatePath = ::revalidatedPath,
                ) { writePath ->
                    baseTarget.writer.prepare(writePath, fileSize)
                }
            }

            override suspend fun writeChunk(
                path: String,
                fileSize: Long,
                data: ByteArray,
                offset: Long,
            ): Result<Boolean> {
                return withWebRtcStreamWriteAuthorization(
                    expectedGeneration = generation,
                    currentGeneration = {
                        if (session.isConnectionGenerationActive(generation)) {
                            generation
                        } else {
                            -1
                        }
                    },
                    revalidatePath = ::revalidatedPath,
                ) { writePath ->
                    baseTarget.writer.writeChunk(writePath, fileSize, data, offset)
                }
            }

            override suspend fun commit(path: String, fileSize: Long): Result<Boolean> {
                return withWebRtcStreamWriteAuthorization(
                    expectedGeneration = generation,
                    currentGeneration = {
                        if (session.isConnectionGenerationActive(generation)) {
                            generation
                        } else {
                            -1
                        }
                    },
                    revalidatePath = ::revalidatedPath,
                ) { writePath ->
                    baseTarget.writer.commit(writePath, fileSize)
                }
            }

            override fun requestCleanup(path: String) {
                baseTarget.writer.requestCleanup(prepared.path)
            }

            override fun cleanup(path: String) {
                baseTarget.writer.cleanup(prepared.path)
            }
        }
        val target = baseTarget.copy(
            writer = authorizedWriter,
            transferControlState = controlState,
            ownerGeneration = generation,
        )
        val targetRegistered = session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration ||
                session.receiveTransfers.containsKey(envelope.transferId)
            ) {
                false
            } else {
                session.pendingIncomingFileTargets[envelope.transferId] = target
                true
            }
        }
        if (!targetRegistered) {
            cleanupIncomingFileTargetSafely(target)
            unregisterFileStreamTransferControl(controlState)
            return
        }
        LogKit.i(
            "准备接收文件成功: remote=${session.remoteId} transferId=${envelope.transferId} " +
                "path=${envelope.path} size=${envelope.fileSize}"
        )
        val responseSent = sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.PrepareReceiveResult,
                transferId = envelope.transferId,
                success = true
            ),
            expectedControlState = controlState,
        )
        if (!responseSent) {
            cancelIncomingFileStreamTransfer(
                session = session,
                transferId = envelope.transferId,
                reason = "准备接收响应发送失败",
                expectedControlState = controlState,
            )
            unregisterFileStreamTransferControl(controlState)
        }
    }

    private suspend fun releasePendingReceiveAdmissionIfCurrent(
        session: PeerSession,
        transferId: String,
        generation: Int,
    ) {
        session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration
            ) {
                return@withLock
            }
            session.pendingStripedRanges.remove(transferId)
            session.receiveDeadlines.remove(transferId)
            session.receiveTransferBudget.release(transferId)
        }
    }

    private suspend fun handleRequestSendFile(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        generation: Int,
        responseChannel: WebRtcDataChannel,
        requestOwner: WebRtcPeerAccessTokenOwner,
    ) {
        if (
            !isIssuedPeerAccessTokenValid(
                session = session,
                expectedOwner = requestOwner,
                presentedToken = envelope.authToken,
            )
        ) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "访问令牌不属于当前对端会话"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        val service = fileService ?: run {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "当前设备未启用文件 RPC"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        if (
            !tryAdmitRemoteRequestedFileStream(
                session = session,
                generation = generation,
                transferId = envelope.transferId,
            )
        ) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "待发送文件请求超过安全上限或任务已存在"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        var cleanupControlState: FileStreamTransferControlState? = null
        var cleanupPayloadReadyDeferred: CompletableDeferred<WebRtcFileStreamControlEnvelope>? = null
        var cleanupResultChannel: Channel<WebRtcFileStreamControlEnvelope>? = null
        var lifecycleHandedOff = false
        try {
        val controlState = runCatching {
            registerFileStreamTransferControl(
                transferId = envelope.transferId,
                remoteId = session.remoteId,
                generation = generation,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                requireNew = true,
                ownerSession = session,
                ownerChannel = responseChannel,
                peerAccessTokenOwner = requestOwner,
                locallyIssuedAuthToken = envelope.authToken,
            )
        }.getOrElse {
            releaseRemoteRequestedFileStream(session, generation, envelope.transferId)
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "传输 ID 已属于其他对端会话"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        cleanupControlState = controlState
        val preparedSource = service.prepareStreamRead(envelope.authToken, envelope.path).getOrElse { error ->
            unregisterFileStreamTransferControl(controlState)
            releaseRemoteRequestedFileStream(session, generation, envelope.transferId)
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = error.message ?: "准备发送失败"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        val file = preparedSource.file
        val payloadReadyDeferred = runCatching {
            registerPendingFileStreamPayloadReady(controlState)
        }.getOrElse {
            unregisterFileStreamTransferControl(controlState)
            releaseRemoteRequestedFileStream(session, generation, envelope.transferId)
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "传输 ID 已有等待中的发送任务"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        cleanupPayloadReadyDeferred = payloadReadyDeferred
        val resultChannel = runCatching {
            registerPendingFileStreamResult(controlState)
        }.getOrElse {
            unregisterPendingFileStreamPayloadReady(controlState, payloadReadyDeferred)
            unregisterFileStreamTransferControl(controlState)
            releaseRemoteRequestedFileStream(session, generation, envelope.transferId)
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "传输 ID 已有等待中的发送结果"
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
            return
        }
        cleanupResultChannel = resultChannel
        val responseSent = sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.RequestSendResult,
                transferId = envelope.transferId,
                success = true,
                name = file.name,
                fileSize = file.size,
                mimeType = file.mineType
            ),
            expectedControlState = controlState,
        )
        if (!responseSent) {
            unregisterPendingFileStreamPayloadReady(controlState, payloadReadyDeferred)
            if (unregisterPendingFileStreamResult(controlState, resultChannel)) {
                resultChannel.close()
            }
            unregisterFileStreamTransferControl(controlState)
            releaseRemoteRequestedFileStream(session, generation, envelope.transferId)
            return
        }
        scope.launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = session.sendSemaphore.withPermit {
                    beginOutgoingTransfer(session)
                    try {
                        sendPreparedFile(
                            session = session,
                            file = file,
                            transferId = envelope.transferId,
                            awaitReceiverPayloadReady = payloadReadyDeferred,
                            awaitReceiverResult = resultChannel,
                            controlState = controlState,
                            secureDestination = preparedSource.destination,
                            revalidateSource = {
                                if (
                                    generation != session.generation ||
                                    !isIssuedPeerAccessTokenValid(
                                        session = session,
                                        expectedOwner = requestOwner,
                                        presentedToken = envelope.authToken,
                                    )
                                ) {
                                    Result.failure(
                                        IllegalStateException("对端会话授权已失效")
                                    )
                                } else {
                                    service.revalidatePreparedStreamRead(envelope.authToken, preparedSource)
                                }
                            },
                            revalidateAuthorization = {
                                if (
                                    generation != session.generation ||
                                    !isIssuedPeerAccessTokenValid(
                                        session = session,
                                        expectedOwner = requestOwner,
                                        presentedToken = envelope.authToken,
                                    )
                                ) {
                                    Result.failure(
                                        IllegalStateException("对端会话授权已失效")
                                    )
                                } else {
                                    service.revalidatePreparedStreamRead(
                                        envelope.authToken,
                                        preparedSource,
                                    ).map {}
                                }
                            },
                        )
                    } finally {
                        endOutgoingTransfer(session)
                    }
                }
                if (result.isFailure) {
                    LogKit.w(
                        "按需发送远端文件失败: remote=${session.remoteId} path=${envelope.path} " +
                            "transferId=${envelope.transferId} msg=${result.exceptionOrNull()?.message}"
                    )
                }
            } finally {
                unregisterPendingFileStreamPayloadReady(controlState, payloadReadyDeferred)
                if (unregisterPendingFileStreamResult(controlState, resultChannel)) {
                    resultChannel.close()
                }
                unregisterFileStreamTransferControl(controlState)
                releaseRemoteRequestedFileStream(session, generation, envelope.transferId)
            }
        }
        lifecycleHandedOff = true
        } finally {
            if (!lifecycleHandedOff) {
                val controlState = cleanupControlState
                if (controlState != null) {
                    cleanupPayloadReadyDeferred?.let { deferred ->
                        unregisterPendingFileStreamPayloadReady(controlState, deferred)
                    }
                    cleanupResultChannel?.let { channel ->
                        if (unregisterPendingFileStreamResult(controlState, channel)) {
                            channel.close()
                        }
                    }
                    unregisterFileStreamTransferControl(controlState)
                }
                releaseRemoteRequestedFileStream(session, generation, envelope.transferId)
            }
        }
    }

    private suspend fun handleTransferControlCommand(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        generation: Int,
        responseChannel: WebRtcDataChannel,
    ) {
        val resultType = envelope.type.resultTypeForControl() ?: return
        val controlState = getFileStreamTransferControlForOwner(
            transferId = envelope.transferId,
            remoteId = session.remoteId,
            generation = generation,
            ownerSession = session,
            ownerChannel = responseChannel,
        )
        val result = runCatching {
            if (controlState == null) {
                Result.failure(IllegalStateException("传输不属于当前对端会话"))
            } else {
                applyTransferControlCommand(session, envelope, controlState)
            }
        }.getOrElse { error ->
            Result.failure(error)
        }
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = resultType,
                transferId = envelope.transferId,
                success = result.isSuccess && result.getOrDefault(false),
                errorMessage = result.exceptionOrNull()?.message ?: ""
            ),
            expectedControlState = controlState,
            expectedGeneration = generation.takeIf { controlState == null },
            expectedChannel = responseChannel.takeIf { controlState == null },
        )
    }

    private suspend fun applyTransferControlCommand(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        controlState: FileStreamTransferControlState,
    ): Result<Boolean> {
        val reason = envelope.errorMessage.ifBlank { "任务已取消" }
        return when (envelope.type) {
            WebRtcFileStreamControlType.PauseTransfer -> {
                setFileStreamTransferPaused(controlState, paused = true)
                Result.success(true)
            }

            WebRtcFileStreamControlType.ResumeTransfer -> {
                setFileStreamTransferPaused(controlState, paused = false)
                Result.success(true)
            }

            WebRtcFileStreamControlType.CancelTransfer -> {
                cancelFileStreamTransferControl(controlState, reason)
                cancelIncomingFileStreamTransfer(
                    session = session,
                    transferId = envelope.transferId,
                    reason = reason,
                    expectedControlState = controlState,
                )
                Result.success(true)
            }

            else -> Result.failure(IllegalArgumentException("不支持的文件流控制类型"))
        }
    }

    private suspend fun handlePayloadComplete(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        generation: Int,
        responseChannel: WebRtcDataChannel,
    ) {
        val controlState = getFileStreamTransferControlForOwner(
            transferId = envelope.transferId,
            remoteId = session.remoteId,
            generation = generation,
            ownerSession = session,
            ownerChannel = responseChannel,
        ) ?: return
        val state = session.receiveMutex.withLock {
            session.receiveTransfers[envelope.transferId]
        }
        if (state != null && state.transferControlState !== controlState) return
        if (state == null) {
            rejectReceiveTransferBeforeMetadata(
                session = session,
                transferId = envelope.transferId,
                generation = generation,
                reason = "传输完成前未收到有效元信息",
                notifyPayloadReady = false,
                responseChannel = responseChannel,
            )
            return
        }
        session.receiveMutex.withLock {
            if (session.receiveTransfers[envelope.transferId] === state) {
                session.pendingStripedRanges.remove(envelope.transferId)
                session.receiveDeadlines.remove(envelope.transferId)
            }
        }
        val completion = state.mutex.withLock {
            val missingRanges = state.receivedRangeTracker?.missingRanges(state.totalBytes).orEmpty()
            PayloadCompletionState(
                receivedBytes = state.receivedBytes,
                totalBytes = state.totalBytes,
                missingRanges = buildWebRtcFileStreamMissingRanges(missingRanges, state.totalBytes),
            )
        }
        if (completion.receivedBytes >= completion.totalBytes || completion.missingRanges.isEmpty()) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = true,
                closeStreams = true,
            )
            return
        }
        LogKit.w(
            "文件缺块等待重传: remote=${session.remoteId} transferId=${state.rawTransferId} " +
                "received=${completion.receivedBytes}/${completion.totalBytes} missing=${completion.missingRanges.size}"
        )
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.TransferResult,
                transferId = state.rawTransferId,
                success = false,
                errorMessage = "缺少数据块",
                missingRanges = completion.missingRanges,
            ),
            expectedControlState = controlState,
        )
    }

    private fun handleTransportFrame(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
        sourceChannel: WebRtcDataChannel,
        role: ChannelRole,
        label: String,
        ingressPeerAccessTokenOwner: WebRtcPeerAccessTokenOwner,
    ) {
        if (role != ChannelRole.Control && role != ChannelRole.Legacy) {
            LogKit.w("Ignore transport frame on non-control channel: remote=${session.remoteId} label=$label role=$role")
            return
        }
        val capabilities = runCatching {
            json.decodeFromString(
                WebRtcTransportCapabilities.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull()
        if (capabilities == null) {
            LogKit.w("Ignore invalid transport frame: remote=${session.remoteId} label=$label role=$role size=${payload.size}")
            return
        }
        val sanitized = sanitizeWebRtcTransportCapabilities(capabilities)
        if (
            !session.updateRemoteTransportCapabilitiesAtomically(
                expectedGeneration = generation,
                channel = sourceChannel,
                capabilities = sanitized,
                expectedPeerAccessTokenOwner = ingressPeerAccessTokenOwner,
            )
        ) {
            return
        }
        LogKit.i(
            "Transport capabilities recv: remote=${session.remoteId} platform=${sanitized.platformType} " +
                "profile=${sanitized.profileLabel} streams=${sanitized.maxStreams} " +
                "chunk=${sanitized.maxChunkPayloadBytes} queue=${sanitized.maxStreamQueueCapacity} " +
                "buffered=${sanitized.maxBufferedAmountLimit}/${sanitized.maxTotalBufferedAmountLimit} " +
                "delay=${sanitized.bufferedAmountDelayMs}ms frame=${sanitized.maxFrameBytes}"
        )
    }

    private suspend fun handleDeviceRpcFrame(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
        responseChannel: WebRtcDataChannel,
        requestOwner: WebRtcPeerAccessTokenOwner,
    ) {
        val envelope = runCatching {
            decodeWebRtcDeviceRpcEnvelope(
                payload.copyOfRange(1, payload.size)
            )
        }.getOrElse { error ->
            LogKit.w("RPC 帧解码失败: remote=${session.remoteId} msg=${error.message}")
            return
        }

        if (envelope.isResponse) {
            consumePendingDeviceRpcResponse(
                remoteId = session.remoteId,
                generation = generation,
                sessionInstanceId = session.sessionInstanceId,
                envelope = envelope,
            )
            return
        }
        if (
            generation != session.generation ||
            generation != session.receiveStateGeneration ||
            session.primaryChannel() !== responseChannel
        ) {
            return
        }
        val sendDeviceRpcError:
            suspend (PeerSession, WebRtcDeviceRpcEnvelope, String) -> Unit =
            { ownerSession, requestEnvelope, message ->
                sendDeviceRpcErrorForOwner(
                    session = ownerSession,
                    requestEnvelope = requestEnvelope,
                    message = message,
                    generation = generation,
                    channel = responseChannel,
                )
            }
        if (
            (
                !isCurrentPeerAccessTokenOwner(session, requestOwner) ||
                    (
                        envelope.method != WebRtcDeviceRpcMethod.AccessToken &&
                            !isIssuedPeerAccessTokenValid(session, envelope.authToken)
                        )
                )
        ) {
            return sendDeviceRpcError(session, envelope, "访问令牌不属于当前对端会话")
        }
        suspend fun <T> executeForRequestOwner(block: suspend () -> T): T {
            return executeOwnerBoundDeviceRpc(
                session = session,
                owner = requestOwner,
                authToken = envelope.authToken,
                channel = responseChannel,
                block = block,
            )
        }

        val response = try {
            when (envelope.method) {
                WebRtcDeviceRpcMethod.AccessToken -> {
                    val accessToken = consumePeerAccessTokenDeliveryForOwner(
                        session = session,
                        owner = requestOwner,
                        expectedGeneration = generation,
                        expectedChannel = responseChannel,
                    ) ?: return sendDeviceRpcError(
                        session,
                        envelope,
                        "访问令牌已交付或当前对端会话不可用",
                    )
                    val encodedToken = accessToken.encodeToByteArray()
                    if (encodedToken.size > WEB_RTC_MAX_PEER_ACCESS_TOKEN_BYTES) {
                        return sendDeviceRpcError(session, envelope, "访问令牌超过安全大小限制")
                    }
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = encodedToken,
                    )
                }

                WebRtcDeviceRpcMethod.RootPaths -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val result = executeForRequestOwner {
                        service.rootPaths(envelope.authToken)
                    }
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "获取根路径失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.List -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<ListRequest>(envelope.payload)
                    val result = executeForRequestOwner {
                        service.list(envelope.authToken, request)
                    }.toSerializableResult()
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBuf.encodeToByteArray(result)
                    )
                }

                WebRtcDeviceRpcMethod.Exists -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<PathExistsRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner { service.exists(envelope.authToken, request) },
                    )
                }

                WebRtcDeviceRpcMethod.CreateDirectory -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateDirectoryRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.createDirectory(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.DeleteDirectory -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeleteDirectoryRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.deleteDirectory(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.GetBookmarks -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val result = executeForRequestOwner {
                        service.getBookmarks(envelope.authToken)
                    }
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "获取书签失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.CreateBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.createBookmark(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.UpdateBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val request = ProtoBuf.decodeFromByteArray<UpdateBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.updateBookmark(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.DeleteBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeleteBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.deleteBookmark(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.RenameFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<RenameRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner { service.renames(envelope.authToken, request) },
                    )
                }

                WebRtcDeviceRpcMethod.CreateFolders -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateFolderRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.createFolders(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.CreateFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateFileRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.createFiles(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.DeleteFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeleteRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner { service.deletes(envelope.authToken, request) },
                    )
                }

                WebRtcDeviceRpcMethod.WriteBytes -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<WriteBytesRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.writeBytes(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.ReadBytes -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<ReadBytesRequest>(envelope.payload)
                    val result = executeForRequestOwner {
                        service.readBytes(envelope.authToken, request)
                    }
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "读取文件失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
                        )
                    }
                }

                WebRtcDeviceRpcMethod.GetFileByPath -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathRequest>(envelope.payload)
                    encodeFileSimpleInfoDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.getFileByPath(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.GetFileByPathAndName -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathAndNameRequest>(envelope.payload)
                    encodeFileSimpleInfoDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.getFileByPathAndName(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.GetFileInfoByPath -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathRequest>(envelope.payload)
                    encodeFileInfoDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.getFileInfoByPath(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.GetFileInfoByPathAndName -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathAndNameRequest>(envelope.payload)
                    encodeFileInfoDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.getFileInfoByPathAndName(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.ReadFileLines -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<ReadFileLinesRequest>(envelope.payload)
                    val result = executeForRequestOwner {
                        service.readFileLines(envelope.authToken, request)
                    }
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "读取文件行失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.AppendToFile -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<AppendToFileRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.appendToFile(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.CopyPath -> {
                    val service = fileCopyService
                        ?: return sendDeviceRpcError(session, envelope, DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE)
                    val request = ProtoBuf.decodeFromByteArray<CopyPathRequest>(envelope.payload)
                    val requestedProgressOwner = envelope.copyProgressOwner
                        ?.takeIf(WebRtcCopyProgressOwner::isStructurallyValid)
                        ?: return sendDeviceRpcError(
                            session,
                            envelope,
                            "复制进度 owner 绑定无效",
                        )
                    val requestedProgressRequestId = envelope.copyProgressRequestId
                        .takeIf(::isValidCopyProgressRequestId)
                        ?: return sendDeviceRpcError(
                            session,
                            envelope,
                            "复制进度请求绑定无效",
                        )
                    if (!isValidCopyProgressRequestId(request.requestId)) {
                        return sendDeviceRpcError(
                            session,
                            envelope,
                            "复制进度请求 ID 无效",
                        )
                    }
                    val copyOwner = requestOwner
                    if (
                        !isCurrentPeerAccessTokenOwner(session, copyOwner) ||
                        !isIssuedPeerAccessTokenValid(session, envelope.authToken) ||
                        session.primaryChannel() !== responseChannel
                    ) {
                        return sendDeviceRpcError(session, envelope, "对端会话授权已失效")
                    }
                    lateinit var copyJob: Job
                    copyJob = scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            if (
                                !isCurrentPeerAccessTokenOwner(session, copyOwner) ||
                                !isIssuedPeerAccessTokenValid(session, envelope.authToken) ||
                                session.primaryChannel() !== responseChannel
                            ) {
                                return@launch
                            }
                            var previousProgress: CopyPathProgress? = null
                            service.copyPath(envelope.authToken, request) { progress ->
                                if (
                                    !isCurrentPeerAccessTokenOwner(session, copyOwner) ||
                                    !isIssuedPeerAccessTokenValid(session, envelope.authToken) ||
                                    session.primaryChannel() !== responseChannel
                                ) {
                                    throw CancellationException("对端会话授权已失效")
                                }
                                val boundedProgress =
                                    RemoteCopyProgressPolicy.sanitizeOutgoing(progress)
                                if (
                                    !RemoteCopyProgressPolicy.shouldEmit(
                                        previousProgress,
                                        boundedProgress,
                                    )
                                ) {
                                    return@copyPath
                                }
                                previousProgress = boundedProgress
                                sendCopyProgressEnvelope(
                                    session = session,
                                    copyOwner = copyOwner,
                                    generation = generation,
                                    channel = responseChannel,
                                    envelope = WebRtcCopyProgressEnvelope(
                                        requestId = requestedProgressRequestId,
                                        progress = boundedProgress,
                                        owner = requestedProgressOwner,
                                    )
                                )
                            }
                        } finally {
                            withContext(NonCancellable) {
                                unregisterOwnerBoundRpcJob(
                                    session = session,
                                    owner = copyOwner,
                                    job = copyJob,
                                )
                            }
                        }
                    }
                    if (!registerOwnerBoundRpcJob(session, copyOwner, copyJob)) {
                        copyJob.cancel()
                        return sendDeviceRpcError(session, envelope, "对端会话授权已失效")
                    }
                    copyJob.start()
                    encodeBooleanDeviceRpcResponse(envelope, Result.success(true))
                }

                WebRtcDeviceRpcMethod.ControlCopy -> {
                    val service = fileCopyService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用复制 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CopyPathControlRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(
                        envelope,
                        executeForRequestOwner {
                            service.controlCopy(envelope.authToken, request)
                        },
                    )
                }

                WebRtcDeviceRpcMethod.GetTheme -> {
                    val provider = themeProvider ?: return sendDeviceRpcError(session, envelope, "当前设备未启用主题 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeviceThemeRequest>(envelope.payload)
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBuf.encodeToByteArray(
                            executeForRequestOwner { provider(request.isDark) }
                        )
                    )
                }
            }
        } catch (error: Throwable) {
            if (error is CancellationException) return
            WebRtcDeviceRpcEnvelope(
                requestId = envelope.requestId,
                method = envelope.method,
                isResponse = true,
                errorMessage = error.message ?: "设备 RPC 处理失败"
            )
        }

        sendDeviceRpcEnvelope(
            session = session,
            envelope = response,
            generation = generation,
            channel = responseChannel,
            expectedOwner = requestOwner,
            expectedAuthToken = envelope.authToken.takeIf {
                envelope.method != WebRtcDeviceRpcMethod.AccessToken
            },
        )
    }

    private fun encodeBooleanDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<Boolean>,
    ): WebRtcDeviceRpcEnvelope {
        return WebRtcDeviceRpcEnvelope(
            requestId = requestEnvelope.requestId,
            method = requestEnvelope.method,
            isResponse = true,
            payload = ProtoBuf.encodeToByteArray(result.toSerializableResult())
        )
    }

    private fun encodeBatchBooleanDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<List<Result<Boolean>>>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: "文件操作失败"
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(
                    result.getOrDefault(emptyList()).map { item -> item.toSerializableResult() }
                )
            )
        }
    }

    private fun encodeFileSimpleInfoDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<FileSimpleInfo>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: "获取文件信息失败"
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
            )
        }
    }

    private fun encodeFileInfoDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<FileInfo>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: "获取文件详情失败"
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
            )
        }
    }

    private suspend fun <T> executeOwnerBoundDeviceRpc(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        authToken: String,
        channel: WebRtcDataChannel,
        block: suspend () -> T,
    ): T {
        lateinit var rpcJob: Deferred<T>
        rpcJob = scope.async(start = CoroutineStart.LAZY) {
            try {
                if (
                    !isCurrentPeerAccessTokenOwner(session, owner) ||
                    !isIssuedPeerAccessTokenValid(session, authToken) ||
                    session.primaryChannel() !== channel
                ) {
                    throw CancellationException("对端会话授权已失效")
                }
                val result = block()
                if (
                    !isCurrentPeerAccessTokenOwner(session, owner) ||
                    !isIssuedPeerAccessTokenValid(session, authToken) ||
                    session.primaryChannel() !== channel
                ) {
                    throw CancellationException("对端会话授权已失效")
                }
                result
            } finally {
                withContext(NonCancellable) {
                    unregisterOwnerBoundRpcJob(
                        session = session,
                        owner = owner,
                        job = rpcJob,
                    )
                }
            }
        }
        if (!registerOwnerBoundRpcJob(session, owner, rpcJob)) {
            rpcJob.cancel()
            throw CancellationException("对端会话授权已失效")
        }
        rpcJob.start()
        return rpcJob.await()
    }

    private suspend fun sendDeviceRpcEnvelope(
        session: PeerSession,
        envelope: WebRtcDeviceRpcEnvelope,
        generation: Int,
        channel: WebRtcDataChannel,
        expectedOwner: WebRtcPeerAccessTokenOwner? = null,
        expectedAuthToken: String? = null,
    ) {
        fun isStillOwner(): Boolean {
            return isCurrentPrimaryChannelOwner(session, generation, channel) &&
                (
                    expectedOwner == null ||
                        (
                            isCurrentPeerAccessTokenOwner(session, expectedOwner) &&
                                (
                                    expectedAuthToken == null ||
                                        isIssuedPeerAccessTokenValid(
                                            session,
                                            expectedAuthToken,
                                        )
                                    )
                            )
                    )
        }
        if (!isStillOwner()) return
        val frame = buildDeviceRpcFrame(envelope).getOrElse { error ->
            LogKit.w(
                "丢弃超限设备 RPC 响应: remote=${session.remoteId} requestId=${envelope.requestId} " +
                    "method=${envelope.method} error=${error.message}"
            )
            return
        }
        if (
            !sendFrameWithBackpressure(
                channel = channel,
                frame = frame,
                isStillOwner = { isStillOwner() },
                ownerSession = session,
                ownerGeneration = generation,
                expectedPeerAccessTokenOwner = expectedOwner,
                expectedAuthToken = expectedAuthToken,
            )
        ) {
            LogKit.w("发送设备 RPC 响应失败: remote=${session.remoteId} requestId=${envelope.requestId}")
        }
    }

    internal suspend fun sendCopyProgressEnvelope(
        session: PeerSession,
        copyOwner: WebRtcPeerAccessTokenOwner,
        envelope: WebRtcCopyProgressEnvelope,
        generation: Int,
        channel: WebRtcDataChannel,
    ) {
        val isStillOwner = {
            copyOwner.generation == generation &&
                isCurrentPeerAccessTokenOwner(session, copyOwner) &&
                isCurrentPrimaryChannelOwner(session, generation, channel)
        }
        if (!isStillOwner()) return
        if (
            !envelope.owner.isStructurallyValid() ||
            !isValidCopyProgressRequestId(envelope.requestId)
        ) return
        val encoded = encodeWebRtcCopyProgressEnvelope(envelope)
        RemoteCopyProgressPolicy.validate(encoded.size + 1, envelope.progress)
        val frame = wrapFrame(frameCopyProgress, encoded)
        if (!isStillOwner()) return
        if (
            !sendFrameWithBackpressure(
                channel = channel,
                frame = frame,
                isStillOwner = isStillOwner,
                ownerSession = session,
                ownerGeneration = generation,
                expectedPeerAccessTokenOwner = copyOwner,
            )
        ) {
            LogKit.w("发送复制进度失败: remote=${session.remoteId} requestId=${envelope.requestId}")
        }
    }

    private fun isCurrentPrimaryChannelOwner(
        session: PeerSession,
        generation: Int,
        channel: WebRtcDataChannel,
    ): Boolean {
        return currentPeerSession(session.remoteId) === session &&
            isPeerSessionAuthorized(session) &&
            session.isConnectionGenerationActive(generation) &&
            session.receiveStateGeneration == generation &&
            session.primaryChannel() === channel
    }

    override suspend fun sendFileStreamControlEnvelope(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        expectedControlState: FileStreamTransferControlState?,
        expectedGeneration: Int?,
        expectedChannel: WebRtcDataChannel?,
    ): Boolean {
        val channel = expectedControlState?.ownerChannel
            ?: expectedChannel
            ?: session.primaryChannel()
        if (channel == null) {
            LogKit.w(
                "发送文件流控制消息失败: remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} reason=no-primary-channel"
            )
            return false
        }
        if (expectedControlState != null) {
            if (
                !isCurrentFileStreamTransferControl(expectedControlState) ||
                currentPeerSession(expectedControlState.remoteId) !== session ||
                session.sessionInstanceId != expectedControlState.sessionInstanceId ||
                !session.isConnectionGenerationActive(expectedControlState.generation) ||
                session.receiveStateGeneration != expectedControlState.generation ||
                session.fileStreamAuthorizationEpoch != expectedControlState.authorizationEpoch ||
                session.primaryChannel() !== channel
            ) {
                return false
            }
        } else if (
            (
                expectedGeneration != null &&
                    !session.isConnectionGenerationActive(expectedGeneration)
                ) ||
            (expectedGeneration != null && session.receiveStateGeneration != expectedGeneration) ||
            (expectedChannel != null && session.primaryChannel() !== expectedChannel) ||
            currentPeerSession(session.remoteId) !== session
        ) {
            return false
        }
        val ownerGeneration =
            expectedControlState?.generation ?: expectedGeneration ?: session.generation
        val isStillOwner: () -> Boolean = if (expectedControlState != null) {
            {
                currentPeerSession(expectedControlState.remoteId) === session &&
                    session.sessionInstanceId ==
                        expectedControlState.sessionInstanceId &&
                    session.isConnectionGenerationActive(
                        expectedControlState.generation
                    ) &&
                    session.receiveStateGeneration ==
                        expectedControlState.generation &&
                    session.fileStreamAuthorizationEpoch ==
                        expectedControlState.authorizationEpoch &&
                    session.primaryChannel() === channel
            }
        } else {
            {
                currentPeerSession(session.remoteId) === session &&
                    session.isConnectionGenerationActive(ownerGeneration) &&
                    session.receiveStateGeneration == ownerGeneration &&
                    (expectedChannel == null ||
                        session.primaryChannel() === expectedChannel)
            }
        }
        return sendFileStreamControlEnvelopeOnChannel(
            session,
            envelope,
            channel,
            isStillOwner,
            ownerGeneration,
            expectedControlState,
        )
    }

    private suspend fun sendFileStreamControlEnvelopeOnChannel(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        channel: WebRtcDataChannel,
        isStillOwner: () -> Boolean,
        ownerGeneration: Int,
        expectedControlState: FileStreamTransferControlState?,
    ): Boolean {
        val frame = wrapFrame(frameFileStreamControl, encodeWebRtcFileStreamControlEnvelope(envelope))
        if (
            !sendFrameWithBackpressure(
                channel = channel,
                frame = frame,
                isStillOwner = isStillOwner,
                ownerSession = session,
                ownerGeneration = ownerGeneration,
                expectedFileStreamControl = expectedControlState,
            )
        ) {
            LogKit.w(
                "发送文件流控制消息失败: remote=${session.remoteId} transferId=${envelope.transferId} type=${envelope.type}"
            )
            return false
        } else if (
            envelope.type == WebRtcFileStreamControlType.PayloadReady ||
            envelope.type == WebRtcFileStreamControlType.TransferResult ||
            envelope.type == WebRtcFileStreamControlType.PayloadComplete
        ) {
            LogKit.i(
                "发送文件流控制消息成功: remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} success=${envelope.success} error=${envelope.errorMessage}"
            )
        }
        return true
    }

    private suspend fun sendDeviceRpcErrorForOwner(
        session: PeerSession,
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        message: String,
        generation: Int,
        channel: WebRtcDataChannel,
    ) {
        sendDeviceRpcEnvelope(
            session = session,
            envelope = WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = message
            ),
            generation = generation,
            channel = channel,
        )
    }

    private suspend fun handleMetaFrame(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
        responseChannel: WebRtcDataChannel,
        ingressPeerAccessTokenOwner: WebRtcPeerAccessTokenOwner,
    ) {
        if (!isCurrentPrimaryChannelOwner(session, generation, responseChannel)) return
        val meta = runCatching {
            json.decodeFromString(
                FileMeta.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull() ?: return
        if (
            generation != session.generation ||
            generation != session.receiveStateGeneration
        ) {
            return
        }
        if (
            !WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = meta.id,
                totalBytes = meta.size,
                streams = meta.streams,
                chunkSize = meta.chunkSize,
            )
        ) {
            rejectReceiveTransferBeforeMetadata(
                session = session,
                transferId = meta.id,
                generation = generation,
                reason = "接收传输元信息超过安全限制",
                notifyPayloadReady = meta.streams != null &&
                    WebRtcReceiveStatePolicy.isValidTransferId(meta.id),
                responseChannel = responseChannel,
            )
            return
        }
        val controlState = runCatching {
            claimIncomingFileStreamMetadata(
                transferId = meta.id,
                remoteId = session.remoteId,
                generation = generation,
                ownerSession = session,
                ownerChannel = responseChannel,
                peerAccessTokenOwner = ingressPeerAccessTokenOwner,
            )
        }.getOrElse { error ->
            val reason = error.message ?: "传输 ID 的元信息已存在或属于其他对端会话"
            if (meta.streams != null) {
                sendFileStreamControlEnvelope(
                    session,
                    WebRtcFileStreamControlEnvelope(
                        type = WebRtcFileStreamControlType.PayloadReady,
                        transferId = meta.id,
                        success = false,
                        errorMessage = reason,
                    ),
                    expectedGeneration = generation,
                    expectedChannel = responseChannel,
                )
            }
            LogKit.w(
                "拒绝重复或越权的传输元信息: remote=${session.remoteId} " +
                    "generation=$generation transferId=${meta.id}"
            )
            return
        }
        if (
            generation != session.generation ||
            generation != session.receiveStateGeneration
        ) {
            unregisterFileStreamTransferControl(controlState)
            return
        }
        if (isFileStreamTransferCancelled(controlState)) {
            session.receiveMutex.withLock {
                if (
                    generation != session.generation ||
                    generation != session.receiveStateGeneration
                ) {
                    return@withLock
                }
                session.pendingStripedRanges.remove(meta.id)
                session.receiveDeadlines.remove(meta.id)
            }
            LogKit.i("忽略已取消传输的元信息: remote=${session.remoteId} transferId=${meta.id}")
            return
        }

        var transferBudgetExceeded = false
        var duplicateTransfer = false
        var staleGeneration = false
        val state = session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration
            ) {
                staleGeneration = true
                return@withLock null
            }
            if (session.receiveTransfers.containsKey(meta.id)) {
                duplicateTransfer = true
                session.pendingStripedRanges.remove(meta.id)
                session.receiveDeadlines.remove(meta.id)
                return@withLock null
            }
            if (!session.receiveTransferBudget.tryAdmit(meta.id)) {
                transferBudgetExceeded = true
                return@withLock null
            }
            session.receiveDeadlines.remove(meta.id)
            val incomingFileTarget = session.pendingIncomingFileTargets.remove(meta.id)
            val striped = meta.streams != null
            val rangeTracker = if (striped) {
                session.pendingStripedRanges.remove(meta.id)?.also {
                    it.clampTo(meta.size)
                    it.removeTrackedBytesLimit()
                }
                    ?: ReceivedByteRangeTracker().apply { clampTo(meta.size) }
            } else {
                session.pendingStripedRanges.remove(meta.id)
                null
            }
            val receivedBytes = if (striped) rangeTracker?.totalBytes ?: 0L else 0L
            val tracker = SpeedTracker(::nowMs)
            tracker.start(receivedBytes)
            val newState = ReceiveTransferState(
                progressId = buildWebRtcTransferProgressId(
                    session.remoteId,
                    meta.id,
                    generation,
                    session.sessionInstanceId,
                ),
                rawTransferId = meta.id,
                ownerGeneration = generation,
                name = meta.name,
                totalBytes = meta.size,
                tracker = tracker,
                striped = striped,
                incomingFileTarget = incomingFileTarget,
                transferControlState = controlState,
                receivedRangeTracker = rangeTracker,
                receivedBytes = receivedBytes,
                lastProgressBytes = receivedBytes,
                lastProgressAtMs = nowMs()
            )
            session.receiveTransfers[meta.id] = newState
            session.inboundStreamChannels[meta.id]?.forEach { binding ->
                if (
                    binding.transferId == meta.id &&
                    binding.ownerGeneration == generation &&
                    binding.receiveTransferState == null
                ) {
                    binding.receiveTransferState = newState
                }
            }
            if (!striped) {
                session.receiveOrder.add(meta.id)
            }
            trackPendingReceiveDeadlineLocked(
                session = session,
                transferId = meta.id,
                createdAtMs = nowMs(),
                timeoutMs = WebRtcReceiveStatePolicy.ACTIVE_TRANSFER_DEADLINE_MS,
            )
            newState
        }
        if (state == null) {
            if (staleGeneration) {
                unregisterFileStreamTransferControl(controlState)
                return
            }
            if (transferBudgetExceeded) {
                rejectReceiveTransferBeforeMetadata(
                    session = session,
                    transferId = meta.id,
                    generation = generation,
                    reason = "接收传输数量超过安全上限",
                    notifyPayloadReady = meta.streams != null,
                    responseChannel = responseChannel,
                )
            }
            if (!duplicateTransfer) {
                unregisterFileStreamTransferControl(controlState)
            }
            return
        }

        val (receivedBytes, snapshot) = state.mutex.withLock {
            state.receivedBytes to state.tracker.snapshot()
        }
        LogKit.i(
            "接收文件元信息: remote=${session.remoteId} transferId=${meta.id} striped=${state.striped} " +
                "target=${state.incomingFileTarget?.finalPath ?: "<memory>"} pending=$receivedBytes/${meta.size}"
        )
        val prepareResult = state.incomingFileTarget?.let { target ->
            incomingFilePublishMutex(target.finalPath).withLock pathLock@{
                target.writeMutex.withLock targetLock@{
                    if (!isCurrentReceiveTransferOwner(session, state, generation)) {
                        return@targetLock null
                    }
                    target.prepare()
                }
            }
        } ?: if (state.incomingFileTarget == null) Result.success(true) else return
        if (prepareResult.isFailure || !prepareResult.getOrDefault(false)) {
            val message = prepareResult.exceptionOrNull()?.message ?: "准备接收失败"
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = message,
                closeStreams = true,
            )
            if (state.striped) {
                sendFileStreamControlEnvelope(
                    session,
                    WebRtcFileStreamControlEnvelope(
                        type = WebRtcFileStreamControlType.PayloadReady,
                        transferId = meta.id,
                        success = false,
                        errorMessage = message,
                    ),
                    expectedGeneration = generation,
                    expectedChannel = responseChannel,
                )
            }
            return
        }
        if (state.striped) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PayloadReady,
                    transferId = meta.id,
                    success = true
                ),
                expectedControlState = controlState,
            )
        }
        logTransferMeta(TransferDirection.Receive, meta, session, pendingBytes = receivedBytes)
        updateTransfer(
            TransferProgress(
                id = state.progressId,
                name = meta.name,
                totalBytes = meta.size,
                transferredBytes = receivedBytes,
                speedBytesPerSec = snapshot.instantBytesPerSec,
                direction = TransferDirection.Receive,
                status = TransferStatus.InProgress,
                averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                elapsedMs = snapshot.elapsedMs,
                peerId = session.remoteId,
                peerName = session.peer.name
            )
        )
        if (meta.size == 0L || receivedBytes >= meta.size) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = true,
                closeStreams = true,
            )
        }
    }

    private suspend fun rejectReceiveTransferBeforeMetadata(
        session: PeerSession,
        transferId: String,
        generation: Int,
        reason: String,
        notifyPayloadReady: Boolean,
        responseChannel: WebRtcDataChannel? = null,
    ) {
        var activeTransferExists = false
        var staleGeneration = false
        val target = session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration
            ) {
                staleGeneration = true
                return@withLock null
            }
            session.pendingStripedRanges.remove(transferId)
            session.receiveDeadlines.remove(transferId)
            if (session.receiveTransfers.containsKey(transferId)) {
                activeTransferExists = true
                return@withLock null
            }
            session.receiveOrder.remove(transferId)
            session.receiveTransferBudget.release(transferId)
            session.pendingIncomingFileTargets.remove(transferId)
        }
        if (staleGeneration) return
        if (activeTransferExists) {
            LogKit.w(
                "忽略活动传输的重复无效元信息: remote=${session.remoteId} transferId=$transferId"
            )
            return
        }
        if (target != null) {
            cleanupIncomingFileTargetSafely(target)
            target.localResult?.complete(Result.failure(IllegalStateException(reason)))
            target.transferControlState?.let { control ->
                unregisterFileStreamTransferControl(control)
            }
        }
        if (notifyPayloadReady) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PayloadReady,
                    transferId = transferId,
                    success = false,
                    errorMessage = reason,
                ),
                expectedGeneration = generation,
                expectedChannel = responseChannel,
            )
        }
        closeInboundStreams(session, transferId, generation)
        LogKit.w(
            "拒绝接收传输: remote=${session.remoteId} transferId=$transferId reason=$reason"
        )
    }

    private suspend fun handleChunkFrame(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?,
        sourceChannel: WebRtcDataChannel?,
    ) {
        if (generation != session.generation) return
        if (role == ChannelRole.Stream) {
            if (streamInfo != null) {
                val decoded = WebRtcChunkCodec.decodeViewForKnownStream(
                    buffer = payload,
                    transferId = streamInfo.transferId,
                    transferIdBytes = streamInfo.transferIdBytes,
                    streamIndex = streamInfo.streamIndex,
                    startIndex = 1
                )
                if (decoded != null) {
                    handleStripedChunk(
                        session,
                        decoded,
                        payload,
                        generation,
                        role,
                        streamInfo,
                        sourceChannel,
                    )
                    return
                }
                LogKit.w("Striped chunk decode failed: remote=${session.remoteId} label=$label")
                return
            }
            if (isWebRtcPersistentPayloadChannelLabel(label)) {
                val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
                if (decoded != null) {
                    handleStripedChunk(
                        session,
                        decoded,
                        payload,
                        generation,
                        role,
                        streamInfo,
                        sourceChannel,
                    )
                } else {
                    LogKit.w("Persistent payload chunk decode failed: remote=${session.remoteId} label=$label")
                }
                return
            }
        }

        val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
        val knownTransfer = decoded != null && session.receiveMutex.withLock {
            if (generation != session.generation) {
                false
            } else {
                val state = session.receiveTransfers[decoded.transferId]
                (state != null && state.ownerGeneration == generation) ||
                    (state == null && session.receiveTransferBudget.isAdmitted(decoded.transferId))
            }
        }
        if (decoded != null && knownTransfer) {
            handleStripedChunk(
                session,
                decoded,
                payload,
                generation,
                role,
                streamInfo,
                sourceChannel,
            )
            return
        }
        if (sourceChannel != null) {
            LogKit.w(
                "拒绝缺少传输 ID 的旧版 WebRTC 数据块: " +
                    "remote=${session.remoteId} role=$role label=$label"
            )
            return
        }
        handleLegacyChunk(
            session,
            payload,
            generation,
            role,
            streamInfo,
            sourceChannel,
        )
    }

    private suspend fun handleStripedChunk(
        session: PeerSession,
        chunk: WebRtcChunkCodec.DecodedChunkView,
        frame: ByteArray,
        generation: Int,
        role: ChannelRole,
        streamInfo: StreamLabelInfo?,
        sourceChannel: WebRtcDataChannel?,
    ) {
        val payloadSize = chunk.payloadSize.toLong()
        if (payloadSize <= 0L) return
        if (
            sourceChannel != null &&
            !isCurrentInboundDataChannelOwner(
                session,
                generation,
                role,
                sourceChannel,
                streamInfo,
            )
        ) {
            return
        }
        val responseChannel = session.primaryChannel()
        var state = session.receiveMutex.withLock {
            if (generation != session.generation) {
                null
            } else {
                session.receiveTransfers[chunk.transferId]
                    ?.takeIf { it.ownerGeneration == generation }
            }
        }
        if (state == null) {
            if (generation != session.generation) return
            val pendingControl = getFileStreamTransferControlForOwner(
                transferId = chunk.transferId,
                remoteId = session.remoteId,
                generation = generation,
                ownerSession = session,
                ownerChannel = responseChannel,
            )
            if (pendingControl != null && isFileStreamTransferCancelled(pendingControl)) {
                return
            }
            val rechecked = withWebRtcReceiveStateRecheck(
                mutex = session.receiveMutex,
                activeState = {
                    if (generation != session.generation) {
                        null
                    } else {
                        session.receiveTransfers[chunk.transferId]
                            ?.takeIf { it.ownerGeneration == generation }
                    }
                },
                onPending = {
                    if (generation != session.generation) {
                        return@withWebRtcReceiveStateRecheck PendingStripedChunkDecision.UnknownTransfer
                    }
                    val knownTransfer = isKnownWebRtcPreMetadataTransfer(
                        isAdmitted = session.receiveTransferBudget.isAdmitted(chunk.transferId),
                        hasPendingTarget = session.pendingIncomingFileTargets.containsKey(chunk.transferId),
                        hasInboundStream = session.inboundStreamChannels.containsKey(chunk.transferId),
                    )
                    if (!knownTransfer) {
                        return@withWebRtcReceiveStateRecheck PendingStripedChunkDecision.UnknownTransfer
                    }
                    if (!session.receiveTransferBudget.tryAdmit(chunk.transferId)) {
                        return@withWebRtcReceiveStateRecheck PendingStripedChunkDecision.TransferBudgetExceeded
                    }
                    trackPendingReceiveDeadlineLocked(session, chunk.transferId)
                    PendingStripedChunkDecision.PreMetadataPayload
                }
            )
            when (rechecked) {
                is WebRtcReceiveStateRecheckResult.Active -> state = rechecked.state
                is WebRtcReceiveStateRecheckResult.Pending -> {
                    when (rechecked.result) {
                        PendingStripedChunkDecision.UnknownTransfer -> Unit
                        PendingStripedChunkDecision.TransferBudgetExceeded -> {
                            rejectReceiveTransferBeforeMetadata(
                                session = session,
                                transferId = chunk.transferId,
                                generation = generation,
                                reason = "接收传输数量超过安全上限",
                                notifyPayloadReady = false,
                                responseChannel = responseChannel,
                            )
                        }
                        PendingStripedChunkDecision.PreMetadataPayload -> {
                            rejectReceiveTransferBeforeMetadata(
                                session = session,
                                transferId = chunk.transferId,
                                generation = generation,
                                reason = "元信息确认前不接受文件载荷",
                                notifyPayloadReady = true,
                                responseChannel = responseChannel,
                            )
                        }
                    }
                    return
                }
            }
        }
        val activeState = state
        if (!isCurrentReceiveTransferOwner(session, activeState, generation)) return
        if (
            !isWebRtcChunkWithinDeclaredTransferSize(
                offset = chunk.offset,
                payloadSize = payloadSize,
                totalBytes = activeState.totalBytes,
            )
        ) {
            finalizeIncomingFileTransfer(
                session = session,
                state = activeState,
                success = false,
                errorMessage = "接收分片超出声明文件大小",
                closeStreams = true,
            )
            return
        }
        val rangeTracker = activeState.receivedRangeTracker ?: return
        val incomingFileTarget = activeState.incomingFileTarget
        if (incomingFileTarget != null) {
            val chunkBytes = frame.copyOfRange(chunk.payloadOffset, chunk.payloadOffset + chunk.payloadSize)
            val writeResult = incomingFilePublishMutex(incomingFileTarget.finalPath).withLock pathLock@{
                incomingFileTarget.writeMutex.withLock targetLock@{
                    if (!isCurrentReceiveTransferOwner(session, activeState, generation)) {
                        return@targetLock null
                    }
                    if (
                        sourceChannel != null &&
                        !isCurrentInboundDataChannelOwner(
                            session,
                            generation,
                            role,
                            sourceChannel,
                            streamInfo,
                        )
                    ) {
                        return@targetLock null
                    }
                    incomingFileTarget.writeChunk(chunkBytes, chunk.offset)
                }
            } ?: return
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                if (!isCurrentReceiveTransferOwner(session, activeState, generation)) return
                val message = writeResult.exceptionOrNull()?.message ?: "写入接收文件失败"
                finalizeIncomingFileTransfer(
                    session = session,
                    state = activeState,
                    success = false,
                    errorMessage = message,
                    closeStreams = true,
                )
                return
            }
        }
        if (!isCurrentReceiveTransferOwner(session, activeState, generation)) return
        val decision = try {
            activeState.mutex.withLock {
                if (
                    generation != session.generation ||
                    activeState.ownerGeneration != generation
                ) {
                    return@withLock null
                }
                val added = rangeTracker.add(chunk.offset, payloadSize)
                if (added <= 0L) {
                    return@withLock ReceiveProgressDecision(
                        receivedBytes = activeState.receivedBytes,
                        snapshot = activeState.tracker.snapshot(activeState.receivedBytes),
                        addedBytes = 0L,
                        shouldPublish = false
                    )
                }
                activeState.receivedBytes = rangeTracker.totalBytes.coerceAtMost(activeState.totalBytes)
                val now = nowMs()
                val shouldPublish =
                    activeState.receivedBytes >= activeState.totalBytes ||
                        shouldRefreshTransferProgress(
                            lastProgressBytes = activeState.lastProgressBytes,
                            currentBytes = activeState.receivedBytes,
                            lastProgressAtMs = activeState.lastProgressAtMs,
                            now = now
                        )
                val snapshot = if (shouldPublish) {
                    activeState.lastProgressBytes = activeState.receivedBytes
                    activeState.lastProgressAtMs = now
                    activeState.tracker.update(activeState.receivedBytes)
                } else {
                    activeState.tracker.snapshot(activeState.receivedBytes)
                }
                ReceiveProgressDecision(
                    receivedBytes = activeState.receivedBytes,
                    snapshot = snapshot,
                    addedBytes = added,
                    shouldPublish = shouldPublish
                )
            }
        } catch (_: ReceivedByteRangeBudgetExceededException) {
            if (!isCurrentReceiveTransferOwner(session, activeState, generation)) return
            finalizeIncomingFileTransfer(
                session = session,
                state = activeState,
                success = false,
                errorMessage = "接收分段数量超过安全上限",
                closeStreams = true,
            )
            return
        } ?: return
        if (!isCurrentReceiveTransferOwner(session, activeState, generation)) return
        if (decision.addedBytes <= 0L) return
        incomingFileTarget?.onProgress?.invoke(decision.receivedBytes, activeState.totalBytes)
        if (decision.shouldPublish) {
            updateTransfer(
                TransferProgress(
                    id = activeState.progressId,
                    name = activeState.name,
                    totalBytes = activeState.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )
        }
        if (decision.receivedBytes >= activeState.totalBytes) {
            finalizeIncomingFileTransfer(
                session = session,
                state = activeState,
                success = true,
                closeStreams = true,
            )
        }
    }

    private suspend fun handleLegacyChunk(
        session: PeerSession,
        payload: ByteArray,
        generation: Int,
        role: ChannelRole,
        streamInfo: StreamLabelInfo?,
        sourceChannel: WebRtcDataChannel?,
    ) {
        val bodySize = (payload.size - 1).coerceAtLeast(0)
        if (bodySize <= 0) return
        if (
            sourceChannel != null &&
            !isCurrentInboundDataChannelOwner(
                session,
                generation,
                role,
                sourceChannel,
                streamInfo,
            )
        ) {
            return
        }
        val state = session.receiveMutex.withLock {
            if (generation != session.generation) {
                null
            } else {
                session.receiveOrder.firstOrNull()
                    ?.let(session.receiveTransfers::get)
                    ?.takeIf { it.ownerGeneration == generation }
            }
        } ?: return
        if (!isCurrentReceiveTransferOwner(session, state, generation)) return
        val currentOffset = state.mutex.withLock { state.receivedBytes }
        if (
            !isWebRtcChunkWithinDeclaredTransferSize(
                offset = currentOffset,
                payloadSize = bodySize.toLong(),
                totalBytes = state.totalBytes,
            )
        ) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = "接收分片超出声明文件大小",
                closeStreams = true,
            )
            return
        }
        val incomingFileTarget = state.incomingFileTarget
        if (incomingFileTarget != null) {
            val chunkBytes = payload.copyOfRange(1, payload.size)
            val writeResult = incomingFilePublishMutex(incomingFileTarget.finalPath).withLock pathLock@{
                incomingFileTarget.writeMutex.withLock targetLock@{
                    if (!isCurrentReceiveTransferOwner(session, state, generation)) {
                        return@targetLock null
                    }
                    if (
                        sourceChannel != null &&
                        !isCurrentInboundDataChannelOwner(
                            session,
                            generation,
                            role,
                            sourceChannel,
                            streamInfo,
                        )
                    ) {
                        return@targetLock null
                    }
                    incomingFileTarget.writeChunk(chunkBytes, currentOffset)
                }
            } ?: return
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                if (!isCurrentReceiveTransferOwner(session, state, generation)) return
                val message = writeResult.exceptionOrNull()?.message ?: "写入接收文件失败"
                finalizeIncomingFileTransfer(
                    session = session,
                    state = state,
                    success = false,
                    errorMessage = message,
                    closeStreams = true,
                )
                return
            }
        }
        if (!isCurrentReceiveTransferOwner(session, state, generation)) return
        val decision = state.mutex.withLock {
            if (
                generation != session.generation ||
                state.ownerGeneration != generation
            ) {
                return@withLock null
            }
            state.receivedBytes += bodySize
            val now = nowMs()
            val shouldPublish =
                state.receivedBytes >= state.totalBytes ||
                    shouldRefreshTransferProgress(
                        lastProgressBytes = state.lastProgressBytes,
                        currentBytes = state.receivedBytes,
                        lastProgressAtMs = state.lastProgressAtMs,
                        now = now
                    )
            val snapshot = if (shouldPublish) {
                state.lastProgressBytes = state.receivedBytes
                state.lastProgressAtMs = now
                state.tracker.update(state.receivedBytes)
            } else {
                state.tracker.snapshot(state.receivedBytes)
            }
            ReceiveProgressDecision(
                receivedBytes = state.receivedBytes,
                snapshot = snapshot,
                addedBytes = bodySize.toLong(),
                shouldPublish = shouldPublish
            )
        } ?: return
        if (!isCurrentReceiveTransferOwner(session, state, generation)) return
        if (decision.shouldPublish) {
            updateTransfer(
                TransferProgress(
                    id = state.progressId,
                    name = state.name,
                    totalBytes = state.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )
        }
        if (decision.receivedBytes >= state.totalBytes) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = true,
                closeStreams = true,
            )
        }
    }

    private suspend fun isCurrentReceiveTransferOwner(
        session: PeerSession,
        state: ReceiveTransferState,
        generation: Int,
    ): Boolean {
        val ownsReceiveState = session.receiveMutex.withLock {
            session.isConnectionGenerationActive(generation) &&
            generation == session.receiveStateGeneration &&
                state.ownerGeneration == generation &&
                session.receiveTransfers[state.rawTransferId] === state
        }
        if (!ownsReceiveState) return false
        val controlState = state.transferControlState ?: return false
        return session.isFileStreamTransferControlCurrent(
            expectedGeneration = generation,
            control = controlState,
        )
    }

    private suspend fun finalizeIncomingFileTransfer(
        session: PeerSession,
        state: ReceiveTransferState,
        success: Boolean,
        errorMessage: String = "",
        closeStreams: Boolean = false,
        notifyTransferResult: Boolean = true,
    ) {
        val callerContext = currentCoroutineContext()
        val callerWasCancelled = !callerContext.isActive
        val finalizationSuccess = success && !callerWasCancelled
        val finalizationError = if (callerWasCancelled) {
            errorMessage.ifBlank { "接收任务已取消" }
        } else {
            errorMessage
        }
        val cancellationToRethrow = withContext(NonCancellable) {
            val transferControlState = state.transferControlState
            val ownerChannel = transferControlState?.ownerChannel
                ?: session.primaryChannel()
            val target = state.incomingFileTarget
            val finalized = finalizeCurrentIncomingFileTransfer(
                session = session,
                state = state,
                target = target,
                success = finalizationSuccess,
                errorMessage = finalizationError,
                closeStreams = closeStreams,
                canPublish = { callerContext.isActive },
            )
            if (finalized == null) {
                transferControlState?.let { control ->
                    unregisterFileStreamTransferControl(control)
                }
                target?.localResult?.complete(
                    Result.failure(IllegalStateException("连接已重置"))
                )
                return@withContext null
            }

            try {
            val finalResult = finalized.result
            val outcomeStillCurrent = session.receiveMutex.withLock {
                session.generation == state.ownerGeneration &&
                    session.receiveStateGeneration == state.ownerGeneration &&
                    session.receiveTransfers[state.rawTransferId] == null
            }
            if (outcomeStillCurrent) {
                if (finalResult.isSuccess && finalResult.getOrDefault(false)) {
                    markTransferCompleted(state.progressId, state.totalBytes)
                } else {
                    markTransferFailed(
                        state.progressId,
                        finalResult.exceptionOrNull()?.message
                            ?: finalizationError.ifBlank { "接收文件失败" }
                    )
                }
            }

            if (finalized.channelsToClose.isNotEmpty()) {
                closeInboundStreamChannels(finalized.channelsToClose)
            }
            target?.localResult?.complete(finalResult)
            LogKit.i(
                "接收文件收尾: remote=${session.remoteId} transferId=${state.rawTransferId} " +
                    "success=${finalResult.isSuccess && finalResult.getOrDefault(false)} " +
                    "target=${target?.finalPath ?: "<memory>"} " +
                    "control=${session.controlChannel?.state}:${session.controlChannel?.bufferedAmount ?: 0L} " +
                    "legacy=${session.legacyChannel?.state}:${session.legacyChannel?.bufferedAmount ?: 0L} " +
                    "payload=${session.payloadChannel?.state}:${session.payloadChannel?.bufferedAmount ?: 0L}"
            )
            if (
                target != null &&
                notifyTransferResult &&
                outcomeStillCurrent &&
                ownerChannel != null &&
                session.generation == state.ownerGeneration &&
                session.primaryChannel() === ownerChannel
            ) {
                val notificationSent = withTimeoutOrNull(
                    FILE_STREAM_FINAL_RESULT_NOTIFY_TIMEOUT_MS.milliseconds
                ) {
                    try {
                        sendFileStreamControlEnvelope(
                            session = session,
                            envelope = WebRtcFileStreamControlEnvelope(
                                type = WebRtcFileStreamControlType.TransferResult,
                                transferId = state.rawTransferId,
                                success =
                                    finalResult.isSuccess &&
                                        finalResult.getOrDefault(false),
                                errorMessage =
                                    finalResult.exceptionOrNull()?.message ?:
                                        finalizationError
                            ),
                            expectedControlState = transferControlState,
                            expectedGeneration =
                                state.ownerGeneration.takeIf {
                                    transferControlState == null
                                },
                            expectedChannel =
                                ownerChannel.takeIf {
                                    transferControlState == null
                                },
                        )
                    } catch (error: Throwable) {
                        if (error !is TimeoutCancellationException) {
                            LogKit.w(
                                "发送接收文件终态通知失败: remote=${session.remoteId} " +
                                    "transferId=${state.rawTransferId} " +
                                    "msg=${error.message}"
                            )
                        }
                        false
                    }
                } ?: false
                if (!notificationSent) {
                    LogKit.w(
                        "发送接收文件终态通知超时或被拒绝: remote=${session.remoteId} " +
                            "transferId=${state.rawTransferId}"
                    )
                }
            }
            finalResult.exceptionOrNull() as? CancellationException
            } finally {
                transferControlState?.let { control ->
                    unregisterFileStreamTransferControl(control)
                }
            }
        }
        callerContext.ensureActive()
        cancellationToRethrow?.let { throw it }
    }

    private suspend fun finalizeCurrentIncomingFileTransfer(
        session: PeerSession,
        state: ReceiveTransferState,
        target: IncomingFileTarget?,
        success: Boolean,
        errorMessage: String,
        closeStreams: Boolean,
        canPublish: () -> Boolean,
    ): FinalizedIncomingFileTransfer? {
        var shouldCompletePendingClose = false
        if (target == null) {
            val channelsToClose = detachCurrentReceiveTransferOwner(
                session = session,
                state = state,
                closeStreams = closeStreams,
            ) ?: return null
            val controlState = state.transferControlState
            val publishLease =
                if (success && canPublish() && controlState != null) {
                    session.tryAcquireFilePublishLease(
                        expectedGeneration = state.ownerGeneration,
                        expectedFileStreamControl = controlState,
                    )
                } else {
                    null
                }
            val publishReserved = publishLease != null
            val finalized = try {
                FinalizedIncomingFileTransfer(
                    channelsToClose = channelsToClose,
                    result = finalizeInMemoryReceiveResult(
                        success = success && publishReserved,
                        errorMessage = if (success && !publishReserved) {
                            "接收任务已取消或授权已失效"
                        } else {
                            errorMessage
                        },
                        canPublish = { publishReserved },
                    ),
                )
            } finally {
                if (
                    publishLease != null &&
                    session.releaseFilePublishLease(publishLease)
                ) {
                    shouldCompletePendingClose = true
                }
            }
            if (shouldCompletePendingClose) {
                completePendingConnectionCloseIfReady(session)
            }
            return finalized
        }

        return try {
            incomingFilePublishMutex(target.finalPath).withLock pathLock@{
                target.writeMutex.withLock targetLock@{
                val result = if (success) {
                    val publishLease = session.receiveMutex.withLock {
                        val ownerStillCurrent =
                            canPublish() &&
                                session.isConnectionGenerationActive(
                                    state.ownerGeneration
                                ) &&
                                session.receiveStateGeneration == state.ownerGeneration &&
                                session.receiveTransfers[state.rawTransferId] === state &&
                                session.pendingIncomingFileTargets[state.rawTransferId] === target
                        val controlState = state.transferControlState
                        if (ownerStillCurrent && controlState != null) {
                            session.tryAcquireFilePublishLease(
                                expectedGeneration = state.ownerGeneration,
                                expectedFileStreamControl = controlState,
                            )
                        } else {
                            null
                        }
                    }
                    val commitResult = if (publishLease == null) {
                        Result.failure(IllegalStateException("连接已重置"))
                    } else {
                        try {
                            runCatching {
                                commitIncomingFileTarget(target)
                            }.getOrElse { error ->
                                Result.failure(error)
                            }
                        } finally {
                            if (session.releaseFilePublishLease(publishLease)) {
                                shouldCompletePendingClose = true
                            }
                        }
                    }
                    if (
                        commitResult.isFailure ||
                        !commitResult.getOrDefault(false)
                    ) {
                        runCatching {
                            cleanupIncomingFileTargetLocked(target)
                        }.onFailure { cleanupError ->
                            LogKit.w(
                                "提交失败后的 WebRTC 接收目标清理失败: " +
                                    "transferId=${target.transferId} path=${target.finalPath} " +
                                    "msg=${cleanupError.message}"
                            )
                        }
                    }
                    commitResult
                } else {
                    val cleanupError = runCatching {
                        cleanupIncomingFileTargetLocked(target)
                    }.exceptionOrNull()
                    if (cleanupError != null) {
                        Result.failure(cleanupError)
                    } else {
                        Result.failure(
                            IllegalStateException(errorMessage.ifBlank { "接收文件失败" })
                        )
                    }
                }
                val channelsToClose = detachCurrentReceiveTransferOwner(
                    session = session,
                    state = state,
                    closeStreams = closeStreams,
                ).orEmpty()
                    FinalizedIncomingFileTransfer(
                        channelsToClose = channelsToClose,
                        result = result,
                    )
                }
            }
        } finally {
            if (shouldCompletePendingClose) {
                completePendingConnectionCloseIfReady(session)
            }
        }
    }

    private fun incomingFilePublishMutex(finalPath: String): Mutex {
        val index = (finalPath.hashCode().toUInt() % incomingFilePublishMutexes.size.toUInt()).toInt()
        return incomingFilePublishMutexes[index]
    }

    private suspend fun detachCurrentReceiveTransferOwner(
        session: PeerSession,
        state: ReceiveTransferState,
        closeStreams: Boolean,
    ): List<WebRtcDataChannel>? = session.receiveMutex.withLock {
        if (
            session.generation != state.ownerGeneration ||
            session.receiveStateGeneration != state.ownerGeneration ||
            session.receiveTransfers[state.rawTransferId] !== state
        ) {
            return@withLock null
        }
        session.receiveTransfers.remove(state.rawTransferId)
        session.receiveOrder.remove(state.rawTransferId)
        session.pendingIncomingFileTargets.remove(state.rawTransferId)
        session.pendingStripedRanges.remove(state.rawTransferId)
        session.receiveDeadlines.remove(state.rawTransferId)
        session.receiveTransferBudget.release(state.rawTransferId)
        if (closeStreams) {
            session.inboundStreamChannels
                .remove(state.rawTransferId)
                ?.map { binding -> binding.channel }
                .orEmpty()
        } else {
            emptyList()
        }
    }

    internal suspend fun cancelIncomingFileStreamTransfer(
        session: PeerSession,
        transferId: String,
        reason: String,
        expectedControlState: FileStreamTransferControlState,
    ): Boolean {
        if (
            currentPeerSession(expectedControlState.remoteId) !== session ||
            session.remoteId != expectedControlState.remoteId ||
            session.sessionInstanceId != expectedControlState.sessionInstanceId ||
            session.generation != expectedControlState.generation ||
            session.receiveStateGeneration != expectedControlState.generation ||
            session.fileStreamAuthorizationEpoch != expectedControlState.authorizationEpoch ||
            !isCurrentFileStreamTransferControl(expectedControlState)
        ) {
            return false
        }
        val state = session.receiveMutex.withLock {
            if (
                session.generation != expectedControlState.generation ||
                session.receiveStateGeneration != expectedControlState.generation
            ) {
                return@withLock null
            }
            session.receiveTransfers[transferId]
        }
        if (state != null) {
            if (state.transferControlState !== expectedControlState) return false
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = reason,
                closeStreams = true,
                notifyTransferResult = false,
            )
            return true
        }

        var removedState = false
        val target = session.receiveMutex.withLock {
            if (
                session.generation != expectedControlState.generation ||
                session.receiveStateGeneration != expectedControlState.generation
            ) {
                return@withLock null
            }
            val existingTarget = session.pendingIncomingFileTargets[transferId]
            if (
                existingTarget == null ||
                existingTarget.transferControlState !== expectedControlState
            ) {
                return@withLock null
            }
            val removedTarget = session.pendingIncomingFileTargets.remove(transferId)
            removedState = removedTarget != null
            removedState = session.pendingStripedRanges.remove(transferId) != null || removedState
            removedState = session.receiveDeadlines.remove(transferId) || removedState
            removedState = session.receiveOrder.remove(transferId) || removedState
            removedState = session.receiveTransferBudget.release(transferId) || removedState
            removedTarget
        }
        if (removedState) {
            closeInboundStreams(
                session = session,
                transferId = transferId,
                generation = expectedControlState.generation,
            )
        }
        target?.let {
            cleanupIncomingFileTargetSafely(it)
            it.localResult?.complete(Result.failure(CancellationException(reason)))
            it.transferControlState?.let { control ->
                unregisterFileStreamTransferControl(control)
            }
        }
        return removedState
    }

    private suspend fun commitIncomingFileTarget(target: IncomingFileTarget): Result<Boolean> =
        target.commit()

    override fun onInboundStreamChannelAttached(
        session: PeerSession,
        transferId: String,
        attachedAtMs: Long,
        generation: Int,
    ) {
        scope.launch(Dispatchers.Default) {
            session.receiveMutex.withLock {
                if (
                    generation == session.generation &&
                    generation == session.receiveStateGeneration &&
                    session.inboundStreamChannels.containsKey(transferId) &&
                    !session.receiveTransfers.containsKey(transferId)
                ) {
                    trackPendingReceiveDeadlineLocked(
                        session = session,
                        transferId = transferId,
                        createdAtMs = attachedAtMs,
                    )
                }
            }
        }
    }

    internal fun trackPendingReceiveDeadlineLocked(
        session: PeerSession,
        transferId: String,
        createdAtMs: Long = nowMs(),
        timeoutMs: Long = WebRtcReceiveStatePolicy.PRE_METADATA_DEADLINE_MS,
    ) {
        val added = session.receiveDeadlines.track(transferId, createdAtMs, timeoutMs)
        val generation = session.generation
        val activeCleanupJob = session.receiveStateCleanupJob?.takeIf {
            it.isActive && session.receiveStateCleanupGeneration == generation
        }
        if (!added && activeCleanupJob != null) return
        session.receiveStateCleanupJob?.cancel()
        session.receiveStateCleanupGeneration = generation
        session.receiveStateCleanupJob = scope.launch(Dispatchers.Default) {
            while (isActive && generation == session.generation) {
                val waitMs = session.receiveMutex.withLock {
                    session.receiveDeadlines.millisUntilNextExpiry(nowMs()).also { nextWait ->
                        if (
                            nextWait == null &&
                            session.receiveStateCleanupGeneration == generation
                        ) {
                            session.receiveStateCleanupJob = null
                            session.receiveStateCleanupGeneration = null
                        }
                    }
                } ?: return@launch
                if (waitMs > 0L) {
                    delay(waitMs.milliseconds)
                } else {
                    yield()
                }
                expirePendingReceiveStates(session, generation)
            }
        }
    }

    private suspend fun expirePendingReceiveStates(
        session: PeerSession,
        generation: Int,
    ) {
        val expiredStates = session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration ||
                session.receiveStateCleanupGeneration != generation
            ) {
                return@withLock emptyList()
            }
            session.receiveDeadlines.reclaimExpired(nowMs()).mapNotNull { transferId ->
                session.pendingStripedRanges.remove(transferId)
                val activeState = session.receiveTransfers[transferId]
                if (activeState != null) {
                    return@mapNotNull ExpiredPendingReceiveState(
                        transferId = transferId,
                        target = null,
                        channels = emptyList(),
                        activeState = activeState,
                    )
                }
                session.receiveOrder.remove(transferId)
                session.receiveTransferBudget.release(transferId)
                ExpiredPendingReceiveState(
                    transferId = transferId,
                    target = session.pendingIncomingFileTargets.remove(transferId),
                    channels = session.inboundStreamChannels
                        .remove(transferId)
                        ?.map { binding -> binding.channel }
                        .orEmpty(),
                )
            }
        }
        expiredStates.forEach { expired ->
            val reason = if (expired.activeState == null) {
                "接收传输元信息等待超时"
            } else {
                "接收传输超过最长允许时间"
            }
            expired.activeState?.let { activeState ->
                finalizeIncomingFileTransfer(
                    session = session,
                    state = activeState,
                    success = false,
                    errorMessage = reason,
                    closeStreams = true,
                    notifyTransferResult = false,
                )
            }
            expired.target?.let { target ->
                cleanupIncomingFileTargetSafely(target)
                target.localResult?.complete(Result.failure(IllegalStateException(reason)))
                target.transferControlState?.let { control ->
                    unregisterFileStreamTransferControl(control)
                }
            }
            expired.channels.forEach { channel ->
                runCatching { channel.close() }
            }
            LogKit.w(
                "回收过期接收状态: remote=${session.remoteId} " +
                    "transferId=${expired.transferId} reason=$reason"
            )
        }
    }

    override suspend fun handleStreamClosed(
        session: PeerSession,
        channel: WebRtcDataChannel,
        label: String,
        isPersistentPayloadChannel: Boolean,
        generation: Int,
    ) {
        if (isPersistentPayloadChannel) {
            repeat(3) {
                yield()
                delay(50.milliseconds)
                if (
                    generation != session.generation ||
                    generation != session.receiveStateGeneration ||
                    session.payloadChannel != null
                ) {
                    return
                }
            }
            val activeStates = session.receiveMutex.withLock {
                if (
                    generation != session.generation ||
                    generation != session.receiveStateGeneration ||
                    session.payloadChannel != null
                ) {
                    return@withLock null
                }
                session.pendingStripedRanges.clear()
                session.receiveTransfers.values
                    .filter { it.striped && it.ownerGeneration == generation }
                    .toList()
            } ?: return
            activeStates.forEach { state ->
                if (!isCurrentReceiveTransferOwner(session, state, generation)) return@forEach
                val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
                if (incomplete) {
                    if (session.payloadChannel != null) return
                    finalizeIncomingFileTransfer(
                        session = session,
                        state = state,
                        success = false,
                        errorMessage = "数据通道已关闭",
                        closeStreams = false,
                    )
                }
            }
            return
        }
        val info = parseStreamLabel(label) ?: return
        val closeDecision = session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration
            ) {
                return@withLock null
            }
            val bindings = session.inboundStreamChannels[info.transferId]
                ?: return@withLock null
            val bindingIndex = bindings.indexOfFirst { binding ->
                binding.channel === channel
            }
            if (bindingIndex < 0) return@withLock null

            val binding = bindings.removeAt(bindingIndex)
            if (bindings.isEmpty()) {
                session.inboundStreamChannels.remove(info.transferId)
            }
            val currentState = session.receiveTransfers[info.transferId]
            val ownerMatches =
                binding.transferId == info.transferId &&
                    binding.ownerGeneration == generation &&
                    when (val boundState = binding.receiveTransferState) {
                        null -> currentState == null
                        else -> currentState === boundState
                    }
            if (!ownerMatches) return@withLock null

            if (bindings.isNotEmpty()) {
                return@withLock ClosedInboundStreamDecision(
                    remainingStreams = bindings.size,
                    state = currentState,
                    pendingTarget = null,
                )
            }
            if (currentState != null) {
                return@withLock ClosedInboundStreamDecision(
                    remainingStreams = 0,
                    state = currentState,
                    pendingTarget = null,
                )
            }

            session.pendingStripedRanges.remove(info.transferId)
            session.receiveDeadlines.remove(info.transferId)
            session.receiveTransferBudget.release(info.transferId)
            val target = session.pendingIncomingFileTargets[info.transferId]
                ?.takeIf { pending ->
                    val ownerGeneration =
                        pending.transferControlState?.generation ?: pending.ownerGeneration
                    ownerGeneration == generation
                }
                ?.also {
                    session.pendingIncomingFileTargets.remove(info.transferId)
                }
            ClosedInboundStreamDecision(
                remainingStreams = 0,
                state = null,
                pendingTarget = target,
            )
        } ?: return
        if (closeDecision.remainingStreams > 0) return
        val state = closeDecision.state
        if (state == null) {
            val target = closeDecision.pendingTarget
            if (target != null) {
                cleanupIncomingFileTargetSafely(target)
                target.localResult?.complete(
                    Result.failure(IllegalStateException("数据通道已关闭"))
                )
                target.transferControlState?.let { control ->
                    unregisterFileStreamTransferControl(control)
                }
            }
            return
        }
        // Grace period: onClose can race with pending onMessage data still in the flow buffer.
        // Yield and delay briefly so chunk handlers can finish processing before we declare failure.
        repeat(3) {
            yield()
            delay(50.milliseconds)
            val done = state.mutex.withLock { state.receivedBytes >= state.totalBytes }
            if (done) return
        }
        if (!isCurrentReceiveTransferOwner(session, state, generation)) return
        val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
        if (incomplete) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = "数据通道已关闭",
                closeStreams = true,
            )
        }
    }

    private suspend fun closeInboundStreams(
        session: PeerSession,
        transferId: String,
        generation: Int,
    ) {
        val channels = session.receiveMutex.withLock {
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration
            ) {
                return@withLock null
            }
            session.inboundStreamChannels
                .remove(transferId)
                ?.map { binding -> binding.channel }
        } ?: return
        closeInboundStreamChannels(channels)
    }

    private suspend fun closeInboundStreamChannels(channels: List<WebRtcDataChannel>) {
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
        val deadline = nowMs() + 2000L
        while (nowMs() < deadline) {
            if (channels.all { it.state == WebRtcDataChannelState.Closed }) return
            delay(20.milliseconds)
        }
    }

    override fun startKeepAlive(session: PeerSession, channel: WebRtcDataChannel, generation: Int) {
        val keepAliveJob = scope.launch(start = CoroutineStart.LAZY) {
            val ping = byteArrayOf(frameKeepAlive)
            while (generation == session.generation && channel.state == WebRtcDataChannelState.Open) {
                if (!session.tryReserveDataPlaneSend(generation)) break
                val sent = try {
                    session.sendDataPlaneFrameAtomically(
                        expectedGeneration = generation,
                        channel = channel,
                        frame = ping,
                        requirePrimaryChannel = true,
                    )
                } finally {
                    if (session.releaseDataPlaneSendReservation()) {
                        completePendingConnectionCloseIfReady(session)
                    }
                }
                if (!sent) break
                delay(keepAliveIntervalMs.milliseconds)
            }
        }
        val install = session.installKeepAliveJob(
            expectedGeneration = generation,
            channel = channel,
            job = keepAliveJob,
        )
        if (!install.installed) {
            keepAliveJob.cancel()
            return
        }
        install.previousJob?.cancel()
        keepAliveJob.start()
    }

    override fun stopKeepAlive(
        session: PeerSession,
        expectedGeneration: Int?,
    ) {
        session.detachKeepAliveJob(expectedGeneration)?.cancel()
    }

    override fun closeSessionResources(
        session: PeerSession,
        reason: String,
        expectedGeneration: Int?,
        expectedPeerConnection: WebRtcPeerConnection?,
    ): Int? {
        return closeSessionPeerConnection(
            session = session,
            reason = reason,
            expectedGeneration = expectedGeneration,
            expectedPeerConnection = expectedPeerConnection,
        )
    }

    override fun closeSessionPeerConnection(
        session: PeerSession,
        expectedGeneration: Int?,
        expectedPeerConnection: WebRtcPeerConnection?,
    ): Int? {
        return closeSessionPeerConnection(
            session = session,
            reason = "WebRTC 连接代际已关闭",
            expectedGeneration = expectedGeneration,
            expectedPeerConnection = expectedPeerConnection,
        )
    }

    private fun closeSessionPeerConnection(
        session: PeerSession,
        reason: String,
        expectedGeneration: Int?,
        expectedPeerConnection: WebRtcPeerConnection?,
    ): Int? {
        // 先推进代际，再关闭旧连接，避免旧 onClose/onConnectionStateChange 事件污染新会话状态。
        val generationToClose = expectedGeneration ?: session.generation
        val retiredResources = session.retireConnectionResources(
            expectedGeneration = generationToClose,
            expectedConnection = expectedPeerConnection,
            reason = reason,
        ) ?: return null
        val retiredLifecycle = retiredResources.lifecycle
        val closedTransferOwner = retiredLifecycle.fileStreamOwner
        val closedTokenOwner = retiredLifecycle.peerAccessTokenOwner
        val closedGeneration = retiredLifecycle.closedGeneration
        val nextGeneration = retiredLifecycle.nextGeneration
        stopKeepAlive(session, expectedGeneration = closedGeneration)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            clearSessionReceiveState(
                session = session,
                requestedNextGeneration = nextGeneration,
                reason = reason,
            )
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            cancelOwnerBoundRpcJobs(
                session = session,
                owner = closedTokenOwner,
                reason = reason,
            )
            failFileStreamTransferControlsForOwner(
                owner = closedTransferOwner,
                reason = reason,
            )
            failPendingPeerAccessTokenRequests(
                reason = reason,
                owner = closedTokenOwner,
            )
            failPendingCopyProgressRequests(
                owner = closedTokenOwner,
                reason = reason,
            )
            clearFileStreamTransferTombstonesForSession(
                remoteId = session.remoteId,
                generation = closedGeneration,
                sessionInstanceId = closedTransferOwner.sessionInstanceId,
            )
        }
        retiredResources.channels.forEach { channel ->
            runCatching { channel.close() }
        }
        runCatching { retiredResources.peerConnection?.close() }
        return nextGeneration
    }

    private suspend fun clearSessionReceiveState(
        session: PeerSession,
        requestedNextGeneration: Int,
        reason: String,
    ) = session.receiveStateResetMutex.withLock resetLock@{
        val retiredStates = mutableListOf<ReceiveTransferState>()
        val retiredTargets = mutableListOf<IncomingFileTarget>()
        val retiredChannels = mutableListOf<WebRtcDataChannel>()
        val cleared = session.receiveMutex.withLock {
            if (session.receiveStateGeneration >= requestedNextGeneration) {
                return@withLock false
            }
            if (session.receiveStateCleanupGeneration != null) {
                session.receiveStateCleanupJob?.cancel()
                session.receiveStateCleanupJob = null
                session.receiveStateCleanupGeneration = null
            }
            retiredStates += session.receiveTransfers.values
            retiredStates.forEach { state ->
                state.incomingFileTarget?.let { target ->
                    if (retiredTargets.none { it === target }) {
                        retiredTargets += target
                    }
                }
            }
            session.pendingIncomingFileTargets.values.forEach { target ->
                if (retiredTargets.none { it === target }) {
                    retiredTargets += target
                }
            }
            session.inboundStreamChannels.values.forEach { bindings ->
                bindings.forEach { binding ->
                    retiredChannels += binding.channel
                }
            }
            session.receiveTransfers.clear()
            session.pendingIncomingFileTargets.clear()
            session.pendingStripedRanges.clear()
            session.receiveDeadlines.clear()
            session.receiveTransferBudget.clear()
            session.inboundStreamChannels.clear()
            session.receiveOrder.clear()
            session.remoteRequestedSendBudget.clear()
            true
        }
        if (!cleared) return@resetLock
        try {
            retiredStates.forEach { state ->
                runCatching {
                    markTransferFailed(state.progressId, reason)
                }.onFailure { error ->
                    LogKit.w(
                        "清理旧代 WebRTC 接收进度失败: remote=${session.remoteId} " +
                            "transferId=${state.rawTransferId} msg=${error.message}"
                    )
                }
            }
            retiredTargets.forEach { target ->
                cleanupIncomingFileTargetSafely(target)
                target.localResult?.complete(Result.failure(IllegalStateException(reason)))
            }
            retiredChannels.forEach { channel ->
                runCatching { channel.close() }
            }
        } finally {
            withContext(NonCancellable) {
                session.receiveMutex.withLock {
                    val reopenGeneration = session.generation
                    if (session.receiveStateGeneration < reopenGeneration) {
                        session.receiveStateGeneration = reopenGeneration
                    }
                    session.remoteRequestedSendBudgetGeneration =
                        session.receiveStateGeneration
                }
            }
        }
    }

    override fun prepareIncomingFileTarget(
        finalPath: String,
        totalBytes: Long,
        transferId: String,
        secureDestination: ContainedDestination?,
        onProgress: (suspend (Long, Long) -> Unit)?,
        localResult: CompletableDeferred<Result<Boolean>>?,
        writer: IncomingFileChunkWriter,
    ): IncomingFileTarget {
        val configuredWriter = if (writer === FileSystemIncomingFileChunkWriter) {
            incomingFileChunkWriterFactory?.invoke(finalPath, totalBytes, transferId, onProgress)
                ?: writer
        } else {
            writer
        }
        val resolvedWriter = if (configuredWriter === FileSystemIncomingFileChunkWriter) {
            if (secureDestination != null) {
                OwnerScopedFileSystemIncomingFileChunkWriter(
                    finalDestination = secureDestination,
                    expectedBytes = totalBytes,
                )
            } else {
                OwnerScopedFileSystemIncomingFileChunkWriter(
                    finalPath = finalPath,
                    expectedBytes = totalBytes,
                )
            }
        } else {
            configuredWriter
        }
        return IncomingFileTarget(
            transferId = transferId,
            finalPath = finalPath,
            totalBytes = totalBytes,
            onProgress = onProgress,
            localResult = localResult,
            writer = resolvedWriter,
        )
    }

    private suspend fun cleanupIncomingFileTargetSafely(target: IncomingFileTarget) {
        withContext(NonCancellable) {
            runCatching {
                target.requestCleanup()
            }.onFailure { error ->
                LogKit.w(
                    "请求清理 WebRTC 接收目标失败: transferId=${target.transferId} " +
                        "path=${target.finalPath} msg=${error.message}"
                )
            }
            runCatching {
                incomingFilePublishMutex(target.finalPath).withLock {
                    target.writeMutex.withLock {
                        cleanupIncomingFileTargetLocked(target)
                    }
                }
            }.onFailure { error ->
                LogKit.w(
                    "清理 WebRTC 接收目标失败: transferId=${target.transferId} " +
                        "path=${target.finalPath} msg=${error.message}"
                )
            }
        }
    }

    private fun cleanupIncomingFileTargetLocked(target: IncomingFileTarget) {
        target.cleanup()
    }

    override suspend fun cleanupIncomingFileTarget(target: IncomingFileTarget) {
        cleanupIncomingFileTargetSafely(target)
    }

    override fun failActiveTransfersForPeer(
        peerId: String,
        reason: String,
        generation: Int?,
        sessionInstanceId: String?,
    ) {
        val ownerPrefix = if (generation != null && sessionInstanceId != null) {
            "$peerId::$generation::$sessionInstanceId::"
        } else {
            null
        }
        fun belongsToOwner(progress: TransferProgress): Boolean {
            return progress.peerId == peerId &&
                (ownerPrefix == null || progress.id.startsWith(ownerPrefix))
        }
        val active = buildMap {
            latestTransfers.values.forEach { progress ->
                if (belongsToOwner(progress)) {
                    put(progress.id, progress)
                }
            }
            _transfers.value.values.forEach { progress ->
                if (belongsToOwner(progress)) {
                    put(progress.id, progress)
                }
            }
        }
        active.values
            .filter { it.status == TransferStatus.InProgress }
            .forEach { progress ->
                markTransferFailed(progress.id, reason)
            }
    }

    override suspend fun cleanupRetiredFileStreamTransferOwner(
        session: PeerSession,
        owner: FileStreamTransferControlOwner,
        reason: String,
    ) {
        failFileStreamTransferControlsForOwner(owner, reason)
        val states = session.receiveMutex.withLock {
            session.receiveTransfers.values
                .filter { state ->
                    state.transferControlState?.cleanupOwner == owner
                }
                .toList()
        }
        states.forEach { state ->
            val channels = detachCurrentReceiveTransferOwner(
                session = session,
                state = state,
                closeStreams = true,
            ) ?: return@forEach
            state.incomingFileTarget?.let { target ->
                cleanupIncomingFileTargetSafely(target)
                target.localResult?.complete(
                    Result.failure(IllegalStateException(reason))
                )
            }
            markTransferFailed(state.progressId, reason)
            channels.forEach { channel ->
                runCatching { channel.close() }
            }
        }

        val orphaned = session.receiveMutex.withLock {
            session.pendingIncomingFileTargets.entries
                .filter { (_, target) ->
                    target.transferControlState?.cleanupOwner == owner
                }
                .map { (transferId, target) ->
                    session.pendingIncomingFileTargets.remove(transferId)
                    session.pendingStripedRanges.remove(transferId)
                    session.receiveDeadlines.remove(transferId)
                    session.receiveTransferBudget.release(transferId)
                    val channels = session.inboundStreamChannels
                        .remove(transferId)
                        ?.map { binding -> binding.channel }
                        .orEmpty()
                    target to channels
                }
        }
        orphaned.forEach { (target, channels) ->
            cleanupIncomingFileTargetSafely(target)
            target.localResult?.complete(
                Result.failure(IllegalStateException(reason))
            )
            channels.forEach { channel ->
                runCatching { channel.close() }
            }
        }
    }

}
