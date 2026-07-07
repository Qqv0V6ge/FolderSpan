package app.filemanager.service.webrtc.signaling

import app.filemanager.service.webrtc.WebRtcRoomConnectionProbeClient
import app.filemanager.service.webrtc.models.WebRtcConfig
import app.filemanager.service.webrtc.models.buildWebRtcIceServers

enum class WebRtcSignalingTransport {
    WebSocket,
    Http
}

fun resolveWebRtcSignalingTransport(url: String): WebRtcSignalingTransport {
    val scheme = url.trim().substringBefore("://", "").lowercase()
    return when (scheme) {
        "http" -> WebRtcSignalingTransport.Http
        else -> WebRtcSignalingTransport.WebSocket
    }
}

fun isWebRtcHttpSignalingUrl(url: String): Boolean {
    return resolveWebRtcSignalingTransport(url) == WebRtcSignalingTransport.Http
}

fun isWebRtcConfigRoomIdValidForTransport(url: String, roomId: String): Boolean {
    val normalizedRoomId = roomId.trim()
    return normalizedRoomId.isNotBlank() && isValidRoomId(normalizedRoomId)
}

fun createWebRtcSignalingClient(
    url: String,
    headers: Map<String, String> = emptyMap(),
    httpRole: HttpWebRtcSignalingRole = HttpWebRtcSignalingRole.Browser
): WebRtcRoomConnectionProbeClient {
    return when (resolveWebRtcSignalingTransport(url)) {
        WebRtcSignalingTransport.Http -> HttpWebRtcSignalingClient(url, role = httpRole)
        WebRtcSignalingTransport.WebSocket -> WebRtcSignalingClient(url, headers)
    }
}

fun buildBrowserWebRtcConfig(baseUrl: String): WebRtcConfig {
    return WebRtcConfig(
        wssUrl = baseUrl.trim(),
        roomId = BROWSER_WEBRTC_ROOM_ID,
        iceServers = buildWebRtcIceServers(),
        unreliableMode = false
    )
}

fun buildBrowserWebRtcDeviceBaseUrl(host: String, port: Int): String {
    val normalizedHost = host.trim()
    if (normalizedHost.isBlank() || port <= 0) return ""
    return "http://${normalizedHost.hostForBrowserWebRtcUrl()}:$port"
}

fun isAllowedBrowserWebRtcSignalingBaseUrl(baseUrl: String): Boolean {
    val normalized = baseUrl.trim()
    if (normalized.isBlank()) return false
    val schemeSeparator = normalized.indexOf("://")
    if (schemeSeparator <= 0) return false
    return normalized.substring(0, schemeSeparator).equals("http", ignoreCase = true) &&
        normalized.length > schemeSeparator + 3
}

fun canEnableBrowserWebRtcSignaling(baseUrl: String, browserSecureContext: Boolean): Boolean =
    browserSecureContext && isAllowedBrowserWebRtcSignalingBaseUrl(baseUrl)

private fun String.hostForBrowserWebRtcUrl(): String {
    val normalized = trim().removePrefix("[").removeSuffix("]")
    return if (normalized.contains(":")) "[$normalized]" else normalized
}

const val BROWSER_WEBRTC_ROOM_ID = "browser-http"
