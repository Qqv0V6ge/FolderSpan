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
import com.folderspan.service.webrtc.controller.core.WebRtcFileStreamControlResultWaiterKey
import com.folderspan.service.webrtc.models.TransferDirection
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
        val accessToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = currentPeerSession(remoteId)
            ?.takeIf { candidate ->
                isCurrentPeerAccessTokenOwner(candidate, accessToken.owner)
            }
            ?: return Result.failure(IllegalStateException("目标设备会话或授权已替换"))
        val receiveGeneration = session.generation
        val transferId = requestId.ifBlank { 12.randomString(includeSpecial = false) }
        if (
            !WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = transferId,
                totalBytes = source.size,
                streams = 1,
                chunkSize = null,
            )
        ) {
            return Result.failure(IllegalArgumentException("接收传输参数无效"))
        }
        val admitted = session.receiveMutex.withLock {
            if (
                session.generation != receiveGeneration ||
                session.receiveStateGeneration != receiveGeneration ||
                session.receiveTransferBudget.isAdmitted(transferId) ||
                session.receiveTransfers.containsKey(transferId) ||
                session.pendingIncomingFileTargets.containsKey(transferId)
            ) {
                false
            } else {
                session.receiveTransferBudget.tryAdmit(transferId).also { accepted ->
                    if (accepted) {
                        trackPendingReceiveDeadlineLocked(session, transferId)
                    }
                }
            }
        }
        if (!admitted) {
            return Result.failure(IllegalStateException("接收传输数量超过安全上限或任务已存在"))
        }
        val controlState = runCatching {
            registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = remoteId,
                generation = receiveGeneration,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                peerAccessTokenOwner = accessToken.owner,
                peerIssuedAuthToken = accessToken.token,
            )
        }.getOrElse { error ->
            releasePendingDownloadAdmissionIfOwned(
                session = session,
                transferId = transferId,
                generation = receiveGeneration,
            )
            return Result.failure(error)
        }
        val readyDeferred = runCatching {
            registerPendingFileStreamReady(controlState)
        }.getOrElse { error ->
            unregisterFileStreamTransferControl(controlState)
            releasePendingDownloadAdmissionIfOwned(
                session = session,
                transferId = transferId,
                generation = receiveGeneration,
            )
            return Result.failure(error)
        }
        val localResult = CompletableDeferred<Result<Boolean>>()
        val target = prepareIncomingFileTarget(
            finalPath = destPath,
            totalBytes = source.size,
            transferId = transferId,
            onProgress = onProgress,
            localResult = localResult,
            writer = writer ?: FileSystemIncomingFileChunkWriter,
        ).copy(
            transferControlState = controlState,
            ownerGeneration = receiveGeneration,
        )
        val targetRegistered = session.receiveMutex.withLock {
            if (
                session.generation != receiveGeneration ||
                session.receiveStateGeneration != receiveGeneration ||
                currentPeerSession(remoteId) !== session
            ) {
                false
            } else {
                session.pendingIncomingFileTargets[transferId] = target
                true
            }
        }
        if (!targetRegistered) {
            cleanupIncomingFileTarget(target)
            unregisterFileStreamTransferControl(controlState)
            return Result.failure(IllegalStateException("目标设备会话已替换"))
        }

        return try {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSend,
                    transferId = transferId,
                    authToken = accessToken.token,
                    path = source.path
                ),
                expectedControlState = controlState,
            )
            val ready = awaitFileStreamDeferredResult(
                deferred = readyDeferred,
                timeoutMs = fileStreamPrepareTimeoutMs,
                controlState = controlState,
                suspendTimeoutWhilePaused = true,
            ).getOrElse { error ->
                if (error is CancellationException && !currentCoroutineContext().isActive) {
                    throw error
                }
                val reason = error.message ?: "等待文件流控制超时"
                runCatching {
                    requestFileStreamTransferControl(
                        transferId = transferId,
                        action = WebRtcFileStreamTransferControlAction.Cancel,
                        reason = reason,
                        expectedControlState = controlState,
                    )
                }
                return Result.failure(error)
            }
            if (!ready.success) {
                val removed = releasePendingDownloadAdmissionIfOwned(
                    session = session,
                    transferId = transferId,
                    generation = receiveGeneration,
                    expectedTarget = target,
                    removeExpectedTarget = true,
                )
                if (removed) {
                    cleanupIncomingFileTarget(target)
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
                if (error is CancellationException && !currentCoroutineContext().isActive) {
                    throw error
                }
                val reason = error.message ?: "等待文件流接收结果超时"
                runCatching {
                    requestFileStreamTransferControl(
                        transferId = transferId,
                        action = WebRtcFileStreamTransferControlAction.Cancel,
                        reason = reason,
                        expectedControlState = controlState,
                    )
                }
                Result.failure(error)
            }
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                runCatching {
                    requestFileStreamTransferControl(
                        transferId = transferId,
                        action = WebRtcFileStreamTransferControlAction.Cancel,
                        reason = error.message ?: "下载任务已取消",
                        expectedControlState = controlState,
                    )
                }
            }
            throw error
        } finally {
            withContext(NonCancellable) {
                unregisterPendingFileStreamReady(controlState, readyDeferred)
                unregisterFileStreamTransferControl(controlState)
                releasePendingDownloadAdmissionIfOwned(
                    session = session,
                    transferId = transferId,
                    generation = receiveGeneration,
                    expectedTarget = target,
                    requireTargetAbsent = true,
                )
            }
        }
    }

    private suspend fun releasePendingDownloadAdmissionIfOwned(
        session: PeerSession,
        transferId: String,
        generation: Int,
        expectedTarget: IncomingFileTarget? = null,
        removeExpectedTarget: Boolean = false,
        requireTargetAbsent: Boolean = false,
    ): Boolean {
        return session.receiveMutex.withLock {
            if (
                session.generation != generation ||
                session.receiveStateGeneration != generation ||
                session.receiveTransfers[transferId] != null
            ) {
                return@withLock false
            }
            val pendingTarget = session.pendingIncomingFileTargets[transferId]
            if (
                expectedTarget != null &&
                pendingTarget != null &&
                pendingTarget !== expectedTarget
            ) {
                return@withLock false
            }
            if (requireTargetAbsent && pendingTarget != null) {
                return@withLock false
            }
            if (removeExpectedTarget) {
                if (pendingTarget !== expectedTarget) {
                    return@withLock false
                }
                session.pendingIncomingFileTargets.remove(transferId)
            }
            session.pendingStripedRanges.remove(transferId)
            session.receiveDeadlines.remove(transferId)
            session.receiveTransferBudget.release(transferId)
            true
        }
    }

    private suspend fun requestFileStreamTransferControl(
        transferId: String,
        action: WebRtcFileStreamTransferControlAction,
        reason: String = "",
        expectedControlState: FileStreamTransferControlState? = null,
    ): Result<Boolean> {
        val controlState = if (expectedControlState == null) {
            getFileStreamTransferControl(transferId)
                ?: return Result.failure(IllegalStateException("传输未进行中"))
        } else {
            if (
                expectedControlState.transferId != transferId ||
                !isCurrentFileStreamTransferControl(expectedControlState)
            ) {
                return Result.failure(IllegalStateException("传输所属会话已替换"))
            }
            expectedControlState
        }
        val previousPaused = isFileStreamTransferPaused(controlState)
        val cancelReason = reason.ifBlank { "任务已取消" }

        when (action) {
            WebRtcFileStreamTransferControlAction.Pause ->
                setFileStreamTransferPaused(controlState, paused = true)
            WebRtcFileStreamTransferControlAction.Resume ->
                setFileStreamTransferPaused(controlState, paused = false)
            WebRtcFileStreamTransferControlAction.Cancel -> {
                cancelFileStreamTransferControl(controlState, cancelReason)
            }
        }

        val session = currentPeerSession(controlState.remoteId)
            ?.takeIf { it.generation == controlState.generation }
        var localCancelCleanupCompleted = false

        suspend fun cleanupCancelledIncomingTransfer() {
            if (
                action != WebRtcFileStreamTransferControlAction.Cancel ||
                localCancelCleanupCompleted
            ) {
                return
            }
            localCancelCleanupCompleted = true
            currentPeerSession(controlState.remoteId)
                ?.takeIf { candidate ->
                    candidate.sessionInstanceId == controlState.sessionInstanceId &&
                        candidate.generation == controlState.generation &&
                        candidate.fileStreamAuthorizationEpoch ==
                            controlState.authorizationEpoch
                }
                ?.let { currentSession ->
                    cancelIncomingFileStreamTransfer(
                        session = currentSession,
                        transferId = transferId,
                        reason = cancelReason,
                        expectedControlState = controlState,
                    )
                }
        }

        suspend fun sendControlEnvelope(): Boolean {
            return session != null &&
                session.isConnected() &&
                sendFileStreamControlEnvelope(
                    session,
                    WebRtcFileStreamControlEnvelope(
                        type = action.toControlType(),
                        transferId = transferId,
                        errorMessage = if (
                            action == WebRtcFileStreamTransferControlAction.Cancel
                        ) {
                            cancelReason
                        } else {
                            ""
                        },
                    ),
                    expectedControlState = controlState,
                )
        }

        if (action == WebRtcFileStreamTransferControlAction.Cancel) {
            return try {
                val sent = sendControlEnvelope()
                if (sent) {
                    Result.success(true)
                } else {
                    Result.failure(
                        IllegalStateException("传输已在本地取消，但未能通知远端")
                    )
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Result.failure(error)
            } finally {
                withContext(NonCancellable) {
                    // 必须在 exact CancelTransfer 发出后再 detach，否则 owner gate 会拒绝线上取消帧。
                    cleanupCancelledIncomingTransfer()
                    unregisterFileStreamTransferControl(controlState)
                }
            }
        }

        val resultType = action.toControlType().resultTypeForControl()
            ?: return Result.failure(IllegalStateException("控制类型无结果类型"))
        val deferred = registerPendingFileStreamControlResult(controlState, resultType)
        return try {
            val sent = sendControlEnvelope()
            if (!sent) {
                if (!controlState.localSendsPayload) {
                    setFileStreamTransferPaused(controlState, previousPaused)
                }
                return if (controlState.localSendsPayload) {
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
                if (!controlState.localSendsPayload) {
                    setFileStreamTransferPaused(controlState, previousPaused)
                }
                return Result.failure(IllegalStateException(response.errorMessage.ifBlank { "远端拒绝控制请求" }))
            }
            Result.success(true)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            if (controlState.localSendsPayload) {
                Result.success(true)
            } else {
                Result.failure(error)
            }
        } finally {
            withContext(NonCancellable) {
                unregisterPendingFileStreamControlResult(
                    controlState = controlState,
                    resultType = resultType,
                    deferred = deferred,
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
            ),
            expectedControlState = state.transferControlState,
            expectedGeneration = state.ownerGeneration.takeIf {
                state.transferControlState == null
            },
        )
    }
}
