package com.folderspan.service.webrtc.controller.transfer

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.randomString
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcControllerConnection
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.controller.core.WebRtcSessionBoundAccessToken
import com.folderspan.service.webrtc.controller.core.matchesWebRtcSessionBoundAccessToken
import com.folderspan.service.webrtc.models.TransferDirection
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlEnvelope
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlType
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

abstract class MultiPeerWebRtcControllerTransferSend(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerConnection(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    fun sendFiles(files: List<FileSimpleInfo>) {
        if (files.isEmpty()) return
        val session = resolveActiveTransferSession() ?: run {
            _lastError.value = "未选择已连接的目标设备"
            return
        }
        val senderScope = sendScope ?: run {
            _lastError.value = "连接未就绪"
            return
        }
        files.forEach { file ->
            if (session.sendSemaphore.availablePermits == 0) {
                LogKit.w("Queue transfer: peer=${session.remoteId} file=${file.name} (concurrency limit)")
            }
            senderScope.launch(Dispatchers.Default) {
                session.sendSemaphore.withPermit {
                    sendFile(session, file)
                }
            }
        }
    }

    fun sendRandomData(sizeBytes: Long) {
        if (sizeBytes <= 0L) return
        val session = resolveActiveTransferSession() ?: run {
            _lastError.value = "未选择已连接的目标设备"
            return
        }
        val senderScope = sendScope ?: run {
            _lastError.value = "连接未就绪"
            return
        }
        senderScope.launch(Dispatchers.Default) {
            session.sendSemaphore.withPermit {
                sendRandomPayload(session, sizeBytes)
            }
        }
    }

    suspend fun uploadLocalFileToPeer(
        remoteId: String,
        source: FileSimpleInfo,
        destPath: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        requestId: String = "",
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
        val generation = accessToken.owner.generation
        val signalingContext = captureSignalingContext()
            ?: return Result.failure(IllegalStateException("WebRTC 信令会话已失效"))
        val signalingSessionId = signalingContext.localSignalingSessionId
            .takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("WebRTC 信令会话已失效"))
        val tokenBinding = WebRtcSessionBoundAccessToken(
            remoteId = remoteId,
            signalingSessionId = signalingSessionId,
            token = accessToken.token,
            owner = accessToken.owner,
        )
        val revalidateAuthorization: suspend () -> Result<Unit> = {
            if (
                !isSignalingContextCurrent(signalingContext) ||
                !isCurrentPeerAccessTokenOwner(session, accessToken.owner) ||
                !matchesWebRtcSessionBoundAccessToken(
                    binding = tokenBinding,
                    remoteId = session.remoteId,
                    signalingSessionId = signalingSessionId,
                    presentedToken = peerAccessTokenForOwner(accessToken.owner).orEmpty(),
                    expectedOwner = accessToken.owner,
                )
            ) {
                Result.failure(IllegalStateException("对端会话授权已失效"))
            } else {
                Result.success(Unit)
            }
        }
        revalidateAuthorization().getOrElse { error ->
            return Result.failure(error)
        }
        val transferId = requestId.ifBlank { 12.randomString(includeSpecial = false) }
        val controlState = runCatching {
            registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = remoteId,
                generation = generation,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                requireNew = true,
                ownerSession = session,
                peerAccessTokenOwner = accessToken.owner,
                peerIssuedAuthToken = accessToken.token,
            )
        }.getOrElse { error ->
            return Result.failure(error)
        }
        val readyDeferred = runCatching {
            registerPendingFileStreamReady(controlState)
        }.getOrElse { error ->
            unregisterFileStreamTransferControl(controlState)
            return Result.failure(error)
        }
        val payloadReadyDeferred = runCatching {
            registerPendingFileStreamPayloadReady(controlState)
        }.getOrElse { error ->
            unregisterPendingFileStreamReady(controlState, readyDeferred)
            unregisterFileStreamTransferControl(controlState)
            return Result.failure(error)
        }
        val resultChannel = runCatching {
            registerPendingFileStreamResult(controlState)
        }.getOrElse { error ->
            unregisterPendingFileStreamReady(controlState, readyDeferred)
            unregisterPendingFileStreamPayloadReady(controlState, payloadReadyDeferred)
            unregisterFileStreamTransferControl(controlState)
            return Result.failure(error)
        }

        return try {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceive,
                    transferId = transferId,
                    authToken = accessToken.token,
                    path = destPath,
                    name = source.name,
                    fileSize = source.size,
                    mimeType = source.mineType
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
                cancelFileStreamTransferQuietly(
                    session = session,
                    transferId = transferId,
                    reason = error.message ?: "等待文件流控制超时",
                    expectedControlState = controlState,
                )
                return Result.failure(error)
            }
            if (!ready.success) {
                return Result.failure(IllegalStateException(ready.errorMessage.ifBlank { "远端拒绝接收文件" }))
            }
            session.sendSemaphore.withPermit {
                beginOutgoingTransfer(session)
                try {
                    val result = sendPreparedFile(
                        session = session,
                        file = source,
                        transferId = transferId,
                        awaitReceiverPayloadReady = payloadReadyDeferred,
                        awaitReceiverResult = resultChannel,
                        onProgress = onProgress,
                        controlState = controlState,
                        revalidateAuthorization = revalidateAuthorization,
                    ).map { true }
                    result.exceptionOrNull()?.let { error ->
                        if (
                            error is CancellationException &&
                            !currentCoroutineContext().isActive
                        ) {
                            throw error
                        }
                    }
                    result
                } finally {
                    withContext(NonCancellable) {
                        endOutgoingTransfer(session)
                    }
                }
            }
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                cancelFileStreamTransferQuietly(
                    session = session,
                    transferId = transferId,
                    reason = error.message ?: "上传任务已取消",
                    expectedControlState = controlState,
                )
            }
            throw error
        } finally {
            withContext(NonCancellable) {
                unregisterPendingFileStreamReady(controlState, readyDeferred)
                unregisterPendingFileStreamPayloadReady(controlState, payloadReadyDeferred)
                if (unregisterPendingFileStreamResult(controlState, resultChannel)) {
                    resultChannel.close()
                }
                unregisterFileStreamTransferControl(controlState)
            }
        }
    }
}
