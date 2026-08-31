package com.folderspan.service.webrtc.controller.core

import com.folderspan.utils.FileAccessPermission
import com.folderspan.PlatformType
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.randomString
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.toResult
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.message.DeviceMessageBeginResult
import com.folderspan.service.message.DeviceMessageClient
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageMetadata
import com.folderspan.service.message.DeviceMessageReceipt
import com.folderspan.service.message.DeviceMessageTransferError
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.WebRtcDeviceMessageBeginResponse
import com.folderspan.service.webrtc.WebRtcDeviceMessageBodyFrame
import com.folderspan.service.webrtc.WebRtcDeviceMessageClient
import com.folderspan.service.webrtc.decodeWebRtcDeviceMessageBeginResponse
import com.folderspan.service.webrtc.decodeWebRtcDeviceMessageError
import com.folderspan.service.webrtc.encodeWebRtcDeviceMessageBodyFrame
import com.folderspan.service.webrtc.resolveWebRtcDeviceMessageChunkBytes
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.signaling.SignalingMessage
import com.folderspan.service.webrtc.signaling.asTargetDevice
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import strings.AppStrings

internal fun formatWebRtcFileReadFailure(error: Throwable?): String {
    val reason = error?.message.orEmpty()
    return if (reason.isBlank()) {
        AppStrings.webrtc_read_file_failed
    } else {
        AppStrings.webrtc_read_file_failed_with_detail.format(detail = reason)
    }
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
    override fun createWebRtcDeviceMessageClient(
        session: PeerSession,
        identity: DeviceMessageEndpointIdentity,
    ): DeviceMessageClient = WebRtcDeviceMessageClient(
        endpointIdentity = identity,
        chunkBytesProvider = {
            resolveWebRtcDeviceMessageChunkBytes(
                remoteChunkPayloadBytes = session.remoteTransportCapabilities?.maxChunkPayloadBytes,
                remoteFrameBytes = session.remoteTransportCapabilities?.maxFrameBytes,
            )
        },
        beginMessage = { metadata -> requestWebRtcDeviceMessageBegin(session, metadata) },
        sendBodyFrame = { frame -> sendWebRtcDeviceMessageBodyFrame(session, identity, frame) },
        commitMessage = { messageId -> requestWebRtcDeviceMessageCommit(session, messageId) },
    )

    private suspend fun requestWebRtcDeviceMessageBegin(
        session: PeerSession,
        metadata: DeviceMessageMetadata,
    ): Result<DeviceMessageBeginResult> = requestDeviceRpc(
        remoteId = session.remoteId,
        method = WebRtcDeviceRpcMethod.BeginMessage,
        requestPayload = ProtoBuf.encodeToByteArray(metadata),
    ) { envelope ->
        if (envelope.errorMessage.isNotBlank()) {
            return@requestDeviceRpc Result.failure(decodeWebRtcDeviceMessageError(envelope.errorMessage))
        }
        runCatching {
            val response = decodeWebRtcDeviceMessageBeginResponse(envelope.payload)
            if (response.alreadyPersisted) {
                DeviceMessageBeginResult.AlreadyPersisted(
                    response.receipt
                        ?: throw DeviceMessageTransferException(DeviceMessageTransferError.ReceiptMismatch),
                )
            } else {
                DeviceMessageBeginResult.Ready
            }
        }
    }

    private suspend fun sendWebRtcDeviceMessageBodyFrame(
        session: PeerSession,
        identity: DeviceMessageEndpointIdentity,
        bodyFrame: WebRtcDeviceMessageBodyFrame,
    ): Boolean {
        if (!session.messageEndpointActive ||
            session.messageEndpointIdentity != identity ||
            peerSessions[session.remoteId] !== session ||
            session.remoteId !in approvedPeerIds ||
            !session.isConnected()
        ) {
            return false
        }
        val channel = session.primaryChannel() ?: return false
        val frame = wrapFrame(frameDeviceMessageBody, encodeWebRtcDeviceMessageBodyFrame(bodyFrame))
        val remoteFrameLimit = session.remoteTransportCapabilities?.maxFrameBytes
            ?: WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
        if (frame.size > minOf(WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES, remoteFrameLimit)) {
            throw DeviceMessageTransferException(DeviceMessageTransferError.ChunkTooLarge)
        }
        return sendFrameWithBackpressure(channel, frame)
    }

    private suspend fun requestWebRtcDeviceMessageCommit(
        session: PeerSession,
        messageId: String,
    ): Result<DeviceMessageReceipt> = requestDeviceRpc(
        remoteId = session.remoteId,
        method = WebRtcDeviceRpcMethod.CommitMessage,
        requestPayload = messageId.encodeToByteArray(),
    ) { envelope ->
        if (envelope.errorMessage.isNotBlank()) {
            return@requestDeviceRpc Result.failure(decodeWebRtcDeviceMessageError(envelope.errorMessage))
        }
        runCatching { ProtoBuf.decodeFromByteArray<DeviceMessageReceipt>(envelope.payload) }
    }

    internal fun resolveActiveTransferSession(): PeerSession? {
        val preferred = _suggestedRemoteId.value
        val selected = chooseTransferTargetPeerId(
            selectedPeerId = _selectedTransferPeerId.value,
            preferredPeerId = preferred,
            connectedPeerIds = peerSessions.values.filter { it.isConnected() }.mapTo(mutableSetOf()) { it.remoteId },
            availablePeerIds = _availablePeers.value.mapTo(mutableSetOf()) { it.id }
        )
        if (selected != _selectedTransferPeerId.value) {
            _selectedTransferPeerId.value = selected
            publishPeerSessionStates()
        }
        return selected?.let { peerSessions[it] }?.takeIf { it.isConnected() }
    }

    internal suspend fun sendFile(session: PeerSession, file: FileSimpleInfo) {
        if (file.isDirectory) {
            updateTransfer(
                TransferProgress(
                    id = buildWebRtcTransferProgressId(session.remoteId, "${file.path}-${nowMs()}"),
                    name = file.name,
                    totalBytes = 0L,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.Failed,
                    errorMessage = AppStrings.ui_do_not_support_sending_files_to_directories,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                ),
                force = true
            )
            return
        }

        beginOutgoingTransfer(session)
        try {
            sendPreparedFile(
                session = session,
                file = file,
                transferId = 12.randomString(includeSpecial = false),
            )
        } finally {
            endOutgoingTransfer(session)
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
    ): Result<Long> {
        var remoteFailureNotified = false
        suspend fun notifyRemoteFailure(reason: String) {
            if (remoteFailureNotified) return
            remoteFailureNotified = true
            cancelFileStreamTransferQuietly(
                session = session,
                transferId = transferId,
                reason = reason.ifBlank { AppStrings.webrtc_send_failed },
            )
        }
        val activeTransferCount = session.outgoingTransferMutex.withLock {
            session.activeOutgoingTransferCount.coerceAtLeast(1)
        }
        session.peerConnection ?: run {
            val error = IllegalStateException(AppStrings.webrtc_receiver_not_ready)
            notifyRemoteFailure(AppStrings.webrtc_receiver_not_ready)
            return Result.failure(error)
        }
        val control = session.controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
            ?: session.primaryChannel()
            ?: run {
                val error = IllegalStateException(AppStrings.webrtc_data_channel_not_open)
                notifyRemoteFailure(AppStrings.webrtc_data_channel_not_open)
                return Result.failure(error)
            }
        val progressId = buildWebRtcTransferProgressId(session.remoteId, transferId)
        val tracker = SpeedTracker(::nowMs)
        val generation = session.generation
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
            markTransferFailed(progressId, AppStrings.webrtc_data_channel_not_open)
            notifyRemoteFailure(AppStrings.webrtc_data_channel_not_open)
            return Result.failure(IllegalStateException(AppStrings.webrtc_data_channel_not_open))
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
        if (!sendFrameWithBackpressure(control, wrapFrame(frameMeta, metaPayload))) {
            markTransferFailed(progressId, AppStrings.webrtc_send_file_info_failed)
            notifyRemoteFailure(AppStrings.webrtc_send_file_info_failed)
            return Result.failure(IllegalStateException(AppStrings.webrtc_send_file_info_failed))
        }
        logTransferMeta(TransferDirection.Send, meta, session)

        if (awaitReceiverPayloadReady != null) {
            val payloadReady = awaitFileStreamDeferredResult(
                deferred = awaitReceiverPayloadReady,
                timeoutMs = fileStreamPrepareTimeoutMs,
                controlState = controlState,
                suspendTimeoutWhilePaused = true,
            ).getOrElse { error ->
                val message = error.message ?: AppStrings.webrtc_receiver_not_ready
                notifyRemoteFailure(message)
                markTransferFailed(progressId, message)
                return Result.failure(error)
            }
            if (!payloadReady.success) {
                val message = payloadReady.errorMessage.ifBlank { AppStrings.webrtc_receiver_not_ready }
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
                    val failure = receiverResult.exceptionOrNull()
                        ?: IllegalStateException(AppStrings.webrtc_receiver_write_failed)
                    notifyRemoteFailure(failure.message ?: AppStrings.webrtc_receiver_write_failed)
                    return Result.failure(failure)
                }
                if (!receiverResult.getOrThrow().success) {
                    val message = receiverResult.getOrThrow().errorMessage
                        .ifBlank { AppStrings.webrtc_receiver_write_failed }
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
            ) { emit ->
                FileUtils.readFileChunks(FileAccessPermission.Allowed, file.path, chunkSize.toLong()).collect { result ->
                    awaitFileStreamTransferRunning(controlState)
                    if (result.isFailure) {
                        val cause = result.exceptionOrNull()
                        throw IllegalStateException(formatWebRtcFileReadFailure(cause), cause)
                    }
                    val (index, data) = result.getOrNull() ?: return@collect
                    val offset = index * chunkSize.toLong()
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
                    val recoveryResult = completeStripedTransferWithRecovery(
                        session = session,
                        control = control,
                        file = file,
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
                    )
                    if (recoveryResult.isFailure) {
                        val failure = recoveryResult.exceptionOrNull()
                            ?: IllegalStateException(AppStrings.webrtc_receiver_write_failed)
                        notifyRemoteFailure(failure.message ?: AppStrings.webrtc_receiver_write_failed)
                        return Result.failure(failure)
                    }
                }
                markTransferCompleted(progressId, sentBytes)
            }
            Result.success(sentBytes)
        } catch (error: Throwable) {
            if (_transfers.value[progressId]?.status != TransferStatus.Failed) {
                markTransferFailed(progressId, error.message ?: AppStrings.webrtc_send_failed)
            }
            notifyRemoteFailure(error.message ?: AppStrings.webrtc_send_failed)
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
    ): Result<Unit> {
        repeat(fileStreamRecoveryMaxRounds) { round ->
            awaitFileStreamTransferRunning(controlState)
            if (!sendPayloadCompleteFrame(session, control, transferId, round)) {
                markTransferFailed(progressId, AppStrings.webrtc_completion_ack_failed)
                return Result.failure(IllegalStateException(AppStrings.webrtc_completion_ack_failed))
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
                val message = envelope.errorMessage.ifBlank { AppStrings.webrtc_receiver_write_failed }
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }
            if (round == fileStreamRecoveryMaxRounds - 1) {
                val message = AppStrings.webrtc_retransmission_incomplete.format(
                    count = missingRanges.size.toString(),
                )
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }

            LogKit.w(
                AppStrings.ui_start_missing_blocks_transferid_arg0_round_arg1_arg2.format(arg0 = (transferId), arg1 = (round + 1).toString(), arg2 = (fileStreamRecoveryMaxRounds).toString()) +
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
        return Result.failure(IllegalStateException(AppStrings.webrtc_retransmission_limit_exceeded))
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
        ) { emit ->
            splitWebRtcFileStreamMissingRanges(missingRanges, framePayloadCapacity).forEach { range ->
                awaitFileStreamTransferRunning(controlState)
                FileUtils.readFileRangeChunks(FileAccessPermission.Allowed,
                    path = file.path,
                    start = range.startOffset,
                    end = range.endOffsetExclusive,
                    chunkSize = framePayloadCapacity.toLong(),
                ).collect { result ->
                    awaitFileStreamTransferRunning(controlState)
                    if (result.isFailure) {
                        throw IllegalStateException(result.exceptionOrNull()?.message ?: AppStrings.ui_read_failed_to_read_missing_blocks)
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
        val sent = sendFrameWithBackpressure(control, frame)
        if (sent) {
            LogKit.i(AppStrings.ui_send_file_stream_control_message_successfully_remote_arg0_transferid_arg1.format(arg0 = (session.remoteId), arg1 = (transferId)))
        } else {
            LogKit.w(AppStrings.ui_send_file_stream_control_message_failed_remote_arg0_transferid_arg1_type.format(arg0 = (session.remoteId), arg1 = (transferId)))
        }
        return sent
    }

    internal suspend fun sendRandomPayload(session: PeerSession, sizeBytes: Long) {
        val activeTransferCount = beginOutgoingTransfer(session)
        try {
            session.peerConnection ?: run {
                _lastError.value = AppStrings.ui_target_device_connection_not_ready
                return
            }
            val control = session.controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
                ?: session.primaryChannel()
                ?: run {
                    _lastError.value = AppStrings.ui_target_device_data_channel_not_opened
                    return
                }
            val rawTransferId = 12.randomString(includeSpecial = false)
            val progressId = buildWebRtcTransferProgressId(session.remoteId, rawTransferId)
            val tracker = SpeedTracker(::nowMs)
            val generation = session.generation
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
                    name = AppStrings.ui_random_data_arg0.format(arg0 = (displaySize)),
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
                markTransferFailed(progressId, AppStrings.webrtc_data_channel_not_open)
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
            if (!sendFrameWithBackpressure(control, wrapFrame(frameMeta, metaPayload))) {
                markTransferFailed(progressId, AppStrings.webrtc_send_file_info_failed)
                return
            }
            logTransferMeta(TransferDirection.Send, meta, session)

            tracker.start()
            try {
                val sentBytes = sendStripedTransfer(
                    session = session,
                    progressId = progressId,
                    transferId = rawTransferId,
                    name = AppStrings.ui_random_data_arg0.format(arg0 = (displaySize)),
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
                    markTransferFailed(progressId, error.message ?: AppStrings.webrtc_send_failed)
                }
            }
        } finally {
            endOutgoingTransfer(session)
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
                        if (generation != session.generation) {
                            throw IllegalStateException(AppStrings.ui_connection_has_been_reset)
                        }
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
                                throw IllegalStateException(AppStrings.webrtc_data_channel_closed)
                            }
                            reservedWindowBytes += leaseBytes
                        }
                        when (trySendFrame(channel, index, sendWindow, frameBytes, frame)) {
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
                                throw IllegalStateException(AppStrings.webrtc_data_channel_closed)
                            }
                            FrameSendResult.Failed -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                throw IllegalStateException(AppStrings.ui_send_data_failed)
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

    internal suspend fun sendFrameWithBackpressure(channel: WebRtcDataChannel, frame: ByteArray): Boolean {
        while (channel.state == WebRtcDataChannelState.Open) {
            val buffered = channel.bufferedAmount
            if (buffered + frame.size < bufferedAmountLimitBytes) {
                return channel.send(frame)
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
            throw IllegalStateException(AppStrings.ui_data_channel_empty_timeout)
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
        if (channel.send(wrapFrame(frameTransport, payload))) {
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
        channel: WebRtcDataChannel,
        streamIndex: Int,
        sendWindow: WebRtcStripedSendWindow,
        frameBytes: Long,
        frame: ByteArray
    ): FrameSendResult {
        if (channel.state != WebRtcDataChannelState.Open) {
            sendWindow.release(streamIndex, frameBytes)
            return FrameSendResult.Closed
        }
        return if (channel.send(frame)) {
            FrameSendResult.Sent
        } else {
            sendWindow.release(streamIndex, frameBytes)
            if (channel.state == WebRtcDataChannelState.Closed) {
                FrameSendResult.Closed
            } else {
                FrameSendResult.Failed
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

    override suspend fun sendSignaling(message: SignalingMessage) {
        runCatching {
            val client = signalingClient ?: error(AppStrings.webrtc_signaling_not_connected)
            client.send(message)
        }.onFailure { error ->
            LogKit.w(AppStrings.ui_send_signal_failure_type_arg0_to_arg1_arg2.format(arg0 = (message.type), arg1 = (message.to?.id).toString(), arg2 = (error.message).toString()))
            if (currentConfig?.roomId == message.roomId) {
                handleUnexpectedRoomDisconnect("Send ${message.type} failed")
            }
        }
    }

    protected suspend fun awaitPeerAccessToken(remoteId: String): Result<String> {
        peerDeviceAuthTokens[remoteId]
            ?.takeIf { it.isNotBlank() }
            ?.let { token ->
                return Result.success(token)
            }
        val config = currentConfig ?: return Result.failure(IllegalStateException(AppStrings.webrtc_not_in_room))
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException(AppStrings.webrtc_target_device_not_connected))
        val (waiter, created) = pendingPeerAccessTokenRequestMutex.withLock {
            pendingPeerAccessTokenRequests[remoteId]?.let { existing ->
                existing to false
            } ?: run {
                val deferred = CompletableDeferred<Result<String>>()
                pendingPeerAccessTokenRequests[remoteId] = deferred
                deferred to true
            }
        }
        if (created) {
            pendingOutboundApprovalIds += remoteId
            publishPeerSessionStates()
            sendSignaling(
                SignalingMessage(
                    type = "connect-request",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs()
                )
            )
        }
        return try {
            withTimeout(accessTokenRequestTimeoutMs.milliseconds) {
                waiter.await()
            }
        } catch (_: TimeoutCancellationException) {
            Result.failure(IllegalStateException(AppStrings.webrtc_access_authorization_timeout))
        } finally {
            if (created) {
                pendingPeerAccessTokenRequestMutex.withLock {
                    if (pendingPeerAccessTokenRequests[remoteId] === waiter) {
                        pendingPeerAccessTokenRequests.remove(remoteId)
                    }
                }
            }
        }
    }

    override suspend fun completePendingPeerAccessTokenRequest(
        remoteId: String,
        result: Result<String>
    ): Boolean {
        val waiter = pendingPeerAccessTokenRequestMutex.withLock {
            pendingPeerAccessTokenRequests.remove(remoteId)
        } ?: return false
        waiter.complete(result)
        return true
    }

    override suspend fun failPendingPeerAccessTokenRequests(reason: String, remoteId: String?) {
        val waiters = pendingPeerAccessTokenRequestMutex.withLock {
            if (remoteId == null) {
                pendingPeerAccessTokenRequests.values.toList().also {
                    pendingPeerAccessTokenRequests.clear()
                }
            } else {
                listOfNotNull(pendingPeerAccessTokenRequests.remove(remoteId))
            }
        }
        waiters.forEach { waiter ->
            waiter.complete(Result.failure(IllegalStateException(reason)))
        }
    }

    protected fun newArchiveTransferId(): String = "archive:${20.randomString(includeSpecial = false)}"

    protected suspend fun registerArchiveFrameChannel(
        remoteId: String,
        transferId: String,
    ): Channel<WebRtcArchiveFrame> {
        val key = webRtcArchiveTransferKey(remoteId, transferId)
        val channel = Channel<WebRtcArchiveFrame>(capacity = 4)
        archiveFrameChannelMutex.withLock {
            check(archiveFrameChannels.put(key, channel) == null) { "archive transfer already exists: $transferId" }
        }
        return channel
    }

    protected suspend fun removeArchiveFrameChannel(
        remoteId: String,
        transferId: String,
        cause: Throwable? = null,
    ) {
        val channel = archiveFrameChannelMutex.withLock {
            archiveFrameChannels.remove(webRtcArchiveTransferKey(remoteId, transferId))
        }
        channel?.close(cause)
    }

    protected suspend fun sendArchiveFrame(
        remoteId: String,
        frame: WebRtcArchiveFrame,
    ): Boolean {
        val session = peerSessions[remoteId]?.takeIf { it.isConnected() } ?: return false
        val channel = session.primaryChannel() ?: return false
        val encoded = wrapFrame(frameArchive, encodeWebRtcArchiveFrame(frame))
        require(encoded.size <= WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES) {
            "archive frame exceeds WebRTC DataChannel limit"
        }
        return sendFrameWithBackpressure(channel, encoded)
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
        val authToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException(AppStrings.webrtc_target_device_not_connected))
        val channel = session.primaryChannel()
            ?: return Result.failure(IllegalStateException(AppStrings.webrtc_data_channel_not_open))
        val requestId = "device:${method.name}:${12.randomString(includeSpecial = false)}"
        val deferred = CompletableDeferred<WebRtcDeviceRpcEnvelope>()

        pendingDeviceRpcMutex.withLock {
            pendingDeviceRpcRequests[requestId] = deferred
        }

        return try {
            val envelope = WebRtcDeviceRpcEnvelope(
                requestId = requestId,
                method = method,
                isResponse = false,
                authToken = authToken,
                payload = requestPayload ?: byteArrayOf()
            )
            val frame = buildDeviceRpcFrame(envelope).getOrElse { error ->
                return Result.failure(error)
            }
            val sent = sendFrameWithBackpressure(
                channel,
                frame
            )
            if (!sent) {
                return Result.failure(IllegalStateException(AppStrings.webrtc_data_channel_closed))
            }
            val response = withTimeout(deviceRpcTimeoutMs.milliseconds) {
                deferred.await()
            }
            decoder(response)
        } catch (error: Throwable) {
            Result.failure(error)
        } finally {
            pendingDeviceRpcMutex.withLock {
                pendingDeviceRpcRequests.remove(requestId)
            }
        }
    }

    internal suspend fun registerPendingFileStreamReady(
        transferId: String,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamReadyMutex.withLock {
            pendingFileStreamReady[transferId] = deferred
        }
        return deferred
    }

    internal suspend fun registerPendingFileStreamPayloadReady(
        transferId: String,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamPayloadReadyMutex.withLock {
            pendingFileStreamPayloadReady[transferId] = deferred
        }
        return deferred
    }

    internal suspend fun registerPendingFileStreamResult(
        transferId: String,
    ): Channel<WebRtcFileStreamControlEnvelope> {
        val channel = Channel<WebRtcFileStreamControlEnvelope>(Channel.UNLIMITED)
        pendingFileStreamResultMutex.withLock {
            pendingFileStreamResults[transferId] = channel
        }
        return channel
    }

    internal suspend fun registerPendingFileStreamControlResult(
        transferId: String,
        resultType: WebRtcFileStreamControlType,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamControlResultMutex.withLock {
            pendingFileStreamControlResults[
                buildWebRtcFileStreamControlResultKey(transferId, resultType)
            ] = deferred
        }
        return deferred
    }

    internal fun buildDeviceRpcFrame(envelope: WebRtcDeviceRpcEnvelope): Result<ByteArray> {
        val frame = wrapFrame(frameDeviceRpc, encodeWebRtcDeviceRpcEnvelope(envelope))
        return if (frame.size > WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES) {
            Result.failure(
                IllegalArgumentException(
                    AppStrings.ui_device_rpc_frame_too_big_arg0_b_exceeding_control_channel_limit_arg1_b.format(arg0 = (frame.size).toString(), arg1 = (WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES).toString())
                )
            )
        } else {
            Result.success(frame)
        }
    }

    override fun failPendingDeviceRpcRequests(reason: String) {
        val pending = pendingDeviceRpcRequests.values.toList()
        pendingDeviceRpcRequests.clear()
        pending.forEach { deferred ->
            deferred.completeExceptionally(IllegalStateException(reason))
        }
        val archiveError = IllegalStateException(reason)
        archiveFrameChannels.values.forEach { channel -> channel.close(archiveError) }
        archiveFrameChannels.clear()
        archiveTransferJobs.values.forEach { job -> job.cancel(reason) }
        archiveTransferJobs.clear()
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
        while (remainingMs > 0L) {
            throwIfFileStreamTransferCancelled(controlState)
            val paused = suspendTimeoutWhilePaused && isFileStreamTransferPaused(controlState)
            val sliceMs = minOf(250L, remainingMs)
            val result = withTimeoutOrNull(sliceMs.milliseconds) { deferred.await() }
            if (result != null) {
                return result
            }
            if (!paused) {
                remainingMs -= sliceMs
            }
        }
        throw IllegalStateException(AppStrings.webrtc_file_stream_control_timeout)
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
    ) {
        cancelFileStreamTransferControl(transferId, reason)
        val activeSession = session?.takeIf { it.isConnected() } ?: return
        runCatching {
            sendFileStreamControlEnvelope(
                activeSession,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.CancelTransfer,
                    transferId = transferId,
                    errorMessage = reason,
                )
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
        while (remainingMs > 0L) {
            throwIfFileStreamTransferCancelled(controlState)
            val paused = suspendTimeoutWhilePaused && isFileStreamTransferPaused(controlState)
            val sliceMs = minOf(250L, remainingMs)
            val result = withTimeoutOrNull(sliceMs.milliseconds) { channel.receiveCatching() }
            if (result != null) {
                if (result.isClosed) {
                    throw result.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_file_stream_result_channel_closed)
                }
                return result.getOrThrow()
            }
            if (!paused) {
                remainingMs -= sliceMs
            }
        }
        throw IllegalStateException(AppStrings.ui_timeout_for_file_stream_result)
    }

}
