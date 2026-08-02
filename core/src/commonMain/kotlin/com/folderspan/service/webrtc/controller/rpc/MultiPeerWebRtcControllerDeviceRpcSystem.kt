package com.folderspan.service.webrtc.controller.rpc

import com.folderspan.exception.DeviceCopyUnsupportedException
import com.folderspan.security.secureRandomToken
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.*
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.controller.core.WebRtcCopyProgressRequestKey
import com.folderspan.service.webrtc.models.DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndUpdate

private val copyProgressProcessNonce = secureRandomToken(16)

@OptIn(ExperimentalAtomicApi::class)
private val copyProgressOperationSequence = AtomicLong(0L)

@OptIn(ExperimentalAtomicApi::class)
private fun nextCopyProgressOperationNonce(): String {
    val sequence = copyProgressOperationSequence.fetchAndUpdate { current ->
        if (current == Long.MAX_VALUE) current else current + 1L
    }
    check(sequence != Long.MAX_VALUE) {
        "复制进度 operation nonce 序列已耗尽"
    }
    return "copy:$copyProgressProcessNonce:${sequence.toString(16)}"
}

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
        val copyRequestId = nextCopyProgressOperationNonce()
        val accessToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = currentPeerSession(remoteId)
            ?.takeIf { candidate ->
                candidate.isConnected() &&
                    isCurrentPeerAccessTokenOwner(candidate, accessToken.owner)
            }
            ?: return Result.failure(IllegalStateException("目标设备会话或授权已替换"))
        val progressChannel = Channel<CopyPathProgress>(capacity = Channel.CONFLATED)
        val progressKey: WebRtcCopyProgressRequestKey =
            registerPendingCopyProgressRequest(
                session = session,
                requestId = copyRequestId,
                channel = progressChannel,
                owner = accessToken.owner,
            ) ?: run {
                progressChannel.close()
                return Result.failure(
                    IllegalStateException("复制进度请求已存在或目标设备会话已替换")
                )
            }

        return try {
            val startResult = mapDeviceCopyRpcUnsupportedResult(
                requestBooleanDeviceRpcForOwner(
                    session = session,
                    accessToken = accessToken,
                    method = WebRtcDeviceRpcMethod.CopyPath,
                    requestPayload = ProtoBuf.encodeToByteArray(
                        if (request.requestId.isBlank()) {
                            request.copy(requestId = copyRequestId)
                        } else {
                            request
                        }
                    ),
                    copyProgressRequestId = copyRequestId,
                )
            )
            if (startResult.isFailure || !startResult.getOrDefault(false)) {
                return startResult
            }

            while (true) {
                val progress = progressChannel.receive()
                if (!isCurrentPeerAccessTokenOwner(session, accessToken.owner)) {
                    return Result.failure(
                        IllegalStateException("目标设备会话或授权已替换")
                    )
                }
                onProgress?.invoke(progress)
                if (!isCurrentPeerAccessTokenOwner(session, accessToken.owner)) {
                    return Result.failure(
                        IllegalStateException("目标设备会话或授权已替换")
                    )
                }
                if (progress.done) {
                    if (!isCurrentPeerAccessTokenOwner(session, accessToken.owner)) {
                        return Result.failure(
                            IllegalStateException("目标设备会话或授权已替换")
                        )
                    }
                    if (!progress.success) {
                        return Result.failure(Exception(progress.message.ifBlank { "复制失败" }))
                    }
                    return Result.success(true)
                }
            }
            Result.failure(IllegalStateException("复制进度中断"))
        } catch (error: Throwable) {
            Result.failure<Boolean>(error)
        } finally {
            unregisterPendingCopyProgressRequest(progressKey, progressChannel)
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
