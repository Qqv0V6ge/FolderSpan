package app.filemanager.pro.data.remote.dto

import app.filemanager.data.main.webrtc.WebRtcRoomSource
import kotlinx.serialization.Serializable

@Serializable
data class WebRtcConfigRequest(
    val name: String,
    val wssUrl: String,
    val roomId: String,
    val stunUrl: String? = null,
    val turnUrl: String? = null,
    val turnUsername: String? = null,
    val turnPassword: String? = null,
    val source: WebRtcRoomSource,
    val pinned: Boolean? = null,
    val sortOrder: Long? = null,
)

data class WebRtcConfigQuery(
    val page: Int? = null,
    val pageSize: Int? = null,
)
