package app.filemanager.data.main.webrtc

import app.filemanager.service.webrtc.models.WebRtcConfig
import app.filemanager.service.webrtc.models.WebRtcConnectionStatus
import app.filemanager.service.webrtc.models.buildWebRtcIceServers
import app.filemanager.service.webrtc.signaling.isValidRoomId

data class WebRtcRoomInput(
    val name: String,
    val wssUrl: String,
    val roomId: String,
    val stunUrl: String,
    val turnUrl: String,
    val turnUsername: String,
    val turnPassword: String
) {
    fun normalized(): WebRtcRoomInput {
        return copy(
            name = name.trim(),
            wssUrl = wssUrl.trim(),
            roomId = roomId.trim(),
            stunUrl = stunUrl.trim(),
            turnUrl = turnUrl.trim(),
            turnUsername = turnUsername.trim(),
            turnPassword = turnPassword
        )
    }

    fun canSave(): Boolean {
        val normalized = normalized()
        return normalized.name.isNotBlank() &&
            normalized.wssUrl.isNotBlank() &&
            normalized.roomId.isNotBlank() &&
            isValidRoomId(normalized.roomId)
    }
}

data class WebRtcRoomProfile(
    val id: Long,
    val name: String,
    val wssUrl: String,
    val roomId: String,
    val stunUrl: String,
    val turnUrl: String,
    val turnUsername: String,
    val turnPassword: String,
    val pinned: Boolean,
    val sortOrder: Long,
    val createdAt: Long,
    val updatedAt: Long
) {
    val roomIdValid: Boolean
        get() = isValidRoomId(roomId)

    fun toInput(): WebRtcRoomInput {
        return WebRtcRoomInput(
            name = name,
            wssUrl = wssUrl,
            roomId = roomId,
            stunUrl = stunUrl,
            turnUrl = turnUrl,
            turnUsername = turnUsername,
            turnPassword = turnPassword
        )
    }
}

fun WebRtcRoomInput.toWebRtcConfig(): WebRtcConfig {
    val normalized = normalized()
    return WebRtcConfig(
        wssUrl = normalized.wssUrl,
        roomId = normalized.roomId,
        iceServers = buildWebRtcIceServers(
            stunUrl = normalized.stunUrl,
            turnUrl = normalized.turnUrl,
            turnUsername = normalized.turnUsername,
            turnPassword = normalized.turnPassword
        ),
        unreliableMode = false
    )
}

fun WebRtcRoomProfile.toWebRtcConfig(): WebRtcConfig {
    return toInput().toWebRtcConfig()
}

fun WebRtcRoomProfile.matchesActiveConfig(config: WebRtcConfig?): Boolean {
    return config != null && toWebRtcConfig() == config
}

fun WebRtcConnectionStatus.isBusy(): Boolean {
    return this == WebRtcConnectionStatus.Connecting || this == WebRtcConnectionStatus.Connected
}
