package app.filemanager.ui.screen.main.pluginwebview

internal object PluginWebViewRequestPolicy {
    internal val allowedSchemes: Set<String> = setOf("file", "about", "data", "blob")

    internal fun isAllowed(url: String): Boolean {
        val normalized = url.trim()
        if (normalized.isBlank()) return false

        val scheme = normalized.extractScheme() ?: return false
        return when (scheme) {
            in allowedSchemes -> true

            "http",
            "https",
            "ws",
            "wss",
            "ftp",
            -> {
                // TODO: 接入 PluginWebViewManifest.hostPermissions 白名单后，在这里按域名规则放行。
                false
            }

            else -> false
        }
    }
}

private fun String.extractScheme(): String? {
    val separatorIndex = indexOf(':')
    if (separatorIndex <= 0) return null

    val candidate = substring(0, separatorIndex).lowercase()
    if (candidate.isEmpty()) return null
    if (!candidate[0].isLetter()) return null
    if (candidate.any { it != '+' && it != '-' && it != '.' && !it.isLetterOrDigit() }) return null
    return candidate
}
