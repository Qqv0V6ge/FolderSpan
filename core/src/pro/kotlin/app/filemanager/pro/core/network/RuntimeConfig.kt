package app.filemanager.pro.core.network

internal const val DEFAULT_GATEWAY_BASE_URL = "http://10.0.0.122:8888"
internal const val DEFAULT_HTTP_PROXY_URL = "http://10.0.0.122:8080"

internal data class HttpProxyConfig(
    val url: String,
    val host: String,
    val port: Int,
)

internal fun platformBaseUrlOverride(): String? = null

internal fun platformHttpProxyUrl(): String = DEFAULT_HTTP_PROXY_URL

internal fun runtimeGatewayBaseUrl(): String =
    platformBaseUrlOverride()
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: DEFAULT_GATEWAY_BASE_URL

internal fun runtimeHttpProxyConfig(): HttpProxyConfig? =
    platformHttpProxyUrl()
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let(::parseHttpProxyConfig)

private fun parseHttpProxyConfig(url: String): HttpProxyConfig? {
    val normalizedUrl = when {
        url.startsWith("http://", ignoreCase = true) -> url
        url.startsWith("https://", ignoreCase = true) -> url
        else -> "http://$url"
    }
    val authority = normalizedUrl
        .substringAfter("://", missingDelimiterValue = "")
        .substringBefore("/")
        .substringBefore("@")
        .takeIf { it.isNotEmpty() }
        ?: return null
    val host = authority.substringBefore(":").takeIf { it.isNotEmpty() } ?: return null
    val port = authority.substringAfter(":", missingDelimiterValue = "")
        .toIntOrNull()
        ?: return null
    if (port !in 1..65535) return null
    return HttpProxyConfig(
        url = normalizedUrl,
        host = host,
        port = port,
    )
}
