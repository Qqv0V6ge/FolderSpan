package com.folderspan.service.webrtc

import com.folderspan.service.message.DEVICE_MESSAGE_MAX_CHUNK_BYTES
import com.folderspan.service.message.DeviceMessageBeginResult
import com.folderspan.service.message.DeviceMessageClient
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageMetadata
import com.folderspan.service.message.DeviceMessageReceipt
import com.folderspan.service.message.DeviceMessageTransferError
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

private const val WEB_RTC_DEVICE_MESSAGE_FRAME_OVERHEAD_BYTES = 512
private const val WEB_RTC_DEVICE_MESSAGE_ERROR_PREFIX = "DEVICE_MESSAGE:"

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcDeviceMessageBeginResponse(
    @ProtoNumber(1) val alreadyPersisted: Boolean = false,
    @ProtoNumber(2) val receipt: DeviceMessageReceipt? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcDeviceMessageBodyFrame(
    @ProtoNumber(1) val messageId: String,
    @ProtoNumber(2) val chunkIndex: Int,
    @ProtoNumber(3) val bodyChunk: ByteArray,
)

fun encodeWebRtcDeviceMessageBeginResponse(response: WebRtcDeviceMessageBeginResponse): ByteArray =
    ProtoBufCodec.encode(response)

fun decodeWebRtcDeviceMessageBeginResponse(bytes: ByteArray): WebRtcDeviceMessageBeginResponse =
    ProtoBufCodec.decode(bytes)

fun encodeWebRtcDeviceMessageBodyFrame(frame: WebRtcDeviceMessageBodyFrame): ByteArray =
    ProtoBufCodec.encode(frame)

fun decodeWebRtcDeviceMessageBodyFrame(bytes: ByteArray): WebRtcDeviceMessageBodyFrame =
    ProtoBufCodec.decode(bytes)

fun resolveWebRtcDeviceMessageChunkBytes(
    remoteChunkPayloadBytes: Int?,
    remoteFrameBytes: Int?,
): Int {
    val payloadLimit = remoteChunkPayloadBytes
        ?.coerceAtLeast(1)
        ?: DEVICE_MESSAGE_MAX_CHUNK_BYTES
    val framePayloadLimit = remoteFrameBytes
        ?.minus(WEB_RTC_DEVICE_MESSAGE_FRAME_OVERHEAD_BYTES)
        ?.coerceAtLeast(1)
        ?: DEVICE_MESSAGE_MAX_CHUNK_BYTES
    return minOf(DEVICE_MESSAGE_MAX_CHUNK_BYTES, payloadLimit, framePayloadLimit)
}

internal fun encodeWebRtcDeviceMessageError(error: Throwable): String {
    val transferError = (error as? DeviceMessageTransferException)?.error ?: return error.message.orEmpty()
    return "$WEB_RTC_DEVICE_MESSAGE_ERROR_PREFIX${transferError.name}"
}

internal fun decodeWebRtcDeviceMessageError(message: String): Throwable {
    if (!message.startsWith(WEB_RTC_DEVICE_MESSAGE_ERROR_PREFIX)) {
        return DeviceMessageTransferException(
            error = DeviceMessageTransferError.TransportFailure,
            cause = IllegalStateException(message),
        )
    }
    val name = message.removePrefix(WEB_RTC_DEVICE_MESSAGE_ERROR_PREFIX)
    val error = DeviceMessageTransferError.entries.firstOrNull { it.name == name }
        ?: DeviceMessageTransferError.TransportFailure
    return DeviceMessageTransferException(error)
}

internal class WebRtcDeviceMessageClient(
    override val endpointIdentity: DeviceMessageEndpointIdentity,
    private val chunkBytesProvider: () -> Int,
    private val beginMessage: suspend (DeviceMessageMetadata) -> Result<DeviceMessageBeginResult>,
    private val sendBodyFrame: suspend (WebRtcDeviceMessageBodyFrame) -> Boolean,
    private val commitMessage: suspend (String) -> Result<DeviceMessageReceipt>,
) : DeviceMessageClient {
    override val maxChunkBytes: Int
        get() = chunkBytesProvider().coerceIn(1, DEVICE_MESSAGE_MAX_CHUNK_BYTES)

    override suspend fun send(
        metadata: DeviceMessageMetadata,
        bodyChunks: Flow<ByteArray>,
    ): Result<DeviceMessageReceipt> = runCatching {
        when (val begin = beginMessage(metadata).getOrElse { failure ->
            throw mapWebRtcMessageFailure(failure, deliveryUncertain = false)
        }) {
            is DeviceMessageBeginResult.AlreadyPersisted -> return@runCatching begin.receipt
            DeviceMessageBeginResult.Ready -> Unit
        }

        var chunkIndex = 0
        bodyChunks.collect { chunk ->
            if (chunk.isEmpty() || chunk.size > maxChunkBytes) {
                throw DeviceMessageTransferException(DeviceMessageTransferError.ChunkTooLarge)
            }
            val sent = sendBodyFrame(
                WebRtcDeviceMessageBodyFrame(
                    messageId = metadata.messageId,
                    chunkIndex = chunkIndex,
                    bodyChunk = chunk,
                ),
            )
            if (!sent) {
                throw DeviceMessageTransferException(DeviceMessageTransferError.TransportFailure)
            }
            chunkIndex += 1
        }

        commitMessage(metadata.messageId).getOrElse { failure ->
            throw mapWebRtcMessageFailure(failure, deliveryUncertain = true)
        }
    }
}

private fun mapWebRtcMessageFailure(
    failure: Throwable,
    deliveryUncertain: Boolean,
): Throwable {
    if (failure is DeviceMessageTransferException) return failure
    return DeviceMessageTransferException(
        error = DeviceMessageTransferError.TransportFailure,
        deliveryUncertain = deliveryUncertain,
        cause = failure,
    )
}
