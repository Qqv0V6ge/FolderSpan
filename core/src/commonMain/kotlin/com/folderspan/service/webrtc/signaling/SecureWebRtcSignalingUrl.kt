package com.folderspan.service.webrtc.signaling

import io.ktor.http.URLProtocol
import io.ktor.http.Url

fun isSecureWebRtcSignalingUrl(value: String): Boolean {
    val normalized = value.trim()
    if (normalized.isEmpty()) return false
    return runCatching {
        val url = Url(normalized)
        url.protocol == URLProtocol.WSS && url.host.isNotBlank()
    }.getOrDefault(false)
}

fun requireSecureWebRtcSignalingUrl(value: String): String {
    val normalized = value.trim()
    require(isSecureWebRtcSignalingUrl(normalized)) {
        "WebRTC 信令地址必须使用 wss://。"
    }
    return normalized
}
