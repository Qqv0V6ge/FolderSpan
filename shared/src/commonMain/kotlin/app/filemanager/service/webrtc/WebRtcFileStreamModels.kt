package app.filemanager.service.webrtc

import app.filemanager.utils.CryptoProtoBuf
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal enum class WebRtcFileStreamControlType {
    PrepareReceive,
    PrepareReceiveResult,
    RequestSend,
    RequestSendResult,
    PayloadReady,
    TransferResult,
    PayloadComplete,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class WebRtcFileStreamControlEnvelope(
    @ProtoNumber(1) val type: WebRtcFileStreamControlType,
    @ProtoNumber(2) val transferId: String,
    @ProtoNumber(3) val authToken: String = "",
    @ProtoNumber(4) val path: String = "",
    @ProtoNumber(5) val name: String = "",
    @ProtoNumber(6) val fileSize: Long = -1L,
    @ProtoNumber(7) val mimeType: String = "",
    @ProtoNumber(8) val success: Boolean = false,
    @ProtoNumber(9) val errorMessage: String = "",
    @ProtoNumber(10) val missingRanges: List<WebRtcFileStreamMissingRange> = emptyList(),
)

internal fun encodeWebRtcFileStreamControlEnvelope(
    envelope: WebRtcFileStreamControlEnvelope,
): ByteArray {
    return CryptoProtoBuf.encode(envelope)
}

internal fun decodeWebRtcFileStreamControlEnvelope(bytes: ByteArray): WebRtcFileStreamControlEnvelope {
    return CryptoProtoBuf.decode(bytes)
}
