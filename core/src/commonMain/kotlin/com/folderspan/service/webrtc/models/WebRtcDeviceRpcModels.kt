package com.folderspan.service.webrtc.models

import com.folderspan.service.data.CopyPathProgress
import com.folderspan.utils.ProtoBufCodec
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import strings.AppStrings

val DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE = AppStrings.ui_webrtc_copy_rpc_disabled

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
    ReorderBookmarks,
    BeginMessage,
    CommitMessage,
    ArchiveCapabilities,
    ArchiveRead,
    ArchiveWrite,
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
    return ProtoBufCodec.encode(envelope)
}

fun decodeWebRtcDeviceRpcEnvelope(bytes: ByteArray): WebRtcDeviceRpcEnvelope {
    return ProtoBufCodec.decode(bytes)
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcCopyProgressEnvelope(
    @ProtoNumber(1) val requestId: String,
    @ProtoNumber(2) val progress: CopyPathProgress,
)

fun encodeWebRtcCopyProgressEnvelope(envelope: WebRtcCopyProgressEnvelope): ByteArray {
    return ProtoBufCodec.encode(envelope)
}

fun decodeWebRtcCopyProgressEnvelope(bytes: ByteArray): WebRtcCopyProgressEnvelope {
    return ProtoBufCodec.decode(bytes)
}
