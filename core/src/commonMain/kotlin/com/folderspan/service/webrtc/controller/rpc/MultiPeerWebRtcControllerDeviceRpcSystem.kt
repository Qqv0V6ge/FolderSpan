package com.folderspan.service.webrtc.controller.rpc

import com.folderspan.exception.DeviceCopyUnsupportedException
import com.folderspan.extensions.randomString
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.*
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.models.DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import strings.AppStrings

@OptIn(ExperimentalSerializationApi::class)
abstract class MultiPeerWebRtcControllerDeviceRpcSystem(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerDeviceRpcBookmark(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    suspend fun copyPeerPath(
        remoteId: String,
        request: CopyPathRequest,
        onProgress: (suspend (CopyPathProgress) -> Unit)? = null,
    ): Result<Boolean> {
        val copyRequestId = request.requestId.ifBlank { "copy:${12.randomString(includeSpecial = false)}" }
        val progressChannel = Channel<CopyPathProgress>(capacity = Channel.BUFFERED)
        pendingCopyProgressMutex.withLock {
            pendingCopyProgressChannels[copyRequestId] = progressChannel
        }

        return try {
            val startResult = mapDeviceCopyRpcUnsupportedResult(
                requestBooleanDeviceRpc(
                    remoteId = remoteId,
                    method = WebRtcDeviceRpcMethod.CopyPath,
                    requestPayload = ProtoBuf.encodeToByteArray(request.copy(requestId = copyRequestId)),
                )
            )
            if (startResult.isFailure || !startResult.getOrDefault(false)) {
                return startResult
            }

            while (true) {
                val progress = progressChannel.receive()
                onProgress?.invoke(progress)
                if (progress.done) {
                    if (!progress.success) {
                        return Result.failure(Exception(progress.message.ifBlank { AppStrings.ui_copy_failed }))
                    }
                    return Result.success(true)
                }
            }
            Result.failure(IllegalStateException(AppStrings.ui_copy_progress_interruption))
        } catch (error: Throwable) {
            Result.failure<Boolean>(error)
        } finally {
            pendingCopyProgressMutex.withLock {
                pendingCopyProgressChannels.remove(copyRequestId)
            }
            progressChannel.close()
        }
    }

    suspend fun controlPeerCopy(remoteId: String, request: CopyPathControlRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ControlCopy,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun getPeerTheme(remoteId: String, isDark: Boolean): Result<DeviceThemeResponse> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetTheme,
            requestPayload = ProtoBuf.encodeToByteArray(DeviceThemeRequest(isDark)),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<DeviceThemeResponse>(envelope.payload))
            }
        }
    }
}

internal fun mapDeviceCopyRpcUnsupportedResult(result: Result<Boolean>): Result<Boolean> {
    val error = result.exceptionOrNull() ?: return result
    return if (error.message == DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE) {
        Result.failure(DeviceCopyUnsupportedException(DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE))
    } else {
        result
    }
}
