package app.filemanager.service.webrtc.controller.transfer

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.randomString
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.webrtc.controller.MultiPeerWebRtcControllerConnection
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import app.filemanager.service.webrtc.models.TransferDirection
import app.filemanager.service.webrtc.transfer.WebRtcFileStreamControlEnvelope
import app.filemanager.service.webrtc.transfer.WebRtcFileStreamControlType
import app.filemanager.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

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
            direction = TransferDirection.Send,
            localSendsPayload = true,
        )
        val readyDeferred = registerPendingFileStreamReady(transferId)
        val payloadReadyDeferred = registerPendingFileStreamPayloadReady(transferId)
        val resultChannel = registerPendingFileStreamResult(transferId)

        return try {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceive,
                    transferId = transferId,
                    authToken = authToken,
                    path = destPath,
                    name = source.name,
                    fileSize = source.size,
                    mimeType = source.mineType
                )
            )
            val ready = awaitFileStreamDeferredResult(
                deferred = readyDeferred,
                timeoutMs = fileStreamPrepareTimeoutMs,
                controlState = controlState,
                suspendTimeoutWhilePaused = true,
            ).getOrElse { error ->
                cancelFileStreamTransferQuietly(
                    session = session,
                    transferId = transferId,
                    reason = error.message ?: "等待文件流控制超时",
                )
                return Result.failure(error)
            }
            if (!ready.success) {
                return Result.failure(IllegalStateException(ready.errorMessage.ifBlank { "远端拒绝接收文件" }))
            }
            session.sendSemaphore.withPermit {
                beginOutgoingTransfer(session)
                try {
                    sendPreparedFile(
                        session = session,
                        file = source,
                        transferId = transferId,
                        awaitReceiverPayloadReady = payloadReadyDeferred,
                        awaitReceiverResult = resultChannel,
                        onProgress = onProgress,
                        controlState = controlState,
                    ).map { true }
                } finally {
                    endOutgoingTransfer(session)
                }
            }
        } finally {
            pendingFileStreamReadyMutex.withLock {
                pendingFileStreamReady.remove(transferId)
            }
            pendingFileStreamPayloadReadyMutex.withLock {
                pendingFileStreamPayloadReady.remove(transferId)
            }
            pendingFileStreamResultMutex.withLock {
                pendingFileStreamResults.remove(transferId)
            }?.close()
            unregisterFileStreamTransferControl(transferId)
        }
    }
}
