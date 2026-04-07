package app.filemanager.service.webrtc

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.randomString
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

abstract class MultiPeerWebRtcControllerTransferReceive(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
) : MultiPeerWebRtcControllerTransferSend(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
) {
    suspend fun downloadPeerFileToLocal(
        remoteId: String,
        source: FileSimpleInfo,
        destPath: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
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
        val transferId = 12.randomString(includeSpecial = false)
        val readyDeferred = registerPendingFileStreamReady(transferId)
        val localResult = CompletableDeferred<Result<Boolean>>()
        val target = prepareIncomingFileTarget(
            finalPath = destPath,
            totalBytes = source.size,
            transferId = transferId,
            onProgress = onProgress,
            localResult = localResult,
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
            val ready = withTimeout(fileStreamPrepareTimeoutMs) { readyDeferred.await() }
            if (!ready.success) {
                cleanupIncomingFileTarget(target)
                session.receiveMutex.withLock {
                    session.pendingIncomingFileTargets.remove(transferId)
                }
                return Result.failure(IllegalStateException(ready.errorMessage.ifBlank { "远端拒绝发送文件" }))
            }
            val downloadTimeoutMs = if (session.isRelayConnection && source.size > 0) {
                val conservativeSpeedBps = 256L * 1024L
                val estimatedSec = source.size.toDouble() / conservativeSpeedBps
                (estimatedSec * 3.0 * 1000).toLong().coerceIn(fileStreamResultTimeoutMs, 600_000L)
            } else {
                fileStreamResultTimeoutMs
            }
            withTimeout(downloadTimeoutMs) {
                localResult.await()
            }
        } finally {
            pendingFileStreamReadyMutex.withLock {
                pendingFileStreamReady.remove(transferId)
            }
        }
    }
}
