package app.filemanager.service.webrtc

enum class WebRtcSignalingTransport {
    WebSocket,
    Http
}

fun resolveWebRtcSignalingTransport(url: String): WebRtcSignalingTransport {
    val scheme = url.trim().substringBefore("://", "").lowercase()
    return when (scheme) {
        "http", "https" -> WebRtcSignalingTransport.Http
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
    httpRole: HttpWebRtcSignalingRole = HttpWebRtcSignalingRole.Browser
): WebRtcRoomConnectionProbeClient {
    return when (resolveWebRtcSignalingTransport(url)) {
        WebRtcSignalingTransport.Http -> HttpWebRtcSignalingClient(url, role = httpRole)
        WebRtcSignalingTransport.WebSocket -> WebRtcSignalingClient(url)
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

const val BROWSER_WEBRTC_ROOM_ID = "browser-http"
