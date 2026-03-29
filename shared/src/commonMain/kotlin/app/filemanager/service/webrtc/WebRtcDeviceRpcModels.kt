package app.filemanager.service.webrtc

import app.filemanager.utils.CryptoProtoBuf
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
enum class WebRtcDeviceRpcMethod {
    RootPaths,
    List,
    Exists,
    CreateDirectory,
    DeleteDirectory,
    GetBookmarks,
    CreateBookmark,
    UpdateBookmark,
    DeleteBookmark,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcDeviceRpcEnvelope(
    @ProtoNumber(1) val requestId: String,
    @ProtoNumber(2) val method: WebRtcDeviceRpcMethod,
    @ProtoNumber(3) val isResponse: Boolean = false,
    @ProtoNumber(4) val authToken: String = "",
    @ProtoNumber(5) val payload: ByteArray = byteArrayOf(),
    @ProtoNumber(6) val errorMessage: String = "",
)

fun encodeWebRtcDeviceRpcEnvelope(envelope: WebRtcDeviceRpcEnvelope): ByteArray {
    return CryptoProtoBuf.encode(envelope)
}

fun decodeWebRtcDeviceRpcEnvelope(bytes: ByteArray): WebRtcDeviceRpcEnvelope {
    return CryptoProtoBuf.decode(bytes)
}
