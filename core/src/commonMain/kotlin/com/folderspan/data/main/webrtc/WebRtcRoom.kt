package com.folderspan.data.main.webrtc

import com.folderspan.service.webrtc.models.WebRtcConfig
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WebRtcTurnCredentialGateway
import com.folderspan.service.webrtc.models.buildWebRtcIceServers
import com.folderspan.service.webrtc.models.withShortLivedTurnCredential
import com.folderspan.service.webrtc.signaling.isValidRoomId
import com.folderspan.service.webrtc.signaling.isSecureWebRtcSignalingUrl
import com.folderspan.service.webrtc.signaling.requireSecureWebRtcSignalingUrl

enum class WebRtcRoomSource(val label: String) {
    Other("其他"),
    Official("官方")
}

interface WebRtcOfficialGatewayProvider {
    fun websocketUrl(): String

    fun websocketHeaders(): Result<Map<String, String>>
}

object WebRtcOfficialGateway {
    var provider: WebRtcOfficialGatewayProvider = object : WebRtcOfficialGatewayProvider {
        override fun websocketUrl(): String = ""

        override fun websocketHeaders(): Result<Map<String, String>> =
            Result.failure(IllegalStateException("官方 WebRTC 网关未初始化。"))
    }

    fun websocketUrl(): String = provider.websocketUrl().trim()

    fun websocketHeaders(): Result<Map<String, String>> = provider.websocketHeaders()
}

data class WebRtcRoomInput(
    val name: String,
    val wssUrl: String,
    val roomId: String,
    val stunUrl: String,
    val turnUrl: String,
    val turnUsername: String,
    val turnPassword: String,
    val source: WebRtcRoomSource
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
            isSecureWebRtcSignalingUrl(normalized.wssUrl) &&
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
    val source: WebRtcRoomSource,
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
            turnPassword = turnPassword,
            source = source
        )
    }
}

fun WebRtcRoomInput.toWebRtcConfig(): WebRtcConfig {
    val normalized = normalized()
    val usesShortLivedTurnCredentials = normalized.source == WebRtcRoomSource.Official
    return WebRtcConfig(
        wssUrl = requireSecureWebRtcSignalingUrl(normalized.wssUrl),
        roomId = normalized.roomId,
        iceServers = buildWebRtcIceServers(
            stunUrl = normalized.stunUrl,
            turnUrl = normalized.turnUrl.takeUnless { usesShortLivedTurnCredentials }.orEmpty(),
            turnUsername = normalized.turnUsername.takeUnless { usesShortLivedTurnCredentials }.orEmpty(),
            turnPassword = normalized.turnPassword.takeUnless { usesShortLivedTurnCredentials }.orEmpty(),
        ),
        unreliableMode = false,
        turnCredentialScope = normalized.roomId.takeIf { usesShortLivedTurnCredentials },
    )
}

suspend fun WebRtcRoomInput.toWebRtcConfigResult(): Result<WebRtcConfig> {
    val normalized = normalized()
    if (!isSecureWebRtcSignalingUrl(normalized.wssUrl)) {
        return Result.failure(IllegalArgumentException("WebRTC 信令地址必须使用 wss://。"))
    }
    if (normalized.source != WebRtcRoomSource.Official) {
        return Result.success(normalized.toWebRtcConfig())
    }

    val officialUrl = WebRtcOfficialGateway.websocketUrl()
    if (!isSecureWebRtcSignalingUrl(officialUrl)) {
        return Result.failure(IllegalStateException("官方 WebRTC 网关地址必须使用 wss://。"))
    }

    val headers = WebRtcOfficialGateway.websocketHeaders().getOrElse { error ->
        return Result.failure(error)
    }
    return WebRtcTurnCredentialGateway.fetch(normalized.roomId).map { credential ->
        val config = normalized.copy(wssUrl = officialUrl).toWebRtcConfig()
        config.copy(
            headers = headers,
            iceServers = config.iceServers.withShortLivedTurnCredential(credential),
            turnCredentialExpiresAtEpochSeconds = credential.expiresAtEpochSeconds,
        )
    }
}

fun WebRtcRoomProfile.toWebRtcConfig(): WebRtcConfig {
    return toInput().toWebRtcConfig()
}

suspend fun WebRtcRoomProfile.toWebRtcConfigResult(): Result<WebRtcConfig> {
    return toInput().toWebRtcConfigResult()
}

fun WebRtcRoomProfile.matchesActiveConfig(config: WebRtcConfig?): Boolean {
    val roomConfig = toWebRtcConfig()
    return config != null &&
        roomConfig.wssUrl == config.wssUrl &&
        roomConfig.roomId == config.roomId &&
        (
            if (source == WebRtcRoomSource.Official) {
                config.turnCredentialScope == roomId
            } else {
                roomConfig.iceServers == config.iceServers
            }
        ) &&
        roomConfig.unreliableMode == config.unreliableMode
}

fun WebRtcConnectionStatus.isBusy(): Boolean {
    return this == WebRtcConnectionStatus.Connecting || this == WebRtcConnectionStatus.Connected
}
