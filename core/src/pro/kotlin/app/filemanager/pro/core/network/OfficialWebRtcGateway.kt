package app.filemanager.pro.core.network

import app.filemanager.data.main.webrtc.WebRtcOfficialGateway
import app.filemanager.data.main.webrtc.WebRtcOfficialGatewayProvider
import app.filemanager.pro.core.common.normalizeAccessToken
import app.filemanager.pro.core.datastore.SessionManager
import io.ktor.http.*

private const val OFFICIAL_WEBRTC_WEBSOCKET_PATH = "/api/v1/webrtc/ws"
private const val PRO_API_DEVICE_ID_HEADER = "X-Device-ID"

fun installProWebRtcOfficialGatewayProvider() {
    WebRtcOfficialGateway.provider = ProWebRtcOfficialGatewayProvider
}

internal fun officialWebRtcWebSocketUrl(
    gatewayBaseUrl: String = runtimeGatewayBaseUrl()
): String {
    val trimmed = gatewayBaseUrl.trim().trimEnd('/')
    val websocketBase = when {
        trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substringAfter("://")
        trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substringAfter("://")
        else -> trimmed
    }
    return websocketBase + OFFICIAL_WEBRTC_WEBSOCKET_PATH
}

internal fun officialWebRtcWebSocketHeaders(
    token: String?,
    deviceId: String = runtimeDeviceIdentity().key,
    requestSigningConfig: RequestSigningConfig = RequestSigningConfig(),
): Result<Map<String, String>> {
    val normalizedToken = normalizeAccessToken(token) ?: token.orEmpty().trim()
    if (normalizedToken.isBlank()) {
        return Result.failure(IllegalStateException("请先登录后再连接官方 WebRTC 房间。"))
    }
    val normalizedDeviceId = deviceId.trim()
    if (normalizedDeviceId.isBlank()) {
        return Result.failure(IllegalStateException("当前设备 ID 为空，无法连接官方 WebRTC 房间。"))
    }

    val timestamp = requestSigningConfig.timestampProvider()
    val nonce = requestSigningConfig.nonceProvider()
    val signed = RequestSigner.sign(
        method = "GET",
        path = OFFICIAL_WEBRTC_WEBSOCKET_PATH,
        query = emptyList(),
        body = ByteArray(0),
        timestamp = timestamp,
        nonce = nonce,
        secret = requestSigningConfig.secret,
    )

    return Result.success(
        linkedMapOf(
            HttpHeaders.Authorization to "Bearer $normalizedToken",
            PRO_API_DEVICE_ID_HEADER to normalizedDeviceId,
            PRO_API_APP_KEY_HEADER to requestSigningConfig.appKey,
            PRO_API_TIMESTAMP_HEADER to timestamp,
            PRO_API_NONCE_HEADER to nonce,
            PRO_API_SIGNATURE_HEADER to signed.signature,
        )
    )
}

private object ProWebRtcOfficialGatewayProvider : WebRtcOfficialGatewayProvider {
    override fun websocketUrl(): String = officialWebRtcWebSocketUrl()

    override fun websocketHeaders(): Result<Map<String, String>> =
        officialWebRtcWebSocketHeaders(
            token = SessionManager.currentToken(),
            deviceId = runtimeDeviceIdentity().key,
        )
}
