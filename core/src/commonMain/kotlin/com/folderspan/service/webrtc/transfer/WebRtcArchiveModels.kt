package com.folderspan.service.webrtc.transfer

import com.folderspan.service.http.archive.FolderSpanArchiveReadRequest
import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import com.folderspan.service.http.archive.FolderSpanArchiveWriteRequest
import com.folderspan.utils.ProtoBufCodec
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
enum class WebRtcArchiveFrameType {
    Chunk,
    Complete,
    Result,
    Cancel,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebRtcArchiveFrame(
    @ProtoNumber(1) val transferId: String,
    @ProtoNumber(2) val type: WebRtcArchiveFrameType,
    @ProtoNumber(3) val sequence: Int = 0,
    @ProtoNumber(4) val payload: ByteArray = ByteArray(0),
    @ProtoNumber(5) val errorMessage: String = "",
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class WebRtcArchiveReadOpen(
    @ProtoNumber(1) val transferId: String,
    @ProtoNumber(2) val request: FolderSpanArchiveReadRequest,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class WebRtcArchiveWriteOpen(
    @ProtoNumber(1) val transferId: String,
    @ProtoNumber(2) val request: FolderSpanArchiveWriteRequest,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class WebRtcArchiveTransferTrailer(
    @ProtoNumber(1) val result: FolderSpanArchiveTransferResult,
    @ProtoNumber(2) val errorMessage: String = "",
)

internal fun encodeWebRtcArchiveFrame(frame: WebRtcArchiveFrame): ByteArray = ProtoBufCodec.encode(frame)

internal fun decodeWebRtcArchiveFrame(bytes: ByteArray): WebRtcArchiveFrame = ProtoBufCodec.decode(bytes)

internal fun webRtcArchiveTransferKey(remoteId: String, transferId: String): String = "$remoteId::$transferId"

internal class WebRtcArchiveFrameSequence {
    var next: Int = 0
        private set

    fun acceptChunk(frame: WebRtcArchiveFrame) {
        require(frame.type == WebRtcArchiveFrameType.Chunk && frame.sequence == next) {
            "archive chunk sequence mismatch: ${frame.sequence}/$next"
        }
        next++
    }

    fun acceptTerminal(frame: WebRtcArchiveFrame, type: WebRtcArchiveFrameType) {
        require(frame.type == type && frame.sequence == next) {
            "archive terminal sequence mismatch: ${frame.type}:${frame.sequence}/$type:$next"
        }
    }
}
