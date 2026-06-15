package app.filemanager.service.webrtc.controller.transfer

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.randomString
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.webrtc.controller.core.FileSystemIncomingFileChunkWriter
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriter
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import app.filemanager.service.webrtc.models.TransferDirection
import app.filemanager.service.webrtc.transfer.*
import app.filemanager.utils.LogKit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
        reason: String = "任务已取消",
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
            return Result.failure(IllegalArgumentException("暂不支持目录流传输"))
        }
        val authToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException("目标设备未连接"))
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
                val reason = error.message ?: "等待文件流控制超时"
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
                return Result.failure(IllegalStateException(ready.errorMessage.ifBlank { "远端拒绝发送文件" }))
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
                val reason = error.message ?: "等待文件流接收结果超时"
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
            ?: return Result.failure(IllegalStateException("传输未进行中"))
        val previousPaused = isFileStreamTransferPaused(controlState)
        val cancelReason = reason.ifBlank { "任务已取消" }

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
            ?: return Result.failure(IllegalStateException("控制类型无结果类型"))
        val deferred = registerPendingFileStreamControlResult(transferId, resultType)
        val session = peerSessions[controlState.remoteId]
        return try {
            val sent = if (session != null && session.isConnected()) {
                sendFileStreamControlEnvelope(
                    session,
                    WebRtcFileStreamControlEnvelope(
                        type = action.toControlType(),
                        transferId = transferId,
                        errorMessage = if (action == WebRtcFileStreamTransferControlAction.Cancel) cancelReason else ""
                    )
                )
            } else {
                false
            }
            if (!sent) {
                if (!controlState.localSendsPayload && action != WebRtcFileStreamTransferControlAction.Cancel) {
                    setFileStreamTransferPaused(transferId, previousPaused)
                }
                return if (action == WebRtcFileStreamTransferControlAction.Cancel || controlState.localSendsPayload) {
                    Result.success(true)
                } else {
                    Result.failure(IllegalStateException("发送控制消息失败"))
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
                return Result.failure(IllegalStateException(response.errorMessage.ifBlank { "远端拒绝控制请求" }))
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
        throw IllegalStateException("等待文件流接收结果超时")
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
            "接收空闲，主动请求缺块重传: remote=${session.remoteId} transferId=${state.rawTransferId} " +
                "received=${completion.receivedBytes}/${completion.totalBytes} missing=${completion.missingRanges.size}"
        )
        return sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.TransferResult,
                transferId = state.rawTransferId,
                success = false,
                errorMessage = "接收空闲，主动请求缺块重传",
                missingRanges = completion.missingRanges,
            )
        )
    }
}
