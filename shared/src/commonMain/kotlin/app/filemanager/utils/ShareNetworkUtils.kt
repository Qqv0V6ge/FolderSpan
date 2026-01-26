package app.filemanager.utils

import io.ktor.http.decodeURLQueryComponent

data class ShareNetworkLink(
    val baseUrl: String,
    val password: String?,
    val hostLabel: String,
)

fun parseShareNetworkLink(input: String): ShareNetworkLink? {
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
    val baseUrl = match.value.trimEnd('/')

    val query = parts.getOrNull(1).orEmpty()
    val password = query
        .split("&")
        .mapNotNull { item ->
            if (item.startsWith("pwd=")) item.substringAfter("pwd=") else null
        }
        .firstOrNull()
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
