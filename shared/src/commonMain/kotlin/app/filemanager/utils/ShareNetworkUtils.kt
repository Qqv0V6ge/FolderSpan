package app.filemanager.utils

import io.ktor.http.decodeURLQueryComponent

data class ShareNetworkLink(
    val baseUrl: String,
    val password: String?,
    val hostLabel: String,
)

fun parseShareNetworkLink(input: String, defaultPort: Int? = null): ShareNetworkLink? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        trimmed
    } else {
        "http://$trimmed"
    }

    val parts = withScheme.split("?", limit = 2)
    val basePart = parts.firstOrNull()?.trim().orEmpty()
    val match = Regex("^(https?://[^/]+)").find(basePart) ?: return null
    var baseUrl = match.value.trimEnd('/')

    // 如果没有指定端口且提供了默认端口，则使用默认端口
    val hostPart = baseUrl.removePrefix("http://").removePrefix("https://")
    if (!hostPart.contains(":") && defaultPort != null) {
        baseUrl = "$baseUrl:$defaultPort"
    }

    val query = parts.getOrNull(1).orEmpty()
    val password = query
        .split("&").firstNotNullOfOrNull { item ->
            if (item.startsWith("pwd=")) item.substringAfter("pwd=") else null
        }
        ?.takeIf { it.isNotBlank() }
        ?.decodeURLQueryComponent()

    val hostLabel = baseUrl
        .removePrefix("http://")
        .removePrefix("https://")

    return ShareNetworkLink(
        baseUrl = baseUrl,
        password = password,
        hostLabel = hostLabel,
    )
}
