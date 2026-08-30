package com.folderspan.service.webrtc.controller.transfer

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.randomString
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.core.FileSystemIncomingFileChunkWriter
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriter
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.models.TransferDirection
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import strings.AppStrings
import kotlin.time.Duration.Companion.milliseconds

abstract class MultiPeerWebRtcControllerTransferReceive(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerTransferSend(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    suspend fun pauseFileStreamTransfer(transferId: String): Result<Boolean> {
        return requestFileStreamTransferControl(
            transferId = transferId,
            action = WebRtcFileStreamTransferControlAction.Pause,
        )
    }

    suspend fun resumeFileStreamTransfer(transferId: String): Result<Boolean> {
        return requestFileStreamTransferControl(
            transferId = transferId,
            action = WebRtcFileStreamTransferControlAction.Resume,
        )
    }

    suspend fun cancelFileStreamTransfer(
        transferId: String,
        reason: String = AppStrings.message_task_cancelled,
    ): Result<Boolean> {
        return requestFileStreamTransferControl(
            transferId = transferId,
            action = WebRtcFileStreamTransferControlAction.Cancel,
            reason = reason,
        )
    }

    suspend fun downloadPeerFileToLocal(
        remoteId: String,
        source: FileSimpleInfo,
        destPath: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        requestId: String = "",
        writer: IncomingFileChunkWriter? = null,
    ): Result<Boolean> {
        if (source.isDirectory) {
            return Result.failure(IllegalArgumentException(AppStrings.webrtc_directory_stream_not_supported))
        }
        val authToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException(AppStrings.webrtc_target_device_not_connected))
        val transferId = requestId.ifBlank { 12.randomString(includeSpecial = false) }
        val controlState = registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = remoteId,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
        )
        val readyDeferred = registerPendingFileStreamReady(transferId)
        val localResult = CompletableDeferred<Result<Boolean>>()
        val target = prepareIncomingFileTarget(
            finalPath = destPath,
            totalBytes = source.size,
            transferId = transferId,
            onProgress = onProgress,
            localResult = localResult,
            writer = writer ?: FileSystemIncomingFileChunkWriter,
        )
        session.receiveMutex.withLock {
            session.pendingIncomingFileTargets[transferId] = target
        }

        return try {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSend,
                    transferId = transferId,
                    authToken = authToken,
                    path = source.path
                )
            )
            val ready = awaitFileStreamDeferredResult(
                deferred = readyDeferred,
                timeoutMs = fileStreamPrepareTimeoutMs,
                controlState = controlState,
                suspendTimeoutWhilePaused = true,
            ).getOrElse { error ->
                val reason = error.message ?: AppStrings.webrtc_file_stream_control_timeout
                runCatching {
                    cancelFileStreamTransfer(transferId, reason)
                }
                return Result.failure(error)
            }
            if (!ready.success) {
                cleanupIncomingFileTarget(target)
                session.receiveMutex.withLock {
                    session.pendingIncomingFileTargets.remove(transferId)
                }
                return Result.failure(
                    IllegalStateException(
                        ready.errorMessage.ifBlank { AppStrings.webrtc_remote_rejected_file }
                    )
                )
            }
            val downloadIdleTimeoutMs = if (session.isRelayConnection && source.size > 0) {
                val conservativeSpeedBps = 256L * 1024L
                val estimatedSec = source.size.toDouble() / conservativeSpeedBps
                (estimatedSec * 3.0 * 1000).toLong().coerceIn(fileStreamResultTimeoutMs, 600_000L)
            } else {
                fileStreamResultTimeoutMs
            }
            try {
                awaitLocalFileStreamResult(
                    deferred = localResult,
                    idleTimeoutMs = downloadIdleTimeoutMs,
                    controlState = controlState,
                    session = session,
                    transferId = transferId,
                    currentProgress = {
                        readIncomingFileTransferProgress(session, transferId)
                    },
                )
            } catch (error: Throwable) {
                val reason = error.message ?: AppStrings.webrtc_file_receive_result_timeout
                runCatching {
                    cancelFileStreamTransfer(transferId, reason)
                }
                Result.failure(error)
            }
        } finally {
            pendingFileStreamReadyMutex.withLock {
                pendingFileStreamReady.remove(transferId)
            }
            unregisterFileStreamTransferControl(transferId)
        }
    }

    private suspend fun requestFileStreamTransferControl(
        transferId: String,
        action: WebRtcFileStreamTransferControlAction,
        reason: String = "",
    ): Result<Boolean> {
        val controlState = getFileStreamTransferControl(transferId)
            ?: return Result.failure(IllegalStateException(AppStrings.webrtc_transfer_not_in_progress))
        val previousPaused = isFileStreamTransferPaused(controlState)
        val cancelReason = reason.ifBlank { AppStrings.message_task_cancelled }

        when (action) {
            WebRtcFileStreamTransferControlAction.Pause -> setFileStreamTransferPaused(transferId, paused = true)
            WebRtcFileStreamTransferControlAction.Resume -> setFileStreamTransferPaused(transferId, paused = false)
            WebRtcFileStreamTransferControlAction.Cancel -> {
                cancelFileStreamTransferControl(transferId, cancelReason)
                peerSessions[controlState.remoteId]?.let { session ->
                    cancelIncomingFileStreamTransfer(session, transferId, cancelReason)
                }
            }
        }

        val resultType = action.toControlType().resultTypeForControl()
            ?: return Result.failure(IllegalStateException(AppStrings.webrtc_control_result_type_missing))
        val deferred = registerPendingFileStreamControlResult(transferId, resultType)
        val session = peerSessions[controlState.remoteId]
        return try {
            val sent = session != null && session.isConnected() && sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = action.toControlType(),
                    transferId = transferId,
                    errorMessage = if (action == WebRtcFileStreamTransferControlAction.Cancel) cancelReason else ""
                )
            )
            if (!sent) {
                if (!controlState.localSendsPayload && action != WebRtcFileStreamTransferControlAction.Cancel) {
                    setFileStreamTransferPaused(transferId, previousPaused)
                }
                return if (action == WebRtcFileStreamTransferControlAction.Cancel || controlState.localSendsPayload) {
                    Result.success(true)
                } else {
                    Result.failure(IllegalStateException(AppStrings.webrtc_send_control_failed))
                }
            }

            val response = awaitFileStreamDeferred(
                deferred = deferred,
                timeoutMs = deviceRpcTimeoutMs,
                controlState = controlState,
                suspendTimeoutWhilePaused = true,
            )
            if (!response.success) {
                if (!controlState.localSendsPayload && action != WebRtcFileStreamTransferControlAction.Cancel) {
                    setFileStreamTransferPaused(transferId, previousPaused)
                }
                return Result.failure(
                    IllegalStateException(
                        response.errorMessage.ifBlank { AppStrings.webrtc_remote_rejected_control }
                    )
                )
            }
            Result.success(true)
        } catch (error: Throwable) {
            if (action == WebRtcFileStreamTransferControlAction.Cancel || controlState.localSendsPayload) {
                Result.success(true)
            } else {
                Result.failure(error)
            }
        } finally {
            pendingFileStreamControlResultMutex.withLock {
                pendingFileStreamControlResults.remove(
                    buildWebRtcFileStreamControlResultKey(transferId, resultType)
                )
            }
        }
    }

    private suspend fun awaitLocalFileStreamResult(
        deferred: CompletableDeferred<Result<Boolean>>,
        idleTimeoutMs: Long,
        controlState: FileStreamTransferControlState,
        session: PeerSession,
        transferId: String,
        currentProgress: suspend () -> Long,
    ): Result<Boolean> {
        val timeoutTracker = TransferIdleTimeoutTracker(
            timeoutMs = idleTimeoutMs,
            initialProgress = currentProgress(),
        )
        while (timeoutTracker.remainingMs() > 0L) {
            throwIfFileStreamTransferCancelled(controlState)
            val paused = isFileStreamTransferPaused(controlState)
            val sliceMs = minOf(250L, timeoutTracker.remainingMs())
            val result = withTimeoutOrNull(sliceMs.milliseconds) { deferred.await() }
            if (result != null) {
                return result
            }
            timeoutTracker.onSlice(
                progress = currentProgress(),
                elapsedMs = sliceMs,
                paused = paused,
            )
        }
        if (requestMissingRangeRecovery(session = session, transferId = transferId)) {
            timeoutTracker.reset(currentProgress())
            while (timeoutTracker.remainingMs() > 0L) {
                throwIfFileStreamTransferCancelled(controlState)
                val paused = isFileStreamTransferPaused(controlState)
                val sliceMs = minOf(250L, timeoutTracker.remainingMs())
                val result = withTimeoutOrNull(sliceMs.milliseconds) { deferred.await() }
                if (result != null) {
                    return result
                }
                timeoutTracker.onSlice(
                    progress = currentProgress(),
                    elapsedMs = sliceMs,
                    paused = paused,
                )
            }
        }
        throw IllegalStateException(AppStrings.webrtc_file_receive_result_timeout)
    }

    private suspend fun readIncomingFileTransferProgress(
        session: PeerSession,
        transferId: String,
    ): Long {
        val state = session.receiveMutex.withLock { session.receiveTransfers[transferId] }
        if (state != null) {
            return state.mutex.withLock { state.receivedBytes }
        }
        return session.receiveMutex.withLock {
            session.pendingStripedRanges[transferId]?.totalBytes ?: 0L
        }
    }

    private suspend fun requestMissingRangeRecovery(
        session: PeerSession,
        transferId: String,
    ): Boolean {
        val state = session.receiveMutex.withLock { session.receiveTransfers[transferId] } ?: return false
        val completion = state.mutex.withLock {
            val missingRanges = state.receivedRangeTracker?.missingRanges(state.totalBytes).orEmpty()
            PayloadCompletionState(
                receivedBytes = state.receivedBytes,
                totalBytes = state.totalBytes,
                missingRanges = buildWebRtcFileStreamMissingRanges(missingRanges, state.totalBytes),
            )
        }
        if (completion.receivedBytes >= completion.totalBytes || completion.missingRanges.isEmpty()) {
            return false
        }
        LogKit.w(
            AppStrings.webrtc_receiver_idle_request_retransmission_remote_arg0_transfer_id_arg1.format(arg0 = (session.remoteId).toString(), arg1 = (state.rawTransferId).toString()) +
                "received=${completion.receivedBytes}/${completion.totalBytes} missing=${completion.missingRanges.size}"
        )
        return sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.TransferResult,
                transferId = state.rawTransferId,
                success = false,
                errorMessage = AppStrings.webrtc_receiver_idle_retransmission_requested,
                missingRanges = completion.missingRanges,
            )
        )
    }
}
