package com.folderspan.pro.core.network

import com.folderspan.data.main.webrtc.WebRtcOfficialGateway
import com.folderspan.data.main.webrtc.WebRtcOfficialGatewayProvider
import com.folderspan.pro.core.common.apiCode
import com.folderspan.pro.core.common.apiDataOrSelf
import com.folderspan.pro.core.common.apiMessage
import com.folderspan.pro.core.common.normalizeAccessToken
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.data.mapper.longValue
import com.folderspan.pro.data.mapper.stringValue
import com.folderspan.service.network.readSecurityBoundedText
import com.folderspan.service.webrtc.models.DEFAULT_WEBRTC_TURN_CREDENTIAL_TTL_SECONDS
import com.folderspan.service.webrtc.models.WebRtcTurnCredential
import com.folderspan.service.webrtc.models.WebRtcTurnCredentialGateway
import com.folderspan.service.webrtc.models.WebRtcTurnCredentialProvider
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import strings.AppStrings

private const val OFFICIAL_WEBRTC_WEBSOCKET_PATH = "/api/v1/webrtc/ws"
private const val OFFICIAL_WEBRTC_TURN_CREDENTIAL_PATH = "/api/v1/webrtc/turn-credentials"
private const val PRO_API_DEVICE_ID_HEADER = "X-Device-ID"
private const val MAX_TURN_CREDENTIAL_RESPONSE_BYTES = 64L * 1024L
private const val TURN_CREDENTIAL_REQUEST_TIMEOUT_MS = 8_000L

fun installProWebRtcOfficialGatewayProvider() {
    WebRtcOfficialGateway.provider = ProWebRtcOfficialGatewayProvider
    WebRtcTurnCredentialGateway.provider = ProWebRtcOfficialGatewayProvider
}

@Serializable
private data class OfficialTurnCredentialRequest(
    val roomId: String,
    val ttlSeconds: Long = DEFAULT_WEBRTC_TURN_CREDENTIAL_TTL_SECONDS,
)

private val officialTurnCredentialClient: HttpClient by lazy {
    HttpClient {
        installCommonConfig()
        install(HttpTimeout) {
            requestTimeoutMillis = TURN_CREDENTIAL_REQUEST_TIMEOUT_MS
            connectTimeoutMillis = TURN_CREDENTIAL_REQUEST_TIMEOUT_MS
            socketTimeoutMillis = TURN_CREDENTIAL_REQUEST_TIMEOUT_MS
        }
    }
}

internal fun officialWebRtcWebSocketUrl(
    gatewayBaseUrl: String = runtimeGatewayBaseUrl()
): String {
    val secureGatewayBase = requireSecureGatewayBaseUrl(gatewayBaseUrl)
    val websocketBase = "wss://" + secureGatewayBase.substringAfter("://")
    return websocketBase + OFFICIAL_WEBRTC_WEBSOCKET_PATH
}

internal fun officialWebRtcWebSocketHeaders(
    token: String?,
    deviceId: String = runtimeDeviceIdentity().key,
    requestSigningConfig: RequestSigningConfig = RequestSigningConfig(),
): Result<Map<String, String>> {
    val normalizedToken = normalizeAccessToken(token) ?: token.orEmpty().trim()
    if (normalizedToken.isBlank()) {
        return Result.failure(IllegalStateException(AppStrings.ui_log_in_before_connecting_official_webrtc_room))
    }
    val normalizedDeviceId = deviceId.trim()
    if (normalizedDeviceId.isBlank()) {
        return Result.failure(IllegalStateException(AppStrings.ui_device_id_required_for_official_webrtc_room))
    }

    val headers = linkedMapOf(
        HttpHeaders.Authorization to "Bearer $normalizedToken",
        PRO_API_DEVICE_ID_HEADER to normalizedDeviceId,
        PRO_API_APP_KEY_HEADER to requestSigningConfig.appKey,
    )
    requestSigningConfig.secret
        ?.trim()
        ?.takeIf { secret -> secret.isNotEmpty() }
        ?.let { signingSecret ->
            val timestamp = requestSigningConfig.timestampProvider()
            val nonce = requestSigningConfig.nonceProvider()
            val signed = RequestSigner.sign(
                method = "GET",
                path = OFFICIAL_WEBRTC_WEBSOCKET_PATH,
                query = emptyList(),
                body = ByteArray(0),
                timestamp = timestamp,
                nonce = nonce,
                secret = signingSecret,
            )
            headers[PRO_API_TIMESTAMP_HEADER] = timestamp
            headers[PRO_API_NONCE_HEADER] = nonce
            headers[PRO_API_SIGNATURE_HEADER] = signed.signature
        }
    return Result.success(headers)
}

internal suspend fun officialWebRtcTurnCredential(
    roomId: String,
    token: String?,
    client: HttpClient = officialTurnCredentialClient,
    gatewayBaseUrl: String = runtimeGatewayBaseUrl(),
    deviceId: String = runtimeDeviceIdentity().key,
): Result<WebRtcTurnCredential> = runCatching {
    val normalizedToken = normalizeAccessToken(token) ?: token.orEmpty().trim()
    require(normalizedToken.isNotBlank()) {
        AppStrings.ui_log_in_before_connecting_official_webrtc_room
    }
    val normalizedRoomId = roomId.trim()
    require(normalizedRoomId.isNotBlank()) { "Room ID 不能为空。" }
    val normalizedDeviceId = deviceId.trim()
    require(normalizedDeviceId.isNotBlank()) {
        AppStrings.ui_device_id_required_for_official_webrtc_room
    }
    val url = requireSecureGatewayBaseUrl(gatewayBaseUrl) + OFFICIAL_WEBRTC_TURN_CREDENTIAL_PATH
    val response = client.post(url) {
        header(HttpHeaders.Authorization, "Bearer $normalizedToken")
        header(PRO_API_DEVICE_ID_HEADER, normalizedDeviceId)
        header(HttpHeaders.ContentType, ContentType.Application.Json)
        setBody(OfficialTurnCredentialRequest(roomId = normalizedRoomId))
    }
    response.toTurnCredential(normalizedRoomId)
}

private suspend fun HttpResponse.toTurnCredential(expectedRoomId: String): WebRtcTurnCredential {
    val responseText = readSecurityBoundedText(MAX_TURN_CREDENTIAL_RESPONSE_BYTES)
    val payload = defaultJson.parseToJsonElement(responseText)
    if (!status.isSuccess()) {
        throw IllegalStateException(
            payload.apiMessage() ?: "获取 TURN 临时凭据失败（HTTP ${status.value}）。"
        )
    }
    val code = payload.apiCode()
    if (code != null && code != 0) {
        throw IllegalStateException(payload.apiMessage() ?: "获取 TURN 临时凭据失败。")
    }
    val data = payload.apiDataOrSelf() as? JsonObject
        ?: throw IllegalStateException("TURN 临时凭据响应格式无效。")
    val responseScope = data.stringValue("scope")
        ?: data.stringValue("roomId")
        ?: throw IllegalStateException("TURN 临时凭据缺少房间范围。")
    require(responseScope == expectedRoomId) { "TURN 临时凭据与当前房间不匹配。" }
    val urls = (data["urls"] as? JsonArray)
        ?.mapNotNull { item ->
            (item as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
        ?: emptyList()
    val username = data.stringValue("username")
        ?: throw IllegalStateException("TURN 临时凭据缺少用户名。")
    val password = data.stringValue("credential")
        ?: data.stringValue("password")
        ?: throw IllegalStateException("TURN 临时凭据缺少密码。")
    val expiresAtEpochSeconds = data.longValue("expiresAtEpochSeconds")
        ?: data.longValue("expiresAt")
        ?: throw IllegalStateException("TURN 临时凭据缺少过期时间。")
    return WebRtcTurnCredential(
        scope = responseScope,
        urls = urls,
        username = username,
        password = password,
        expiresAtEpochSeconds = expiresAtEpochSeconds,
    )
}

private object ProWebRtcOfficialGatewayProvider :
    WebRtcOfficialGatewayProvider,
    WebRtcTurnCredentialProvider {
    override fun websocketUrl(): String = officialWebRtcWebSocketUrl()

    override fun websocketHeaders(): Result<Map<String, String>> =
        officialWebRtcWebSocketHeaders(
            token = SessionManager.currentToken(),
            deviceId = runtimeDeviceIdentity().key,
        )

    override suspend fun fetch(scope: String): Result<WebRtcTurnCredential> =
        officialWebRtcTurnCredential(
            roomId = scope,
            token = SessionManager.currentToken(),
            deviceId = runtimeDeviceIdentity().key,
        )
}
