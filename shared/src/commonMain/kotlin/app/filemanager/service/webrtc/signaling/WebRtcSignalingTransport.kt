package app.filemanager.service.webrtc

import io.ktor.http.Url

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

fun buildBrowserWebRtcCertificateTrustUrl(baseUrl: String): String {
    val normalized = baseUrl.trim().trimEnd('/')
    if (normalized.isBlank()) return ""
    return "$normalized/api/webrtc/signaling/trust"
}

fun buildBrowserWebRtcDeviceBaseUrl(host: String, port: Int, browserPageProtocol: String = ""): String {
    val normalizedHost = host.trim()
    if (normalizedHost.isBlank() || port <= 0) return ""
    val scheme = resolveBrowserWebRtcDeviceScheme(normalizedHost, browserPageProtocol)
    return "$scheme://${normalizedHost.hostForBrowserWebRtcUrl()}:$port"
}

fun shouldOpenBrowserWebRtcCertificateTrustPage(
    baseUrl: String,
    openedBaseUrls: Set<String>,
): Boolean {
    val normalized = baseUrl.trim().trimEnd('/')
    if (normalized.isBlank() || normalized in openedBaseUrls) return false
    val parsed = runCatching { Url(normalized) }.getOrNull() ?: return false
    return parsed.protocol.name.equals("https", ignoreCase = true)
}

fun shouldRememberBrowserWebRtcCertificateTrust(baseUrl: String): Boolean {
    val normalized = baseUrl.trim().trimEnd('/')
    if (normalized.isBlank()) return false
    val parsed = runCatching { Url(normalized) }.getOrNull() ?: return false
    return parsed.protocol.name.equals("https", ignoreCase = true)
}

fun isAllowedBrowserWebRtcSignalingBaseUrl(baseUrl: String): Boolean {
    val normalized = baseUrl.trim()
    if (normalized.isBlank()) return false
    val parsed = runCatching { Url(normalized) }.getOrNull() ?: return false
    val protocol = parsed.protocol.name.lowercase()
    return protocol == "http" || protocol == "https"
}

fun canEnableBrowserWebRtcSignaling(baseUrl: String, browserSecureContext: Boolean): Boolean =
    browserSecureContext && isAllowedBrowserWebRtcSignalingBaseUrl(baseUrl)

private fun String.hostForBrowserWebRtcUrl(): String {
    val normalized = trim().removePrefix("[").removeSuffix("]")
    return if (normalized.contains(":")) "[$normalized]" else normalized
}

private fun resolveBrowserWebRtcDeviceScheme(host: String, browserPageProtocol: String): String {
    val pageProtocol = browserPageProtocol.trim().lowercase()
    return if (pageProtocol == "https:" && !host.isLocalBrowserWebRtcHost()) "https" else "http"
}

private fun String.isLocalBrowserWebRtcHost(): Boolean {
    val normalized = trim().trim('[', ']').lowercase()
    return normalized == "localhost" ||
        normalized == "127.0.0.1" ||
        normalized == "::1" ||
        normalized.endsWith(".localhost")
}

const val BROWSER_WEBRTC_ROOM_ID = "browser-http"
