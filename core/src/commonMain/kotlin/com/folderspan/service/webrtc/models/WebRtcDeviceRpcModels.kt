package com.folderspan.service.webrtc.models

import com.folderspan.service.data.CopyPathProgress
import com.folderspan.utils.ProtoBufCodec
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

const val DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE = "当前设备未启用复制 RPC"
const val WEB_RTC_MAX_PEER_ACCESS_TOKEN_BYTES = 4096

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
    RenameFiles,
    CreateFolders,
    CreateFiles,
    DeleteFiles,
    WriteBytes,
    ReadBytes,
    GetFileByPath,
    GetFileByPathAndName,
    GetFileInfoByPath,
    GetFileInfoByPathAndName,
    ReadFileLines,
    AppendToFile,
    CopyPath,
    ControlCopy,
    GetTheme,
    AccessToken,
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
    @ProtoNumber(7) val copyProgressOwner: WebRtcCopyProgressOwner? = null,
    @ProtoNumber(8) val copyProgressRequestId: String = "",
)

fun encodeWebRtcDeviceRpcEnvelope(envelope: WebRtcDeviceRpcEnvelope): ByteArray {
    return ProtoBufCodec.encode(envelope)
}

fun decodeWebRtcDeviceRpcEnvelope(bytes: ByteArray): WebRtcDeviceRpcEnvelope {
    return ProtoBufCodec.decode(bytes)
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcCopyProgressOwner(
    @ProtoNumber(1) val sessionInstanceId: String,
    @ProtoNumber(2) val generation: Int,
    @ProtoNumber(3) val authorizationEpoch: Long,
    @ProtoNumber(4) val contextEpoch: Long,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcCopyProgressEnvelope(
    @ProtoNumber(1) val requestId: String,
    @ProtoNumber(2) val progress: CopyPathProgress,
    @ProtoNumber(3) val owner: WebRtcCopyProgressOwner,
)

fun encodeWebRtcCopyProgressEnvelope(envelope: WebRtcCopyProgressEnvelope): ByteArray {
    return ProtoBufCodec.encode(envelope)
}

fun decodeWebRtcCopyProgressEnvelope(bytes: ByteArray): WebRtcCopyProgressEnvelope {
    return ProtoBufCodec.decode(bytes)
}
