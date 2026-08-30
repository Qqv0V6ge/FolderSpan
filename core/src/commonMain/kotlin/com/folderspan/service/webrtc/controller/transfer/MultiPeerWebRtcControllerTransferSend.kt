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
import com.folderspan.service.webrtc.models.TransferDirection
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlEnvelope
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlType
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import strings.AppStrings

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
            _lastError.value = AppStrings.ui_no_target_device_selected
            return
        }
        val senderScope = sendScope ?: run {
            _lastError.value = AppStrings.ui_connection_not_ready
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
            _lastError.value = AppStrings.ui_no_target_device_selected
            return
        }
        val senderScope = sendScope ?: run {
            _lastError.value = AppStrings.ui_connection_not_ready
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
                    reason = error.message ?: AppStrings.webrtc_file_stream_control_timeout,
                )
                return Result.failure(error)
            }
            if (!ready.success) {
                return Result.failure(IllegalStateException(ready.errorMessage.ifBlank { AppStrings.ui_remote_rejected_file_reception }))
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
