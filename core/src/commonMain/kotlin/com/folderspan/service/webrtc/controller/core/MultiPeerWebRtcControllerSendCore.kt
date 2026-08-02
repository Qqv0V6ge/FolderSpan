package com.folderspan.service.webrtc.controller.core

import com.folderspan.security.ContainedDestination
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.security.readChunks
import com.folderspan.PlatformType
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.randomString
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.toResult
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.signaling.SignalingMessage
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

internal fun formatWebRtcFileReadFailure(error: Throwable?): String {
    val reason = error?.message.orEmpty()
    return if (reason.isBlank()) {
        "读取文件失败"
    } else {
        "读取文件失败: $reason"
    }
}

internal const val FILE_STREAM_RESULT_CHANNEL_CAPACITY = 1

internal fun createPendingFileStreamResultChannel(
    capacity: Int = FILE_STREAM_RESULT_CHANNEL_CAPACITY,
): Channel<WebRtcFileStreamControlEnvelope> {
    require(capacity > 0)
    return Channel(capacity)
}

internal suspend fun <T> withWebRtcStreamSendAuthorization(
    expectedGeneration: Int,
    currentGeneration: () -> Int,
    revalidateAuthorization: (suspend () -> Result<Unit>)?,
    sendChunk: suspend () -> T,
): T {
    if (currentGeneration() != expectedGeneration) {
        throw IllegalStateException("连接已重置")
    }
    revalidateAuthorization?.invoke()?.getOrThrow()
    if (currentGeneration() != expectedGeneration) {
        throw IllegalStateException("连接已重置")
    }
    revalidateAuthorization?.invoke()?.getOrThrow()
    if (currentGeneration() != expectedGeneration) {
        throw IllegalStateException("连接已重置")
    }
    return sendChunk()
}

@OptIn(ExperimentalSerializationApi::class)
abstract class MultiPeerWebRtcControllerSendCore(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerCore(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    internal fun resolveActiveTransferSession(): PeerSession? {
        val preferred = _suggestedRemoteId.value
        val sessions = currentPeerSessionsSnapshot()
        val selected = chooseTransferTargetPeerId(
            selectedPeerId = _selectedTransferPeerId.value,
            preferredPeerId = preferred,
            connectedPeerIds =
                sessions
                    .filter { it.isConnected() }
                    .mapTo(mutableSetOf()) { it.remoteId },
            availablePeerIds = _availablePeers.value.mapTo(mutableSetOf()) { it.id }
        )
        if (selected != _selectedTransferPeerId.value) {
            _selectedTransferPeerId.value = selected
            publishPeerSessionStates()
        }
        return selected?.let(::currentPeerSession)?.takeIf { it.isConnected() }
    }

    internal suspend fun sendFile(session: PeerSession, file: FileSimpleInfo) {
        if (file.isDirectory) {
            updateTransfer(
                TransferProgress(
                    id = buildWebRtcTransferProgressId(
                        session.remoteId,
                        "${file.path}-${nowMs()}",
                        session.generation,
                        session.sessionInstanceId,
                    ),
                    name = file.name,
                    totalBytes = 0L,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.Failed,
                    errorMessage = "暂不支持目录发送",
                    peerId = session.remoteId,
                    peerName = session.peer.name
                ),
                force = true
            )
            return
        }

        val transferId = 12.randomString(includeSpecial = false)
        val generation = session.generation
        val ownerChannel = session.primaryChannel()
        val owner = session.peerAccessTokenOwner()
        val controlState = if (
            ownerChannel != null &&
            isCurrentPeerAccessTokenOwner(session, owner) &&
            session.isConnectionGenerationActive(generation) &&
            session.receiveStateGeneration == generation &&
            session.primaryChannel() === ownerChannel
        ) {
            runCatching {
                registerFileStreamTransferControl(
                    transferId = transferId,
                    remoteId = session.remoteId,
                    generation = generation,
                    direction = TransferDirection.Send,
                    localSendsPayload = true,
                    requireNew = true,
                    ownerSession = session,
                    ownerChannel = ownerChannel,
                    peerAccessTokenOwner = owner,
                )
            }.getOrNull()
        } else {
            null
        }
        if (controlState == null) {
            updateTransfer(
                TransferProgress(
                    id = buildWebRtcTransferProgressId(
                        session.remoteId,
                        transferId,
                        generation,
                        session.sessionInstanceId,
                    ),
                    name = file.name,
                    totalBytes = file.size,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.Failed,
                    errorMessage = "对端会话授权已失效",
                    peerId = session.remoteId,
                    peerName = session.peer.name,
                ),
                force = true,
            )
            return
        }
        beginOutgoingTransfer(session)
        try {
            sendPreparedFile(
                session = session,
                file = file,
                transferId = transferId,
                controlState = controlState,
            )
        } finally {
            withContext(NonCancellable) {
                try {
                    endOutgoingTransfer(session)
                } finally {
                    unregisterFileStreamTransferControl(controlState)
                }
            }
        }
    }

    internal suspend fun sendPreparedFile(
        session: PeerSession,
        file: FileSimpleInfo,
        transferId: String,
        awaitReceiverPayloadReady: CompletableDeferred<WebRtcFileStreamControlEnvelope>? = null,
        awaitReceiverResult: Channel<WebRtcFileStreamControlEnvelope>? = null,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        controlState: FileStreamTransferControlState? = null,
        secureDestination: ContainedDestination? = null,
        revalidateSource: (suspend () -> Result<FileSimpleInfo>)? = null,
        revalidateAuthorization: (suspend () -> Result<Unit>)? = null,
    ): Result<Long> {
        var remoteFailureNotified = false
        suspend fun notifyRemoteFailure(reason: String) {
            if (remoteFailureNotified) return
            remoteFailureNotified = true
            cancelFileStreamTransferQuietly(
                session = session,
                transferId = transferId,
                reason = reason.ifBlank { "发送失败" },
                expectedControlState = controlState,
            )
        }
        suspend fun currentSource(): Result<FileSimpleInfo> {
            val current = revalidateSource?.invoke() ?: return Result.success(file)
            return current.mapCatching { candidate ->
                if (
                    candidate.path != file.path ||
                    candidate.name != file.name ||
                    candidate.size != file.size ||
                    candidate.isDirectory
                ) {
                    throw IllegalStateException("流式读取目标已变化")
                }
                candidate
            }
        }
        val activeTransferCount = session.outgoingTransferMutex.withLock {
            session.activeOutgoingTransferCount.coerceAtLeast(1)
        }
        session.peerConnection ?: run {
            val error = IllegalStateException("目标设备连接未就绪")
            notifyRemoteFailure(error.message ?: "目标设备连接未就绪")
            return Result.failure(error)
        }
        val control = session.controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
            ?: session.primaryChannel()
            ?: run {
                val error = IllegalStateException("目标设备数据通道未打开")
                notifyRemoteFailure(error.message ?: "目标设备数据通道未打开")
                return Result.failure(error)
            }
        val generation = session.generation
        val progressId = buildWebRtcTransferProgressId(
            session.remoteId,
            transferId,
            generation,
            session.sessionInstanceId,
        )
        val tracker = SpeedTracker(::nowMs)
        val deliveryMode = resolveStreamDeliveryMode()
        val plan = adaptWebRtcTransferPlanForConcurrency(
            plan = resolveNegotiatedTransferPlan(session, deliveryMode),
            activeTransferCount = activeTransferCount
        )
        val tuning = plan.tuning
        val chunkSize = resolveWebRtcChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = true,
            frameLimitBytes = plan.frameLimitBytes
        )
        val streamQueueCapacity = plan.streamQueueCapacity

        updateTransfer(
            TransferProgress(
                id = progressId,
                name = file.name,
                totalBytes = file.size,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                direction = TransferDirection.Send,
                status = TransferStatus.InProgress,
                peerId = session.remoteId,
                peerName = session.peer.name
            )
        )
        awaitFileStreamTransferRunning(controlState)

        val payloadChannel = ensurePersistentPayloadChannel(
            session = session,
            ordered = deliveryMode.ordered,
            maxRetransmits = deliveryMode.maxRetransmits,
            generation = generation
        )
        if (payloadChannel == null) {
            markTransferFailed(progressId, "数据通道未打开")
            notifyRemoteFailure("数据通道未打开")
            return Result.failure(IllegalStateException("数据通道未打开"))
        }
        val openChannels = listOf(payloadChannel)
        LogKit.i(
            "Payload channel ready: peer=${session.remoteId} transferId=$transferId " +
                "label=${payloadChannel.label} open=${openChannels.size} " +
                "delivery=${deliveryMode.label} profile=${plan.profileLabel} source=${plan.source} " +
                "chunk=$chunkSize queue=$streamQueueCapacity " +
                "buffered=${tuning.bufferedAmountLimit}/${tuning.totalBufferedAmountLimit}"
        )

        val meta = FileMeta(
            id = transferId,
            name = file.name,
            size = file.size,
            mime = file.mineType,
            streams = openChannels.size,
            chunkSize = chunkSize
        )
        val metaPayload = json.encodeToString(FileMeta.serializer(), meta).encodeToByteArray()
        val isStillConnectionOwner = {
            session.isConnectionGenerationActive(generation) &&
                session.receiveStateGeneration == generation &&
                session.primaryChannel() === control
        }
        if (
            !sendFrameWithBackpressure(
                channel = control,
                frame = wrapFrame(frameMeta, metaPayload),
                isStillOwner = isStillConnectionOwner,
                ownerSession = session,
                ownerGeneration = generation,
                expectedFileStreamControl = controlState,
            )
        ) {
            markTransferFailed(progressId, "发送文件信息失败")
            notifyRemoteFailure("发送文件信息失败")
            return Result.failure(IllegalStateException("发送文件信息失败"))
        }
        logTransferMeta(TransferDirection.Send, meta, session)

        if (awaitReceiverPayloadReady != null) {
            val payloadReady = awaitFileStreamDeferredResult(
                deferred = awaitReceiverPayloadReady,
                timeoutMs = fileStreamPrepareTimeoutMs,
                controlState = controlState,
                suspendTimeoutWhilePaused = true,
            ).getOrElse { error ->
                val message = error.message ?: "接收端未就绪"
                notifyRemoteFailure(message)
                markTransferFailed(progressId, message)
                return Result.failure(error)
            }
            if (!payloadReady.success) {
                val message = payloadReady.errorMessage.ifBlank { "接收端未就绪" }
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }
        }

        if (file.size == 0L) {
            if (awaitReceiverResult != null) {
                val receiverResult = awaitReceiverTransferResult(
                    session = session,
                    transferId = transferId,
                    fileSize = file.size,
                    tracker = tracker,
                    awaitReceiverResult = awaitReceiverResult,
                    controlState = controlState,
                )
                if (receiverResult.isFailure) {
                    val failure = receiverResult.exceptionOrNull() ?: IllegalStateException("接收端写入失败")
                    notifyRemoteFailure(failure.message ?: "接收端写入失败")
                    return Result.failure(failure)
                }
                if (!receiverResult.getOrThrow().success) {
                    val message = receiverResult.getOrThrow().errorMessage.ifBlank { "接收端写入失败" }
                    notifyRemoteFailure(message)
                    return Result.failure(IllegalStateException(message))
                }
            }
            markTransferCompleted(progressId, 0L)
            return Result.success(0L)
        }

        tracker.start()
        return try {
            val sentBytes = sendStripedTransfer(
                session = session,
                progressId = progressId,
                transferId = transferId,
                name = file.name,
                totalBytes = file.size,
                channels = openChannels,
                tuning = tuning,
                streamQueueCapacity = streamQueueCapacity,
                framePayloadCapacity = chunkSize,
                generation = generation,
                tracker = tracker,
                onProgress = onProgress,
                controlState = controlState,
                revalidateAuthorization = revalidateAuthorization,
            ) { emit ->
                val payloadFile = currentSource().getOrElse { error -> throw error }
                val chunks = if (secureDestination != null) {
                    platformHandleBoundLocalPathAccess().readChunks(
                        destination = secureDestination,
                        start = 0L,
                        end = payloadFile.size,
                        chunkSize = chunkSize,
                    )
                } else {
                    FileUtils.readFileChunks(payloadFile.path, chunkSize.toLong())
                        .map { result ->
                            result.map { (index, data) -> index * chunkSize.toLong() to data }
                        }
                }
                chunks.collect { result ->
                    awaitFileStreamTransferRunning(controlState)
                    if (result.isFailure) {
                        val cause = result.exceptionOrNull()
                        throw IllegalStateException(formatWebRtcFileReadFailure(cause), cause)
                    }
                    val (offset, data) = result.getOrNull() ?: return@collect
                    emit(OutgoingChunk.Payload(offset = offset, data = data))
                }
            }
            if (sentBytes >= file.size) {
                awaitFileStreamTransferRunning(controlState)
                awaitStreamChannelsDrainedOrThrow(
                    transferId, openChannels, tuning,
                    averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec,
                    isRelay = session.isRelayConnection,
                    controlState = controlState,
                )
                onProgress?.invoke(sentBytes, file.size)
                if (awaitReceiverResult != null) {
                    val recoveryFileResult = currentSource()
                    if (recoveryFileResult.isFailure) {
                        val failure = recoveryFileResult.exceptionOrNull()
                            ?: IllegalStateException("流式读取目标校验失败")
                        notifyRemoteFailure(failure.message ?: "流式读取目标校验失败")
                        return Result.failure(failure)
                    }
                    val recoveryResult = completeStripedTransferWithRecovery(
                        session = session,
                        control = control,
                        file = recoveryFileResult.getOrThrow(),
                        transferId = transferId,
                        progressId = progressId,
                        channels = openChannels,
                        tuning = tuning,
                        streamQueueCapacity = streamQueueCapacity,
                        chunkSize = chunkSize,
                        generation = generation,
                        tracker = tracker,
                        awaitReceiverResult = awaitReceiverResult,
                        controlState = controlState,
                        revalidateAuthorization = revalidateAuthorization,
                    )
                    if (recoveryResult.isFailure) {
                        val failure = recoveryResult.exceptionOrNull() ?: IllegalStateException("接收端写入失败")
                        notifyRemoteFailure(failure.message ?: "接收端写入失败")
                        return Result.failure(failure)
                    }
                }
                markTransferCompleted(progressId, sentBytes)
            }
            Result.success(sentBytes)
        } catch (error: Throwable) {
            if (_transfers.value[progressId]?.status != TransferStatus.Failed) {
                markTransferFailed(progressId, error.message ?: "发送失败")
            }
            notifyRemoteFailure(error.message ?: "发送失败")
            Result.failure(error)
        }
    }

    private suspend fun completeStripedTransferWithRecovery(
        session: PeerSession,
        control: WebRtcDataChannel,
        file: FileSimpleInfo,
        transferId: String,
        progressId: String,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        streamQueueCapacity: Int,
        chunkSize: Int,
        generation: Int,
        tracker: SpeedTracker,
        awaitReceiverResult: Channel<WebRtcFileStreamControlEnvelope>,
        controlState: FileStreamTransferControlState?,
        revalidateAuthorization: (suspend () -> Result<Unit>)?,
    ): Result<Unit> {
        repeat(fileStreamRecoveryMaxRounds) { round ->
            awaitFileStreamTransferRunning(controlState)
            if (
                !sendPayloadCompleteFrame(
                    session,
                    control,
                    transferId,
                    round,
                    generation,
                    controlState,
                )
            ) {
                markTransferFailed(progressId, "发送传输完成确认失败")
                return Result.failure(IllegalStateException("发送传输完成确认失败"))
            }
            val receiverResult = awaitReceiverTransferResult(
                session = session,
                transferId = transferId,
                fileSize = file.size,
                tracker = tracker,
                awaitReceiverResult = awaitReceiverResult,
                controlState = controlState,
            )
            val envelope = receiverResult.getOrElse { error ->
                return Result.failure(error)
            }
            if (envelope.success) {
                return Result.success(Unit)
            }

            val missingRanges = normalizeWebRtcFileStreamMissingRanges(envelope.missingRanges, file.size)
            if (missingRanges.isEmpty()) {
                val message = envelope.errorMessage.ifBlank { "接收端写入失败" }
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }
            if (round == fileStreamRecoveryMaxRounds - 1) {
                val message = "缺块重传仍未完成: ranges=${missingRanges.size}"
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }

            LogKit.w(
                "开始缺块重传: transferId=$transferId round=${round + 1}/$fileStreamRecoveryMaxRounds " +
                    "ranges=${missingRanges.size}"
            )
            retransmitMissingRanges(
                session = session,
                progressId = progressId,
                transferId = transferId,
                name = file.name,
                totalBytes = file.size,
                file = file,
                missingRanges = missingRanges,
                channels = channels,
                tuning = tuning,
                streamQueueCapacity = streamQueueCapacity,
                framePayloadCapacity = chunkSize,
                generation = generation,
                controlState = controlState,
                revalidateAuthorization = revalidateAuthorization,
            )
            awaitFileStreamTransferRunning(controlState)
            awaitStreamChannelsDrainedOrThrow(
                transferId = transferId,
                channels = channels,
                tuning = tuning,
                averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec,
                isRelay = session.isRelayConnection,
                controlState = controlState,
            )
        }
        return Result.failure(IllegalStateException("缺块重传超出上限"))
    }

    private suspend fun retransmitMissingRanges(
        session: PeerSession,
        progressId: String,
        transferId: String,
        name: String,
        totalBytes: Long,
        file: FileSimpleInfo,
        missingRanges: List<WebRtcFileStreamMissingRange>,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        streamQueueCapacity: Int,
        framePayloadCapacity: Int,
        generation: Int,
        controlState: FileStreamTransferControlState?,
        revalidateAuthorization: (suspend () -> Result<Unit>)?,
    ) {
        val recoveryTracker = SpeedTracker(::nowMs).apply { start() }
        sendStripedTransfer(
            session = session,
            progressId = progressId,
            transferId = transferId,
            name = name,
            totalBytes = totalBytes,
            channels = channels,
            tuning = tuning,
            streamQueueCapacity = streamQueueCapacity,
            framePayloadCapacity = framePayloadCapacity,
            generation = generation,
            tracker = recoveryTracker,
            reportProgress = false,
            controlState = controlState,
            revalidateAuthorization = revalidateAuthorization,
        ) { emit ->
            splitWebRtcFileStreamMissingRanges(missingRanges, framePayloadCapacity).forEach { range ->
                awaitFileStreamTransferRunning(controlState)
                FileUtils.readFileRangeChunks(
                    path = file.path,
                    start = range.startOffset,
                    end = range.endOffsetExclusive,
                    chunkSize = framePayloadCapacity.toLong(),
                ).collect { result ->
                    awaitFileStreamTransferRunning(controlState)
                    if (result.isFailure) {
                        throw IllegalStateException(result.exceptionOrNull()?.message ?: "读取缺块失败")
                    }
                    val (offset, data) = result.getOrNull() ?: return@collect
                    emit(OutgoingChunk.Payload(offset = offset, data = data))
                }
            }
        }
    }

    private suspend fun sendPayloadCompleteFrame(
        session: PeerSession,
        control: WebRtcDataChannel,
        transferId: String,
        round: Int,
        generation: Int,
        controlState: FileStreamTransferControlState?,
    ): Boolean {
        val frame = wrapFrame(
            frameFileStreamControl,
            encodeWebRtcFileStreamControlEnvelope(
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PayloadComplete,
                    transferId = transferId,
                    errorMessage = if (round > 0) "recovery-round-$round" else "",
                )
            )
        )
        val isStillOwner = {
            session.isConnectionGenerationActive(generation) &&
                session.receiveStateGeneration == generation &&
                session.primaryChannel() === control
        }
        val sent = sendFrameWithBackpressure(
            channel = control,
            frame = frame,
            isStillOwner = isStillOwner,
            ownerSession = session,
            ownerGeneration = generation,
            expectedFileStreamControl = controlState,
        )
        if (sent) {
            LogKit.i("发送文件流控制消息成功: remote=${session.remoteId} transferId=$transferId type=PayloadComplete")
        } else {
            LogKit.w("发送文件流控制消息失败: remote=${session.remoteId} transferId=$transferId type=PayloadComplete")
        }
        return sent
    }

    internal suspend fun sendRandomPayload(session: PeerSession, sizeBytes: Long) {
        val activeTransferCount = beginOutgoingTransfer(session)
        try {
            session.peerConnection ?: run {
                _lastError.value = "目标设备连接未就绪"
                return
            }
            val control = session.controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
                ?: session.primaryChannel()
                ?: run {
                    _lastError.value = "目标设备数据通道未打开"
                    return
                }
            val rawTransferId = 12.randomString(includeSpecial = false)
            val generation = session.generation
            val progressId = buildWebRtcTransferProgressId(
                session.remoteId,
                rawTransferId,
                generation,
                session.sessionInstanceId,
            )
            val tracker = SpeedTracker(::nowMs)
            val deliveryMode = resolveStreamDeliveryMode()
            val plan = adaptWebRtcTransferPlanForConcurrency(
                plan = resolveNegotiatedTransferPlan(session, deliveryMode),
                activeTransferCount = activeTransferCount
            )
            val tuning = plan.tuning
            val chunkSize = resolveWebRtcChunkPayloadSize(
                tuning = tuning,
                transferId = rawTransferId,
                striped = true,
                frameLimitBytes = plan.frameLimitBytes
            )
            val streamQueueCapacity = plan.streamQueueCapacity
            val displaySize = sizeBytes.formatFileSize()

            updateTransfer(
                TransferProgress(
                    id = progressId,
                    name = "随机数据 $displaySize",
                    totalBytes = sizeBytes,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.InProgress,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )

            val payloadChannel = ensurePersistentPayloadChannel(
                session = session,
                ordered = deliveryMode.ordered,
                maxRetransmits = deliveryMode.maxRetransmits,
                generation = generation
            )
            if (payloadChannel == null) {
                markTransferFailed(progressId, "数据通道未打开")
                return
            }
            val openChannels = listOf(payloadChannel)
            LogKit.i(
                "Payload channel ready: peer=${session.remoteId} transferId=$rawTransferId " +
                    "label=${payloadChannel.label} open=${openChannels.size} " +
                    "delivery=${deliveryMode.label} profile=${plan.profileLabel} source=${plan.source} " +
                    "chunk=$chunkSize queue=$streamQueueCapacity " +
                    "buffered=${tuning.bufferedAmountLimit}/${tuning.totalBufferedAmountLimit}"
            )

            val meta = FileMeta(
                id = rawTransferId,
                name = "random-$displaySize",
                size = sizeBytes,
                mime = "application/octet-stream",
                streams = openChannels.size,
                chunkSize = chunkSize
            )
            val metaPayload = json.encodeToString(FileMeta.serializer(), meta).encodeToByteArray()
            val isStillConnectionOwner = {
                session.isConnectionGenerationActive(generation) &&
                    session.receiveStateGeneration == generation &&
                    session.primaryChannel() === control
            }
            if (
                !sendFrameWithBackpressure(
                    channel = control,
                    frame = wrapFrame(frameMeta, metaPayload),
                    isStillOwner = isStillConnectionOwner,
                    ownerSession = session,
                    ownerGeneration = generation,
                )
            ) {
                markTransferFailed(progressId, "发送文件信息失败")
                return
            }
            logTransferMeta(TransferDirection.Send, meta, session)

            tracker.start()
            try {
                val sentBytes = sendStripedTransfer(
                    session = session,
                    progressId = progressId,
                    transferId = rawTransferId,
                    name = "随机数据 $displaySize",
                    totalBytes = sizeBytes,
                    channels = openChannels,
                    tuning = tuning,
                streamQueueCapacity = streamQueueCapacity,
                framePayloadCapacity = chunkSize,
                generation = generation,
                tracker = tracker
            ) { emit ->
                    var sent = 0L
                    while (sent < sizeBytes) {
                        val remaining = sizeBytes - sent
                        val chunkBytes = min(chunkSize.toLong(), remaining).toInt()
                        emit(OutgoingChunk.Random(offset = sent, payloadSize = chunkBytes))
                        sent += chunkBytes
                    }
                }
                if (sentBytes >= sizeBytes) {
                    awaitStreamChannelsDrainedOrThrow(
                        rawTransferId, openChannels, tuning,
                        averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec,
                        isRelay = session.isRelayConnection
                    )
                    markTransferCompleted(progressId, sentBytes)
                }
            } catch (error: Throwable) {
                if (_transfers.value[progressId]?.status != TransferStatus.Failed) {
                    markTransferFailed(progressId, error.message ?: "发送失败")
                }
            }
        } finally {
            withContext(NonCancellable) {
                endOutgoingTransfer(session)
            }
        }
    }

    internal suspend fun beginOutgoingTransfer(session: PeerSession): Int {
        return session.outgoingTransferMutex.withLock {
            session.activeOutgoingTransferCount += 1
            session.activeOutgoingTransferCount
        }
    }

    internal suspend fun endOutgoingTransfer(session: PeerSession) {
        session.outgoingTransferMutex.withLock {
            session.activeOutgoingTransferCount =
                (session.activeOutgoingTransferCount - 1).coerceAtLeast(0)
        }
    }

    private suspend fun sendStripedTransfer(
        session: PeerSession,
        progressId: String,
        transferId: String,
        name: String,
        totalBytes: Long,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        streamQueueCapacity: Int,
        framePayloadCapacity: Int,
        generation: Int,
        tracker: SpeedTracker,
        reportProgress: Boolean = true,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        controlState: FileStreamTransferControlState? = null,
        revalidateAuthorization: (suspend () -> Result<Unit>)? = null,
        chunkProducer: suspend (suspend (OutgoingChunk) -> Unit) -> Unit
    ): Long = coroutineScope {
        var sentBytes = 0L
        val sendWindow = WebRtcStripedSendWindow(
            channels = channels,
            tuning = tuning,
            nowMs = ::nowMs
        )
        val transferIdBytes = transferId.encodeToByteArray()
        val progressDeltas = Channel<Long>(Channel.UNLIMITED)
        val progressReporter = launch(Dispatchers.Default) {
            suspend fun flushProgress(delta: Long) {
                if (delta <= 0L) return
                sentBytes += delta
                if (!reportProgress) return
                val buffered = sendWindow.snapshotTotalBuffered()
                val deliveredBytes = (sentBytes - buffered).coerceAtLeast(0L)
                val snapshot = tracker.update(deliveredBytes)
                updateTransfer(
                    TransferProgress(
                        id = progressId,
                        name = name,
                        totalBytes = totalBytes,
                        transferredBytes = deliveredBytes,
                        speedBytesPerSec = snapshot.instantBytesPerSec,
                        direction = TransferDirection.Send,
                        status = TransferStatus.InProgress,
                        averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                        elapsedMs = snapshot.elapsedMs,
                        peerId = session.remoteId,
                        peerName = session.peer.name
                    )
                )
                onProgress?.invoke(deliveredBytes, totalBytes)
            }

            while (true) {
                val initialDelta = progressDeltas.receiveCatching().getOrNull() ?: break
                var batchedDelta = initialDelta
                val flushDeadline = nowMs() + transferProgressBatchIntervalMs
                while (true) {
                    val remainingMs = flushDeadline - nowMs()
                    if (remainingMs <= 0L) break
                    val next = withTimeoutOrNull(remainingMs.milliseconds) { progressDeltas.receiveCatching() } ?: break
                    if (next.isClosed) {
                        flushProgress(batchedDelta)
                        return@launch
                    }
                    batchedDelta += next.getOrThrow()
                }
                flushProgress(batchedDelta)
            }
        }
        val queues = channels.map { Channel<OutgoingChunk>(streamQueueCapacity) }
        val workers = channels.mapIndexed { index, channel ->
            launch(Dispatchers.Default) {
                val workerRandom = FastPseudoRandom(Random.nextLong())
                val reusableFrame = WebRtcChunkCodec.prepareReusableFramedBuffer(
                    frameType = frameChunk,
                    transferIdBytes = transferIdBytes,
                    streamIndex = index,
                    payloadCapacity = framePayloadCapacity
                )
                var reservedWindowBytes = 0L
                var pendingProgressBytes = 0L
                try {
                    for (chunk in queues[index]) {
                        awaitFileStreamTransferRunning(controlState)
                        val frame = buildStripedFrame(
                            chunk = chunk,
                            transferIdBytes = transferIdBytes,
                            streamIndex = index,
                            reusableFrame = reusableFrame,
                            workerRandom = workerRandom
                        )
                        val frameBytes = frame.size.toLong()
                        if (reservedWindowBytes < frameBytes) {
                            val leaseBytes = acquireStripedSendLease(
                                channel = channel,
                                streamIndex = index,
                                sendWindow = sendWindow,
                                tuning = tuning,
                                minimumBytes = frameBytes
                            )
                            if (leaseBytes == null) {
                                throw IllegalStateException("数据通道已关闭")
                            }
                            reservedWindowBytes += leaseBytes
                        }
                        val sendResult = withWebRtcStreamSendAuthorization(
                            expectedGeneration = generation,
                            currentGeneration = {
                                if (session.isConnectionGenerationActive(generation)) {
                                    generation
                                } else {
                                    -1
                                }
                            },
                            revalidateAuthorization = revalidateAuthorization,
                        ) {
                            trySendFrame(
                                session = session,
                                generation = generation,
                                channel = channel,
                                streamIndex = index,
                                sendWindow = sendWindow,
                                frameBytes = frameBytes,
                                frame = frame,
                                expectedFileStreamControl = controlState,
                            )
                        }
                        when (sendResult) {
                            FrameSendResult.Sent -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                if (reportProgress) {
                                    pendingProgressBytes += chunk.payloadSize.toLong()
                                    if (pendingProgressBytes >= transferProgressWorkerFlushBytes) {
                                        progressDeltas.trySend(pendingProgressBytes)
                                        pendingProgressBytes = 0L
                                    }
                                }
                            }
                            FrameSendResult.Closed -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                throw IllegalStateException("数据通道已关闭")
                            }
                            FrameSendResult.Failed -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                throw IllegalStateException("发送数据失败")
                            }
                        }
                    }
                } finally {
                    if (reservedWindowBytes > 0L) {
                        sendWindow.release(index, reservedWindowBytes)
                    }
                    if (reportProgress && pendingProgressBytes > 0L) {
                        progressDeltas.trySend(pendingProgressBytes)
                    }
                }
            }
        }
        var nextStream = 0
        try {
            chunkProducer { chunk ->
                awaitFileStreamTransferRunning(controlState)
                val index = enqueueOutgoingChunk(
                    queues = queues,
                    startIndex = nextStream,
                    chunk = chunk
                )
                nextStream = (index + 1) % queues.size
            }
            queues.forEach { it.close() }
            workers.joinAll()
        } finally {
            queues.forEach { it.close() }
            progressDeltas.close()
            progressReporter.join()
        }
        sentBytes
    }

    private suspend fun enqueueOutgoingChunk(
        queues: List<Channel<OutgoingChunk>>,
        startIndex: Int,
        chunk: OutgoingChunk
    ): Int {
        val initialIndex = startIndex.mod(queues.size)
        var index = initialIndex
        repeat(queues.size) {
            val result = queues[index].trySend(chunk)
            if (result.isSuccess) {
                return index
            }
            index = (index + 1) % queues.size
        }
        queues[initialIndex].send(chunk)
        return initialIndex
    }

    internal suspend fun sendFrameWithBackpressure(
        channel: WebRtcDataChannel,
        frame: ByteArray,
        isStillOwner: () -> Boolean = { true },
        ownerSession: PeerSession,
        ownerGeneration: Int,
        expectedPeerAccessTokenOwner: WebRtcPeerAccessTokenOwner? = null,
        expectedAuthToken: String? = null,
        expectedPeerIssuedAuthToken: String? = null,
        expectedFileStreamControl: FileStreamTransferControlState? = null,
        requireFileStreamControlChannel: Boolean = true,
    ): Boolean {
        while (
            channel.state == WebRtcDataChannelState.Open &&
            isStillOwner()
        ) {
            val buffered = channel.bufferedAmount
            if (buffered + frame.size < bufferedAmountLimitBytes) {
                if (!ownerSession.tryReserveDataPlaneSend(ownerGeneration)) {
                    return false
                }
                try {
                    if (
                        channel.state != WebRtcDataChannelState.Open ||
                        !isStillOwner()
                    ) {
                        return false
                    }
                    return ownerSession.sendDataPlaneFrameAtomically(
                        expectedGeneration = ownerGeneration,
                        channel = channel,
                        frame = frame,
                        requirePrimaryChannel = true,
                        expectedPeerAccessTokenOwner =
                            expectedPeerAccessTokenOwner,
                        expectedAuthToken = expectedAuthToken,
                        expectedPeerIssuedAuthToken =
                            expectedPeerIssuedAuthToken,
                        expectedFileStreamControl = expectedFileStreamControl,
                        requireFileStreamControlChannel =
                            requireFileStreamControlChannel,
                    )
                } finally {
                    if (ownerSession.releaseDataPlaneSendReservation()) {
                        completePendingConnectionCloseIfReady(ownerSession)
                    }
                }
            }
            delay(bufferedAmountDelayMs.milliseconds)
        }
        return false
    }

    override fun resolveControlChannelOptions(config: WebRtcConfig): ChannelOptions {
        return ChannelOptions(ordered = true, maxRetransmits = null)
    }

    override fun resolveStreamDeliveryMode(config: WebRtcConfig?): WebRtcStreamDeliveryMode {
        return if (config?.unreliableMode == true) {
            WebRtcStreamDeliveryMode(
                ordered = false,
                maxRetransmits = 0,
                label = "unreliable-unordered"
            )
        } else {
            WebRtcStreamDeliveryMode(
                ordered = true,
                maxRetransmits = null,
                label = "reliable-ordered"
            )
        }
    }

    override suspend fun awaitChannelOpen(
        channel: WebRtcDataChannel,
        timeoutMs: Long
    ): Boolean {
        if (channel.state == WebRtcDataChannelState.Open) return true
        if (channel.state == WebRtcDataChannelState.Closed) return false
        val deadline = nowMs() + timeoutMs
        while (nowMs() < deadline) {
            val remaining = deadline - nowMs()
            if (remaining <= 0L) break
            val received = withTimeoutOrNull(minOf(remaining, 100L).milliseconds) {
                channel.onOpen.first()
            }
            if (received != null || channel.state == WebRtcDataChannelState.Open) return true
            if (channel.state == WebRtcDataChannelState.Closed) return false
        }
        return channel.state == WebRtcDataChannelState.Open
    }

    private suspend fun awaitStreamChannelsDrained(
        transferId: String,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        timeoutMs: Long = 15_000L,
        averageSpeedBytesPerSec: Long = 0L,
        isRelay: Boolean = false,
        controlState: FileStreamTransferControlState? = null,
    ): Boolean {
        val pollDelayMs = tuning.bufferedAmountDelayMs.coerceAtLeast(5L)
        val totalBufferedInitial = sumWebRtcBufferedAmount(channels)
        val dynamicTimeoutMs = if (averageSpeedBytesPerSec > 0 && totalBufferedInitial > 0) {
            val estimatedDrainSec = totalBufferedInitial.toDouble() / averageSpeedBytesPerSec
            (estimatedDrainSec * 3.0 * 1000).toLong().coerceIn(15_000L, 120_000L)
        } else {
            timeoutMs
        }
        LogKit.i(
            "Drain wait: transferId=$transferId buffered=$totalBufferedInitial " +
                "speed=$averageSpeedBytesPerSec timeout=$dynamicTimeoutMs isRelay=$isRelay"
        )
        val deadline = nowMs() + dynamicTimeoutMs
        while (true) {
            throwIfFileStreamTransferCancelled(controlState)
            val totalBuffered = sumWebRtcBufferedAmount(channels)
            if (totalBuffered <= 0L) {
                LogKit.i("Stream channels drained: transferId=$transferId channels=${channels.size}")
                return true
            }
            if (nowMs() >= deadline) {
                val channelStates = channels.joinToString { channel ->
                    "${channel.label}:${channel.state}:${channel.bufferedAmount}"
                }
                LogKit.w(
                    "Stream channels drain timeout: transferId=$transferId buffered=$totalBuffered " +
                        "timeout=$dynamicTimeoutMs channels=$channelStates"
                )
                return false
            }
            delay(pollDelayMs.milliseconds)
        }
    }

    private suspend fun awaitStreamChannelsDrainedOrThrow(
        transferId: String,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        timeoutMs: Long = 15_000L,
        averageSpeedBytesPerSec: Long = 0L,
        isRelay: Boolean = false,
        controlState: FileStreamTransferControlState? = null,
    ) {
        if (
            !awaitStreamChannelsDrained(
                transferId = transferId,
                channels = channels,
                tuning = tuning,
                timeoutMs = timeoutMs,
                averageSpeedBytesPerSec = averageSpeedBytesPerSec,
                isRelay = isRelay,
                controlState = controlState,
            )
        ) {
            throw IllegalStateException("数据通道排空超时")
        }
    }

    private fun resolveLocalTransportCapabilities(
        isRelay: Boolean = false
    ): WebRtcTransportCapabilities {
        return resolveLocalWebRtcDataChannelProfile(PlatformType.name, isRelay = isRelay)
            .toTransportCapabilities(PlatformType.name)
    }

    private suspend fun awaitRemoteTransportCapabilities(
        session: PeerSession,
        timeoutMs: Long
    ): WebRtcTransportCapabilities? {
        session.remoteTransportCapabilities?.let { return it }
        val deadline = nowMs() + timeoutMs
        while (nowMs() < deadline) {
            session.remoteTransportCapabilities?.let { return it }
            delay(25.milliseconds)
        }
        return session.remoteTransportCapabilities
    }

    private suspend fun resolveNegotiatedTransferPlan(
        session: PeerSession,
        deliveryMode: WebRtcStreamDeliveryMode
    ): WebRtcNegotiatedTransferPlan {
        val localCapabilities = resolveLocalTransportCapabilities(isRelay = session.isRelayConnection)
        val remoteCapabilities = awaitRemoteTransportCapabilities(session, transportCapabilityWaitTimeoutMs)
        val plan = if (remoteCapabilities != null) {
            buildNegotiatedWebRtcTransferPlan(
                localCapabilities = localCapabilities,
                remoteCapabilities = remoteCapabilities,
                deliveryMode = deliveryMode,
                source = "capability"
            )
        } else {
            buildFallbackWebRtcTransferPlan(
                localType = PlatformType.name,
                remoteType = resolveRemoteType(session),
                deliveryMode = deliveryMode
            )
        }
        logNegotiatedTransferPlan(session, plan)
        return plan
    }

    private fun logNegotiatedTransferPlan(
        session: PeerSession,
        plan: WebRtcNegotiatedTransferPlan
    ) {
        val remoteLabel = plan.remoteCapabilities?.let {
            "${it.platformType}/${it.profileLabel}"
        } ?: (resolveRemoteType(session) ?: "unknown")
        LogKit.i(
            "Negotiated transfer plan: peer=${session.remoteId} source=${plan.source} " +
                "profile=${plan.profileLabel} delivery=${plan.deliveryMode.label} streams=${plan.streamCount} " +
                "chunk=${plan.tuning.chunkSize} queue=${plan.streamQueueCapacity} " +
                "buffered=${plan.tuning.bufferedAmountLimit}/${plan.tuning.totalBufferedAmountLimit} " +
                "delay=${plan.tuning.bufferedAmountDelayMs}ms frame=${plan.frameLimitBytes} " +
                "local=${plan.localCapabilities.platformType}/${plan.localCapabilities.profileLabel} " +
                "remote=$remoteLabel"
        )
    }

    override fun sendLocalTransportCapabilities(
        session: PeerSession,
        channel: WebRtcDataChannel,
        generation: Int
    ) {
        if (generation != session.generation) return
        if (channel.state != WebRtcDataChannelState.Open) return
        val capabilities = resolveLocalTransportCapabilities()
        val payload = json.encodeToString(WebRtcTransportCapabilities.serializer(), capabilities).encodeToByteArray()
        val frame = wrapFrame(frameTransport, payload)
        val sent = if (!session.tryReserveDataPlaneSend(generation)) {
            false
        } else {
            try {
                session.sendDataPlaneFrameAtomically(
                    expectedGeneration = generation,
                    channel = channel,
                    frame = frame,
                    requirePrimaryChannel = true,
                )
            } finally {
                if (session.releaseDataPlaneSendReservation()) {
                    completePendingConnectionCloseIfReady(session)
                }
            }
        }
        if (sent) {
            LogKit.i(
                "Transport capabilities send: peer=${session.remoteId} platform=${capabilities.platformType} " +
                    "profile=${capabilities.profileLabel} streams=${capabilities.maxStreams} " +
                    "chunk=${capabilities.maxChunkPayloadBytes} queue=${capabilities.maxStreamQueueCapacity} " +
                    "buffered=${capabilities.maxBufferedAmountLimit}/${capabilities.maxTotalBufferedAmountLimit} " +
                    "delay=${capabilities.bufferedAmountDelayMs}ms frame=${capabilities.maxFrameBytes}"
            )
        } else {
            LogKit.w(
                "Transport capabilities send failed: peer=${session.remoteId} " +
                    "state=${channel.state} buffered=${channel.bufferedAmount}"
            )
        }
    }

    private fun resolveRemoteType(session: PeerSession): String? {
        session.remoteTransportCapabilities?.platformType?.takeIf { it.isNotBlank() }?.let { return it }
        return _availablePeers.value.firstOrNull { it.id == session.remoteId }?.type ?: session.peer.type
    }

    private fun buildStripedFrame(
        chunk: OutgoingChunk,
        transferIdBytes: ByteArray,
        streamIndex: Int,
        reusableFrame: WebRtcChunkCodec.ReusablePreparedFrame,
        workerRandom: FastPseudoRandom
    ): ByteArray {
        val payloadSize = chunk.payloadSize
        if (payloadSize > reusableFrame.payloadCapacity) {
            val payload = ByteArray(payloadSize)
            when (chunk) {
                is OutgoingChunk.Payload -> chunk.data.copyInto(payload)
                is OutgoingChunk.Random -> fillRandomBytes(workerRandom, payload)
            }
            return WebRtcChunkCodec.encodeFramed(
                frameType = frameChunk,
                transferIdBytes = transferIdBytes,
                streamIndex = streamIndex,
                offset = chunk.offset,
                payload = payload
            )
        }

        WebRtcChunkCodec.updateReusableFrameOffset(reusableFrame, chunk.offset)
        val payloadOffset = reusableFrame.payloadOffset
        val payloadEndExclusive = payloadOffset + payloadSize
        when (chunk) {
            is OutgoingChunk.Payload -> {
                chunk.data.copyInto(
                    reusableFrame.buffer,
                    destinationOffset = payloadOffset,
                    endIndex = payloadSize
                )
            }
            is OutgoingChunk.Random -> {
                fillRandomBytes(workerRandom, reusableFrame.buffer, payloadOffset, payloadEndExclusive)
            }
        }
        return WebRtcChunkCodec.materializeReusableFrame(reusableFrame, payloadSize)
    }

    private suspend fun acquireStripedSendLease(
        channel: WebRtcDataChannel,
        streamIndex: Int,
        sendWindow: WebRtcStripedSendWindow,
        tuning: WebRtcTransferChannelTuning,
        minimumBytes: Long
    ): Long? {
        if (minimumBytes <= 0L) return 0L
        var requestedLeaseBytes = computeStripedSendLeaseBytes(minimumBytes, tuning)
        var triedMinimumLease = requestedLeaseBytes <= minimumBytes
        var spinCount = 0
        while (true) {
            when (sendWindow.tryAcquire(streamIndex, requestedLeaseBytes)) {
                WebRtcSendWindowAcquireResult.Acquired -> return requestedLeaseBytes
                WebRtcSendWindowAcquireResult.Closed -> return null
                WebRtcSendWindowAcquireResult.Wait -> {
                    if (!triedMinimumLease && requestedLeaseBytes > minimumBytes) {
                        requestedLeaseBytes = minimumBytes
                        triedMinimumLease = true
                        continue
                    }
                    if (channel.state != WebRtcDataChannelState.Open) {
                        return null
                    }
                    spinCount = waitForBufferedAmountWindow(spinCount, tuning)
                    requestedLeaseBytes = computeStripedSendLeaseBytes(minimumBytes, tuning)
                    triedMinimumLease = requestedLeaseBytes <= minimumBytes
                }
            }
        }
    }

    private fun computeStripedSendLeaseBytes(
        frameBytes: Long,
        tuning: WebRtcTransferChannelTuning
    ): Long {
        if (frameBytes <= 0L) return 0L
        val desiredLeaseBytes = if (frameBytes >= Long.MAX_VALUE / stripedWindowLeaseFrames) {
            Long.MAX_VALUE
        } else {
            frameBytes * stripedWindowLeaseFrames
        }
        val maxLeaseBytes = maxOf(frameBytes, tuning.bufferedAmountLimit / 2L)
        return desiredLeaseBytes.coerceAtLeast(frameBytes).coerceAtMost(maxLeaseBytes)
    }

    private suspend fun trySendFrame(
        session: PeerSession,
        generation: Int,
        channel: WebRtcDataChannel,
        streamIndex: Int,
        sendWindow: WebRtcStripedSendWindow,
        frameBytes: Long,
        frame: ByteArray,
        expectedFileStreamControl: FileStreamTransferControlState?,
    ): FrameSendResult {
        if (
            channel.state != WebRtcDataChannelState.Open ||
            !session.tryReserveDataPlaneSend(generation)
        ) {
            sendWindow.release(streamIndex, frameBytes)
            return FrameSendResult.Closed
        }
        try {
            val sent = session.sendDataPlaneFrameAtomically(
                expectedGeneration = generation,
                channel = channel,
                frame = frame,
                requirePrimaryChannel = false,
                expectedFileStreamControl = expectedFileStreamControl,
                requireFileStreamControlChannel = false,
            )
            return if (sent) {
                FrameSendResult.Sent
            } else {
                sendWindow.release(streamIndex, frameBytes)
                if (channel.state == WebRtcDataChannelState.Closed) {
                    FrameSendResult.Closed
                } else {
                    FrameSendResult.Failed
                }
            }
        } finally {
            if (session.releaseDataPlaneSendReservation()) {
                completePendingConnectionCloseIfReady(session)
            }
        }
    }

    private suspend fun waitForBufferedAmountWindow(
        spinCount: Int,
        tuning: WebRtcTransferChannelTuning
    ): Int {
        return if (spinCount < 8) {
            yield()
            spinCount + 1
        } else {
            delay(tuning.bufferedAmountDelayMs.milliseconds)
            0
        }
    }

    private fun fillRandomBytes(
        random: FastPseudoRandom,
        buffer: ByteArray,
        startIndex: Int = 0,
        endIndexExclusive: Int = buffer.size
    ) {
        random.fillBytes(buffer, startIndex, endIndexExclusive)
    }

    private class FastPseudoRandom(seed: Long) {
        private var state: Long = seed.takeUnless { it == 0L } ?: 0x9E3779B97F4A7C15uL.toLong()

        fun fillBytes(
            buffer: ByteArray,
            startIndex: Int = 0,
            endIndexExclusive: Int = buffer.size
        ) {
            require(startIndex in 0..endIndexExclusive) { "startIndex out of range" }
            require(endIndexExclusive <= buffer.size) { "endIndexExclusive out of range" }
            var index = startIndex
            while (index + 8 <= endIndexExclusive) {
                val bits = nextLong()
                buffer[index++] = bits.toByte()
                buffer[index++] = (bits ushr 8).toByte()
                buffer[index++] = (bits ushr 16).toByte()
                buffer[index++] = (bits ushr 24).toByte()
                buffer[index++] = (bits ushr 32).toByte()
                buffer[index++] = (bits ushr 40).toByte()
                buffer[index++] = (bits ushr 48).toByte()
                buffer[index++] = (bits ushr 56).toByte()
            }
            if (index < endIndexExclusive) {
                var bits = nextLong()
                while (index < endIndexExclusive) {
                    buffer[index++] = bits.toByte()
                    bits = bits ushr 8
                }
            }
        }

        private fun nextLong(): Long {
            var x = state
            x = x xor (x ushr 12)
            x = x xor (x shl 25)
            x = x xor (x ushr 27)
            state = x
            return x * 2685821657736338717L
        }
    }

    internal override suspend fun sendSignaling(
        message: SignalingMessage,
        expectedSignalingContext: WebRtcSignalingContextSnapshot?,
    ) {
        runCatching {
            val signalingContext = expectedSignalingContext
                ?: captureSignalingContext()
                ?: error("WebRTC信令未连接")
            if (!isSignalingContextCurrent(signalingContext)) {
                error("WebRTC信令上下文已替换")
            }
            val client = signalingContext.client ?: error("WebRTC信令未连接")
            if (
                message.type != "join" &&
                signalingContext.localSignalingSessionId.isBlank()
            ) {
                error("WebRTC信令服务器尚未确认会话身份")
            }
            client.send(message.copy(senderSessionId = null))
        }.onFailure { error ->
            LogKit.w("发送信令失败: type=${message.type} to=${message.to?.id} ${error.message}")
            if (
                currentConfig?.roomId == message.roomId &&
                (
                    expectedSignalingContext == null ||
                        isSignalingContextCurrent(expectedSignalingContext)
                    )
            ) {
                handleUnexpectedRoomDisconnect("Send ${message.type} failed")
            }
        }
    }

    internal suspend fun awaitPeerAccessToken(
        remoteId: String,
    ): Result<WebRtcPeerAccessTokenLease> {
        val session = currentPeerSession(remoteId)
            ?.takeIf { it.isConnected() && isPeerSessionAuthorized(it) }
            ?: return Result.failure(IllegalStateException("目标设备未连接或授权已失效"))
        val owner = session.peerAccessTokenOwner()
        var cachedLease: WebRtcPeerAccessTokenLease? = null
        val waiterAndCreated = pendingPeerAccessTokenRequestMutex.withLock {
            if (!isCurrentPeerAccessTokenOwner(session, owner)) {
                return@withLock null
            }
            peerDeviceAuthTokens[owner]
                ?.takeIf { it.isNotBlank() }
                ?.let { token ->
                    cachedLease = WebRtcPeerAccessTokenLease(owner = owner, token = token)
                    return@withLock null
                }
            pendingPeerAccessTokenRequests[owner]?.let { existing ->
                existing to false
            } ?: run {
                val deferred = CompletableDeferred<Result<WebRtcPeerAccessTokenLease>>()
                pendingPeerAccessTokenRequests[owner] = deferred
                deferred to true
            }
        }
        cachedLease?.let { lease ->
            return Result.success(lease)
        }
        val (waiter, created) = waiterAndCreated
            ?: return Result.failure(IllegalStateException("目标设备会话已替换"))
        if (created) {
            val requestedResult = requestPeerAccessTokenOverDataChannel(session)
            val completionResult = pendingPeerAccessTokenRequestMutex.withLock {
                val validatedResult = requestedResult.fold(
                    onSuccess = { token ->
                        if (!isCurrentPeerAccessTokenOwner(session, owner)) {
                            Result.failure(IllegalStateException("目标设备会话或授权已替换"))
                        } else {
                            WebRtcPeerAccessTokenLease(
                                owner = owner,
                                token = token,
                            ).let { lease ->
                                mutatePeerDeviceAuthTokens {
                                    this[owner] = token
                                }
                                Result.success(lease)
                            }
                        }
                    },
                    onFailure = { error ->
                        Result.failure(error)
                    },
                )
                if (pendingPeerAccessTokenRequests[owner] === waiter) {
                    waiter.complete(validatedResult)
                }
                validatedResult
            }
            if (!waiter.isCompleted) {
                waiter.complete(completionResult)
            }
        }
        return try {
            withTimeout(accessTokenRequestTimeoutMs.milliseconds) {
                waiter.await()
            }
        } catch (_: TimeoutCancellationException) {
            Result.failure(IllegalStateException("等待远端访问授权超时"))
        } finally {
            if (created) {
                pendingPeerAccessTokenRequestMutex.withLock {
                    if (pendingPeerAccessTokenRequests[owner] === waiter) {
                        pendingPeerAccessTokenRequests.remove(owner)
                    }
                }
            }
        }
    }

    internal open suspend fun requestPeerAccessTokenOverDataChannel(
        session: PeerSession,
    ): Result<String> {
        val owner = session.peerAccessTokenOwner()
        val generation = owner.generation
        val channel = session.primaryChannel()
            ?: return Result.failure(IllegalStateException("目标设备数据通道未打开"))
        val requestId = "access-token:${12.randomString(includeSpecial = false)}"
        val pending = registerPendingDeviceRpcRequest(
            requestId = requestId,
            remoteId = session.remoteId,
            generation = generation,
            sessionInstanceId = session.sessionInstanceId,
            method = WebRtcDeviceRpcMethod.AccessToken,
        )
        if (!isCurrentPeerAccessTokenOwner(session, owner)) {
            unregisterPendingDeviceRpcRequest(pending)
            return Result.failure(IllegalStateException("目标设备会话已替换"))
        }

        return try {
            val frame = buildDeviceRpcFrame(
                WebRtcDeviceRpcEnvelope(
                    requestId = requestId,
                    method = WebRtcDeviceRpcMethod.AccessToken,
                    isResponse = false,
                ),
            ).getOrElse { error ->
                return Result.failure(error)
            }
            val isStillOwner = {
                isCurrentPeerAccessTokenOwner(session, owner) &&
                    session.primaryChannel() === channel
            }
            if (
                !sendFrameWithBackpressure(
                    channel = channel,
                    frame = frame,
                    isStillOwner = isStillOwner,
                    ownerSession = session,
                    ownerGeneration = generation,
                    expectedPeerAccessTokenOwner = owner,
                )
            ) {
                return Result.failure(IllegalStateException("数据通道已关闭"))
            }
            val response = withTimeout(deviceRpcTimeoutMs.milliseconds) {
                pending.deferred.await()
            }
            if (response.method != WebRtcDeviceRpcMethod.AccessToken) {
                return Result.failure(IllegalStateException("远端返回了不匹配的访问令牌响应"))
            }
            if (response.errorMessage.isNotBlank()) {
                return Result.failure(IllegalStateException(response.errorMessage))
            }
            if (
                response.payload.isEmpty() ||
                response.payload.size > WEB_RTC_MAX_PEER_ACCESS_TOKEN_BYTES
            ) {
                return Result.failure(IllegalStateException("远端返回了无效的访问令牌"))
            }
            val token = response.payload.decodeToString()
            if (token.isBlank()) {
                Result.failure(IllegalStateException("远端返回了空访问令牌"))
            } else {
                Result.success(token)
            }
        } catch (error: Throwable) {
            Result.failure(error)
        } finally {
            unregisterPendingDeviceRpcRequest(pending)
        }
    }

    internal suspend fun peerAccessTokenForOwner(
        owner: WebRtcPeerAccessTokenOwner,
    ): String? {
        return pendingPeerAccessTokenRequestMutex.withLock {
            val session = currentPeerSession(owner.remoteId) ?: return@withLock null
            if (!isCurrentPeerAccessTokenOwner(session, owner)) {
                return@withLock null
            }
            peerDeviceAuthTokens[owner]?.takeIf { it.isNotBlank() }
        }
    }

    internal suspend fun cachePeerAccessTokenForOwner(
        owner: WebRtcPeerAccessTokenOwner,
        token: String,
    ): Boolean {
        if (token.isBlank()) return false
        return pendingPeerAccessTokenRequestMutex.withLock {
            val session = currentPeerSession(owner.remoteId) ?: return@withLock false
            if (!isCurrentPeerAccessTokenOwner(session, owner)) {
                return@withLock false
            }
            mutatePeerDeviceAuthTokens {
                this[owner] = token
            }
            true
        }
    }

    internal override suspend fun failPendingPeerAccessTokenRequests(
        reason: String,
        owner: WebRtcPeerAccessTokenOwner?,
        contextEpoch: Long?,
    ) {
        require(owner == null || contextEpoch == null) {
            "访问令牌清理不能同时指定 owner 与上下文代次"
        }
        val waiters = pendingPeerAccessTokenRequestMutex.withLock {
            when {
                owner != null -> {
                    mutatePeerDeviceAuthTokens {
                        remove(owner)
                    }
                    listOfNotNull(pendingPeerAccessTokenRequests.remove(owner))
                }
                contextEpoch != null -> {
                    mutatePeerDeviceAuthTokens {
                        keys.removeAll { key ->
                            key.contextEpoch == contextEpoch
                        }
                    }
                    pendingPeerAccessTokenRequests.keys
                        .filter { key -> key.contextEpoch == contextEpoch }
                        .mapNotNull { key -> pendingPeerAccessTokenRequests.remove(key) }
                }
                else -> {
                    mutatePeerDeviceAuthTokens {
                        clear()
                    }
                    pendingPeerAccessTokenRequests.values.toList().also {
                        pendingPeerAccessTokenRequests.clear()
                    }
                }
            }
        }
        waiters.forEach { waiter ->
            waiter.complete(Result.failure(IllegalStateException(reason)))
        }
    }

    protected suspend fun requestBooleanDeviceRpc(
        remoteId: String,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray,
    ): Result<Boolean> {
        return requestDeviceRpc(remoteId, method, requestPayload) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                ProtoBuf.decodeFromByteArray<SerializableResult>(envelope.payload).toResult()
            }
        }
    }

    internal suspend fun requestBooleanDeviceRpcForOwner(
        session: PeerSession,
        accessToken: WebRtcPeerAccessTokenLease,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray,
        copyProgressRequestId: String? = null,
    ): Result<Boolean> {
        return requestDeviceRpcForOwner(
            session = session,
            accessToken = accessToken,
            method = method,
            requestPayload = requestPayload,
            copyProgressRequestId = copyProgressRequestId,
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                ProtoBuf.decodeFromByteArray<SerializableResult>(envelope.payload).toResult()
            }
        }
    }

    protected suspend fun requestBatchBooleanDeviceRpc(
        remoteId: String,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray,
    ): Result<List<Result<Boolean>>> {
        return requestDeviceRpc(remoteId, method, requestPayload) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<List<SerializableResult>>(envelope.payload)
                        .map { item -> item.toResult() }
                )
            }
        }
    }

    protected suspend fun <T> requestDeviceRpc(
        remoteId: String,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray?,
        decoder: (WebRtcDeviceRpcEnvelope) -> Result<T>,
    ): Result<T> {
        val accessToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = currentPeerSession(remoteId)
            ?.takeIf { candidate ->
                isCurrentPeerAccessTokenOwner(candidate, accessToken.owner)
            }
            ?: return Result.failure(IllegalStateException("目标设备会话或授权已替换"))
        return requestDeviceRpcForOwner(
            session = session,
            accessToken = accessToken,
            method = method,
            requestPayload = requestPayload,
            decoder = decoder,
        )
    }

    private suspend fun <T> requestDeviceRpcForOwner(
        session: PeerSession,
        accessToken: WebRtcPeerAccessTokenLease,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray?,
        copyProgressRequestId: String? = null,
        decoder: (WebRtcDeviceRpcEnvelope) -> Result<T>,
    ): Result<T> {
        if (!isCurrentPeerAccessTokenOwner(session, accessToken.owner)) {
            return Result.failure(IllegalStateException("目标设备会话或授权已替换"))
        }
        val remoteId = accessToken.owner.remoteId
        val generation = accessToken.owner.generation
        val channel = session.primaryChannel()
            ?: return Result.failure(IllegalStateException("目标设备数据通道未打开"))
        val requestId = "device:${method.name}:${12.randomString(includeSpecial = false)}"
        val pending = registerPendingDeviceRpcRequest(
            requestId = requestId,
            remoteId = remoteId,
            generation = generation,
            sessionInstanceId = session.sessionInstanceId,
            method = method,
        )
        if (!isCurrentPeerAccessTokenOwner(session, accessToken.owner)) {
            unregisterPendingDeviceRpcRequest(pending)
            return Result.failure(IllegalStateException("目标设备会话已替换"))
        }

        return try {
            val envelope = WebRtcDeviceRpcEnvelope(
                requestId = requestId,
                method = method,
                isResponse = false,
                authToken = accessToken.token,
                payload = requestPayload ?: byteArrayOf(),
                copyProgressOwner = if (method == WebRtcDeviceRpcMethod.CopyPath) {
                    WebRtcCopyProgressOwner(
                        sessionInstanceId = accessToken.owner.sessionInstanceId,
                        generation = accessToken.owner.generation,
                        authorizationEpoch = accessToken.owner.authorizationEpoch,
                        contextEpoch = accessToken.owner.contextEpoch,
                    )
                } else {
                    null
                },
                copyProgressRequestId = if (method == WebRtcDeviceRpcMethod.CopyPath) {
                    copyProgressRequestId.orEmpty()
                } else {
                    ""
                },
            )
            val frame = buildDeviceRpcFrame(envelope).getOrElse { error ->
                return Result.failure(error)
            }
            val isStillOwner = {
                isCurrentPeerAccessTokenOwner(session, accessToken.owner) &&
                    isPeerDeviceAccessTokenValid(
                        session = session,
                        owner = accessToken.owner,
                        token = accessToken.token,
                    ) &&
                    session.primaryChannel() === channel
            }
            val sent = sendFrameWithBackpressure(
                channel = channel,
                frame = frame,
                isStillOwner = isStillOwner,
                ownerSession = session,
                ownerGeneration = generation,
                expectedPeerAccessTokenOwner = accessToken.owner,
                expectedPeerIssuedAuthToken = accessToken.token,
            )
            if (!sent) {
                return Result.failure(IllegalStateException("数据通道已关闭"))
            }
            val response = withTimeout(deviceRpcTimeoutMs.milliseconds) {
                pending.deferred.await()
            }
            if (!isCurrentPeerAccessTokenOwner(session, accessToken.owner)) {
                return Result.failure(IllegalStateException("目标设备会话或授权已替换"))
            }
            decoder(response)
        } catch (error: Throwable) {
            Result.failure(error)
        } finally {
            unregisterPendingDeviceRpcRequest(pending)
        }
    }

    internal suspend fun registerPendingDeviceRpcRequest(
        requestId: String,
        remoteId: String,
        generation: Int,
        sessionInstanceId: String,
        method: WebRtcDeviceRpcMethod,
    ): PendingWebRtcDeviceRpcRequest {
        val key = WebRtcDeviceRpcRequestKey(
            requestId = requestId,
            remoteId = remoteId,
            generation = generation,
            sessionInstanceId = sessionInstanceId,
            method = method,
        )
        val pending = PendingWebRtcDeviceRpcRequest(key)
        pendingDeviceRpcMutex.withLock {
            check(key !in pendingDeviceRpcRequests) {
                "该对端会话已有相同的设备 RPC 请求"
            }
            pendingDeviceRpcRequests[key] = pending
        }
        return pending
    }

    internal suspend fun consumePendingDeviceRpcResponse(
        remoteId: String,
        generation: Int,
        sessionInstanceId: String,
        envelope: WebRtcDeviceRpcEnvelope,
    ): Boolean {
        if (!envelope.isResponse) return false
        val key = WebRtcDeviceRpcRequestKey(
            requestId = envelope.requestId,
            remoteId = remoteId,
            generation = generation,
            sessionInstanceId = sessionInstanceId,
            method = envelope.method,
        )
        val pending = pendingDeviceRpcMutex.withLock {
            pendingDeviceRpcRequests.remove(key)
        } ?: return false
        return pending.deferred.complete(envelope)
    }

    internal suspend fun unregisterPendingDeviceRpcRequest(
        pending: PendingWebRtcDeviceRpcRequest,
    ) {
        pendingDeviceRpcMutex.withLock {
            if (pendingDeviceRpcRequests[pending.key] === pending) {
                pendingDeviceRpcRequests.remove(pending.key)
            }
        }
    }

    internal suspend fun registerPendingFileStreamReady(
        controlState: FileStreamTransferControlState,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamReadyMutex.withLock {
            check(controlState.ownerKey !in pendingFileStreamReady) {
                "该对端会话的传输 ID 已有等待中的准备结果"
            }
            pendingFileStreamReady[controlState.ownerKey] = deferred
        }
        return deferred
    }

    internal suspend fun registerPendingFileStreamPayloadReady(
        controlState: FileStreamTransferControlState,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamPayloadReadyMutex.withLock {
            check(controlState.ownerKey !in pendingFileStreamPayloadReady) {
                "该对端会话的传输 ID 已有等待中的载荷准备结果"
            }
            pendingFileStreamPayloadReady[controlState.ownerKey] = deferred
        }
        return deferred
    }

    internal suspend fun registerPendingFileStreamResult(
        controlState: FileStreamTransferControlState,
    ): Channel<WebRtcFileStreamControlEnvelope> {
        val channel = createPendingFileStreamResultChannel()
        pendingFileStreamResultMutex.withLock {
            check(controlState.ownerKey !in pendingFileStreamResults) {
                "该对端会话的传输 ID 已有等待中的传输结果"
            }
            pendingFileStreamResults[controlState.ownerKey] = channel
        }
        return channel
    }

    internal suspend fun registerPendingFileStreamControlResult(
        controlState: FileStreamTransferControlState,
        resultType: WebRtcFileStreamControlType,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamControlResultMutex.withLock {
            val key = WebRtcFileStreamControlResultWaiterKey(
                transfer = controlState.ownerKey,
                resultType = resultType,
            )
            check(key !in pendingFileStreamControlResults) {
                "该对端会话的传输 ID 已有等待中的控制结果"
            }
            pendingFileStreamControlResults[key] = deferred
        }
        return deferred
    }

    internal suspend fun unregisterPendingFileStreamReady(
        controlState: FileStreamTransferControlState,
        deferred: CompletableDeferred<WebRtcFileStreamControlEnvelope>,
    ): Boolean {
        return pendingFileStreamReadyMutex.withLock {
            if (pendingFileStreamReady[controlState.ownerKey] === deferred) {
                pendingFileStreamReady.remove(controlState.ownerKey)
                true
            } else {
                false
            }
        }
    }

    internal suspend fun unregisterPendingFileStreamPayloadReady(
        controlState: FileStreamTransferControlState,
        deferred: CompletableDeferred<WebRtcFileStreamControlEnvelope>,
    ): Boolean {
        return pendingFileStreamPayloadReadyMutex.withLock {
            if (pendingFileStreamPayloadReady[controlState.ownerKey] === deferred) {
                pendingFileStreamPayloadReady.remove(controlState.ownerKey)
                true
            } else {
                false
            }
        }
    }

    internal suspend fun unregisterPendingFileStreamResult(
        controlState: FileStreamTransferControlState,
        channel: Channel<WebRtcFileStreamControlEnvelope>,
    ): Boolean {
        return pendingFileStreamResultMutex.withLock {
            if (pendingFileStreamResults[controlState.ownerKey] === channel) {
                pendingFileStreamResults.remove(controlState.ownerKey)
                true
            } else {
                false
            }
        }
    }

    internal suspend fun unregisterPendingFileStreamControlResult(
        controlState: FileStreamTransferControlState,
        resultType: WebRtcFileStreamControlType,
        deferred: CompletableDeferred<WebRtcFileStreamControlEnvelope>,
    ): Boolean {
        val key = WebRtcFileStreamControlResultWaiterKey(
            transfer = controlState.ownerKey,
            resultType = resultType,
        )
        return pendingFileStreamControlResultMutex.withLock {
            if (pendingFileStreamControlResults[key] === deferred) {
                pendingFileStreamControlResults.remove(key)
                true
            } else {
                false
            }
        }
    }

    internal fun buildDeviceRpcFrame(envelope: WebRtcDeviceRpcEnvelope): Result<ByteArray> {
        val frame = wrapFrame(frameDeviceRpc, encodeWebRtcDeviceRpcEnvelope(envelope))
        return if (frame.size > WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES) {
            Result.failure(
                IllegalArgumentException(
                    "设备 RPC 帧过大: ${frame.size}B，超过控制通道上限 ${WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES}B"
                )
            )
        } else {
            Result.success(frame)
        }
    }

    override suspend fun failPendingDeviceRpcRequests(
        reason: String,
        remoteId: String?,
        generation: Int?,
        sessionInstanceId: String?,
    ) {
        val clearAll = remoteId == null && generation == null && sessionInstanceId == null
        require(
            clearAll ||
                (
                    remoteId != null &&
                        generation != null &&
                        !sessionInstanceId.isNullOrBlank()
                    )
        ) {
            "设备 RPC 清理必须提供完整的对端会话 owner"
        }
        val pending = pendingDeviceRpcMutex.withLock {
            pendingDeviceRpcRequests.values
                .filter { request ->
                    clearAll ||
                        (
                            request.key.remoteId == remoteId &&
                                request.key.generation == generation &&
                                request.key.sessionInstanceId == sessionInstanceId
                            )
                }
                .also { matching ->
                    matching.forEach { request ->
                        if (pendingDeviceRpcRequests[request.key] === request) {
                            pendingDeviceRpcRequests.remove(request.key)
                        }
                    }
                }
        }
        pending.forEach { request ->
            request.deferred.completeExceptionally(IllegalStateException(reason))
        }
    }

    override suspend fun failPendingFileStreamWaiters(reason: String) {
        val ready = pendingFileStreamReadyMutex.withLock {
            pendingFileStreamReady.values.toList().also { pendingFileStreamReady.clear() }
        }
        ready.forEach { deferred ->
            deferred.completeExceptionally(IllegalStateException(reason))
        }
        val payloadReady = pendingFileStreamPayloadReadyMutex.withLock {
            pendingFileStreamPayloadReady.values.toList().also { pendingFileStreamPayloadReady.clear() }
        }
        payloadReady.forEach { deferred ->
            deferred.completeExceptionally(IllegalStateException(reason))
        }
        val results = pendingFileStreamResultMutex.withLock {
            pendingFileStreamResults.values.toList().also { pendingFileStreamResults.clear() }
        }
        results.forEach { channel ->
            channel.close(IllegalStateException(reason))
        }
        val controlResults = pendingFileStreamControlResultMutex.withLock {
            pendingFileStreamControlResults.values.toList().also { pendingFileStreamControlResults.clear() }
        }
        controlResults.forEach { deferred ->
            deferred.completeExceptionally(IllegalStateException(reason))
        }
    }

    private suspend fun awaitReceiverTransferResult(
        session: PeerSession,
        transferId: String,
        fileSize: Long,
        tracker: SpeedTracker,
        awaitReceiverResult: Channel<WebRtcFileStreamControlEnvelope>,
        controlState: FileStreamTransferControlState?,
    ): Result<WebRtcFileStreamControlEnvelope> {
        val resultSnapshot = tracker.snapshot()
        val dynamicResultTimeoutMs = if (session.isRelayConnection && resultSnapshot.averageBytesPerSec > 0) {
            val estimatedRemainingSec = fileSize.toDouble() / resultSnapshot.averageBytesPerSec
            (estimatedRemainingSec * 2.0 * 1000).toLong().coerceIn(fileStreamResultTimeoutMs, 300_000L)
        } else {
            fileStreamResultTimeoutMs
        }
        LogKit.i(
            "Awaiting receiver result: transferId=$transferId timeout=$dynamicResultTimeoutMs " +
                "isRelay=${session.isRelayConnection} avgSpeed=${resultSnapshot.averageBytesPerSec}"
        )
        val receiverResult = try {
            awaitFileStreamChannel(
                channel = awaitReceiverResult,
                timeoutMs = dynamicResultTimeoutMs,
                controlState = controlState,
            )
        } catch (error: Throwable) {
            LogKit.w(
                "Receiver result wait failed: transferId=$transferId timeout=$dynamicResultTimeoutMs " +
                    "control=${session.controlChannel?.state}:${session.controlChannel?.bufferedAmount ?: 0L} " +
                    "legacy=${session.legacyChannel?.state}:${session.legacyChannel?.bufferedAmount ?: 0L} " +
                    "payload=${session.payloadChannel?.state}:${session.payloadChannel?.bufferedAmount ?: 0L} " +
                    "msg=${error.message}"
            )
            return Result.failure(error)
        }
        return Result.success(receiverResult)
    }

    internal suspend fun awaitFileStreamDeferred(
        deferred: CompletableDeferred<WebRtcFileStreamControlEnvelope>,
        timeoutMs: Long,
        controlState: FileStreamTransferControlState?,
        suspendTimeoutWhilePaused: Boolean = false,
    ): WebRtcFileStreamControlEnvelope {
        var remainingMs = timeoutMs.coerceAtLeast(1L)
        var totalRemainingMs = NetworkSecurityDefaults.networkWork.maxDurationMs
        while (remainingMs > 0L && totalRemainingMs > 0L) {
            throwIfFileStreamTransferCancelled(controlState)
            val paused = suspendTimeoutWhilePaused && isFileStreamTransferPaused(controlState)
            val sliceMs = minOf(250L, remainingMs, totalRemainingMs)
            val result = withTimeoutOrNull(sliceMs.milliseconds) { deferred.await() }
            if (result != null) {
                return result
            }
            if (!paused) {
                remainingMs -= sliceMs
            }
            totalRemainingMs -= sliceMs
        }
        throw IllegalStateException("等待文件流控制超时")
    }

    internal suspend fun awaitFileStreamDeferredResult(
        deferred: CompletableDeferred<WebRtcFileStreamControlEnvelope>,
        timeoutMs: Long,
        controlState: FileStreamTransferControlState?,
        suspendTimeoutWhilePaused: Boolean = false,
    ): Result<WebRtcFileStreamControlEnvelope> {
        return try {
            Result.success(
                awaitFileStreamDeferred(
                    deferred = deferred,
                    timeoutMs = timeoutMs,
                    controlState = controlState,
                    suspendTimeoutWhilePaused = suspendTimeoutWhilePaused,
                )
            )
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    internal suspend fun cancelFileStreamTransferQuietly(
        session: PeerSession?,
        transferId: String,
        reason: String,
        expectedControlState: FileStreamTransferControlState?,
    ) {
        if (expectedControlState != null) {
            cancelFileStreamTransferControl(expectedControlState, reason)
        } else {
            cancelFileStreamTransferControl(transferId, reason)
        }
        val activeSession = session?.takeIf { candidate ->
            candidate.isConnected() &&
                expectedControlState != null &&
                expectedControlState.remoteId == candidate.remoteId &&
                expectedControlState.sessionInstanceId == candidate.sessionInstanceId &&
                expectedControlState.generation == candidate.generation &&
                expectedControlState.authorizationEpoch == candidate.fileStreamAuthorizationEpoch
        } ?: return
        runCatching {
            sendFileStreamControlEnvelope(
                activeSession,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.CancelTransfer,
                    transferId = transferId,
                    errorMessage = reason,
                ),
                expectedControlState = expectedControlState,
            )
        }
    }

    internal suspend fun awaitFileStreamChannel(
        channel: Channel<WebRtcFileStreamControlEnvelope>,
        timeoutMs: Long,
        controlState: FileStreamTransferControlState?,
        suspendTimeoutWhilePaused: Boolean = false,
    ): WebRtcFileStreamControlEnvelope {
        var remainingMs = timeoutMs.coerceAtLeast(1L)
        var totalRemainingMs = NetworkSecurityDefaults.networkWork.maxDurationMs
        while (remainingMs > 0L && totalRemainingMs > 0L) {
            throwIfFileStreamTransferCancelled(controlState)
            val paused = suspendTimeoutWhilePaused && isFileStreamTransferPaused(controlState)
            val sliceMs = minOf(250L, remainingMs, totalRemainingMs)
            val result = withTimeoutOrNull(sliceMs.milliseconds) { channel.receiveCatching() }
            if (result != null) {
                if (result.isClosed) {
                    throw result.exceptionOrNull() ?: IllegalStateException("文件流结果通道已关闭")
                }
                return result.getOrThrow()
            }
            if (!paused) {
                remainingMs -= sliceMs
            }
            totalRemainingMs -= sliceMs
        }
        throw IllegalStateException("等待文件流结果超时")
    }

}
