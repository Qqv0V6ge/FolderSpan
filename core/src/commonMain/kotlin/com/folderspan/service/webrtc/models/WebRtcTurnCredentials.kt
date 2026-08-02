package com.folderspan.service.webrtc.models

import kotlin.time.Clock

const val DEFAULT_WEBRTC_TURN_CREDENTIAL_TTL_SECONDS = 600L

private const val MIN_WEBRTC_TURN_CREDENTIAL_VALIDITY_SECONDS = 60L
private const val MAX_WEBRTC_TURN_CREDENTIAL_LIFETIME_SECONDS = 86_400L
private const val MAX_WEBRTC_TURN_URLS = 4
private const val MAX_WEBRTC_TURN_URL_BYTES = 2_048
private const val MAX_WEBRTC_TURN_SCOPE_BYTES = 128
private const val MAX_WEBRTC_TURN_USERNAME_BYTES = 512
private const val MAX_WEBRTC_TURN_PASSWORD_BYTES = 1_024

data class WebRtcTurnCredential(
    val scope: String,
    val urls: List<String>,
    val username: String,
    val password: String,
    val expiresAtEpochSeconds: Long,
) {
    override fun toString(): String =
        "WebRtcTurnCredential(scope=$scope, urls=$urls, username=<redacted>, password=<redacted>, " +
            "expiresAtEpochSeconds=$expiresAtEpochSeconds)"
}

fun interface WebRtcTurnCredentialProvider {
    suspend fun fetch(scope: String): Result<WebRtcTurnCredential>
}

object WebRtcTurnCredentialGateway {
    var provider: WebRtcTurnCredentialProvider = WebRtcTurnCredentialProvider {
        Result.failure(IllegalStateException("TURN 临时凭据服务尚未配置。"))
    }

    suspend fun fetch(
        scope: String,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): Result<WebRtcTurnCredential> {
        val normalizedScope = scope.trim()
        return runCatching {
            requireValidTurnText(
                value = normalizedScope,
                label = "TURN 凭据范围",
                maxBytes = MAX_WEBRTC_TURN_SCOPE_BYTES,
            )
            provider.fetch(normalizedScope).getOrThrow().validated(
                expectedScope = normalizedScope,
                nowEpochSeconds = nowEpochSeconds,
            )
        }
    }
}

internal fun WebRtcConfig.requiresTurnCredentialRefresh(
    nowEpochSeconds: Long = Clock.System.now().epochSeconds,
): Boolean {
    if (turnCredentialScope.isNullOrBlank()) return false
    val expiresAt = turnCredentialExpiresAtEpochSeconds ?: return true
    return expiresAt <= nowEpochSeconds + MIN_WEBRTC_TURN_CREDENTIAL_VALIDITY_SECONDS
}

internal suspend fun WebRtcConfig.resolveIceServersForPeer(
    nowEpochSeconds: Long = Clock.System.now().epochSeconds,
): Result<List<WebRtcIceServerConfig>> {
    val scope = turnCredentialScope?.trim().orEmpty()
    if (scope.isEmpty() || !requiresTurnCredentialRefresh(nowEpochSeconds)) {
        return Result.success(iceServers)
    }
    return WebRtcTurnCredentialGateway.fetch(scope, nowEpochSeconds).map { credential ->
        iceServers.withShortLivedTurnCredential(credential)
    }
}

internal fun List<WebRtcIceServerConfig>.withShortLivedTurnCredential(
    credential: WebRtcTurnCredential,
): List<WebRtcIceServerConfig> =
    filterNot(WebRtcIceServerConfig::hasTurnUrl) +
        WebRtcIceServerConfig(
            urls = credential.urls,
            username = credential.username,
            password = credential.password,
        )

internal fun WebRtcTurnCredential.validated(
    expectedScope: String,
    nowEpochSeconds: Long,
): WebRtcTurnCredential {
    val normalizedScope = scope.trim()
    require(normalizedScope == expectedScope) { "TURN 临时凭据与当前房间不匹配。" }
    requireValidTurnText(
        value = normalizedScope,
        label = "TURN 凭据范围",
        maxBytes = MAX_WEBRTC_TURN_SCOPE_BYTES,
    )
    val normalizedUsername = username.trim()
    requireValidTurnText(
        value = normalizedUsername,
        label = "TURN 临时用户名",
        maxBytes = MAX_WEBRTC_TURN_USERNAME_BYTES,
    )
    requireValidTurnText(
        value = password,
        label = "TURN 临时密码",
        maxBytes = MAX_WEBRTC_TURN_PASSWORD_BYTES,
    )
    require(expiresAtEpochSeconds > nowEpochSeconds + MIN_WEBRTC_TURN_CREDENTIAL_VALIDITY_SECONDS) {
        "TURN 临时凭据已过期或即将过期。"
    }
    require(expiresAtEpochSeconds <= nowEpochSeconds + MAX_WEBRTC_TURN_CREDENTIAL_LIFETIME_SECONDS) {
        "TURN 凭据有效期过长，必须使用短期凭据。"
    }
    require(urls.isNotEmpty() && urls.size <= MAX_WEBRTC_TURN_URLS) {
        "TURN 临时凭据必须包含 1 到 $MAX_WEBRTC_TURN_URLS 个服务地址。"
    }
    val normalizedUrls = urls.map { url ->
        val normalizedUrl = url.trim()
        requireValidTurnText(
            value = normalizedUrl,
            label = "TURN 服务地址",
            maxBytes = MAX_WEBRTC_TURN_URL_BYTES,
        )
        require(normalizedUrl.isTurnUrlWithoutEmbeddedCredential()) {
            "TURN 服务地址必须使用 turn: 或 turns:，且不能包含内嵌凭据。"
        }
        normalizedUrl
    }.distinct()
    require(normalizedUrls.isNotEmpty()) { "TURN 临时凭据没有可用的服务地址。" }
    return copy(
        scope = normalizedScope,
        urls = normalizedUrls,
        username = normalizedUsername,
    )
}

private fun requireValidTurnText(value: String, label: String, maxBytes: Int) {
    require(value.isNotBlank()) { "${label}不能为空。" }
    require(value.encodeToByteArray().size <= maxBytes) { "${label}超过安全长度限制。" }
    require(value.none(Char::isISOControl)) { "${label}包含非法控制字符。" }
}

private fun String.isTurnUrlWithoutEmbeddedCredential(): Boolean {
    val normalized = lowercase()
    if (!normalized.startsWith("turn:") && !normalized.startsWith("turns:")) return false
    val authority = substringAfter(':').substringBefore('?')
    return authority.isNotBlank() && !authority.contains('@') && authority.none(Char::isWhitespace)
}
