package app.filemanager.service.webrtc

import app.filemanager.utils.CryptoProtoBuf
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
enum class WebRtcPathRpcMethod {
    RootPaths,
    List,
    Exists,
    CreateDirectory,
    DeleteDirectory,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcPathRpcEnvelope(
    @ProtoNumber(1) val requestId: String,
    @ProtoNumber(2) val method: WebRtcPathRpcMethod,
    @ProtoNumber(3) val isResponse: Boolean = false,
    @ProtoNumber(4) val authToken: String = "",
    @ProtoNumber(5) val payload: ByteArray = byteArrayOf(),
    @ProtoNumber(6) val errorMessage: String = "",
)

fun encodeWebRtcPathRpcEnvelope(envelope: WebRtcPathRpcEnvelope): ByteArray {
    return CryptoProtoBuf.encode(envelope)
}

fun decodeWebRtcPathRpcEnvelope(bytes: ByteArray): WebRtcPathRpcEnvelope {
    return CryptoProtoBuf.decode(bytes)
}
