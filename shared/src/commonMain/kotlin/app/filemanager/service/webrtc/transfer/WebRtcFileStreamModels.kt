package app.filemanager.service.webrtc.transfer

import app.filemanager.utils.ProtoBufCodec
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
    PauseTransfer,
    PauseTransferResult,
    ResumeTransfer,
    ResumeTransferResult,
    CancelTransfer,
    CancelTransferResult,
}

internal enum class WebRtcFileStreamTransferControlAction {
    Pause,
    Resume,
    Cancel,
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
    return ProtoBufCodec.encode(envelope)
}

internal fun decodeWebRtcFileStreamControlEnvelope(bytes: ByteArray): WebRtcFileStreamControlEnvelope {
    return ProtoBufCodec.decode(bytes)
}

internal fun WebRtcFileStreamTransferControlAction.toControlType(): WebRtcFileStreamControlType {
    return when (this) {
        WebRtcFileStreamTransferControlAction.Pause -> WebRtcFileStreamControlType.PauseTransfer
        WebRtcFileStreamTransferControlAction.Resume -> WebRtcFileStreamControlType.ResumeTransfer
        WebRtcFileStreamTransferControlAction.Cancel -> WebRtcFileStreamControlType.CancelTransfer
    }
}

internal fun WebRtcFileStreamControlType.isTransferControlCommand(): Boolean {
    return when (this) {
        WebRtcFileStreamControlType.PauseTransfer,
        WebRtcFileStreamControlType.ResumeTransfer,
        WebRtcFileStreamControlType.CancelTransfer -> true
        else -> false
    }
}

internal fun WebRtcFileStreamControlType.isTransferControlResult(): Boolean {
    return when (this) {
        WebRtcFileStreamControlType.PauseTransferResult,
        WebRtcFileStreamControlType.ResumeTransferResult,
        WebRtcFileStreamControlType.CancelTransferResult -> true
        else -> false
    }
}

internal fun WebRtcFileStreamControlType.resultTypeForControl(): WebRtcFileStreamControlType? {
    return when (this) {
        WebRtcFileStreamControlType.PauseTransfer -> WebRtcFileStreamControlType.PauseTransferResult
        WebRtcFileStreamControlType.ResumeTransfer -> WebRtcFileStreamControlType.ResumeTransferResult
        WebRtcFileStreamControlType.CancelTransfer -> WebRtcFileStreamControlType.CancelTransferResult
        else -> null
    }
}

internal fun buildWebRtcFileStreamControlResultKey(
    transferId: String,
    type: WebRtcFileStreamControlType,
): String {
    return "$transferId:${type.name}"
}
