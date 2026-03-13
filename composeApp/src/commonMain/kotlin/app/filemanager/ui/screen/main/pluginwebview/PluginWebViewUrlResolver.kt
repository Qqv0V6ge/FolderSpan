package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.utils.FileUtils

private val WINDOWS_ABSOLUTE_URL_PATH_REGEX = Regex("^[A-Za-z]:/.*")
private val LOCAL_STYLESHEET_REGEX =
    Regex("""<link\s+[^>]*rel=["']stylesheet["'][^>]*href=["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
private val LOCAL_SCRIPT_REGEX =
    Regex("""<script\s+[^>]*src=["']([^"']+)["'][^>]*>\s*</script>""", RegexOption.IGNORE_CASE)

internal fun resolvePluginEntryUrl(entryAbsolutePath: String): String {
    val normalized = entryAbsolutePath.replace('\\', '/')
    return if (WINDOWS_ABSOLUTE_URL_PATH_REGEX.matches(normalized)) {
        "file:///$normalized"
    } else {
        "file://$normalized"
    }
}

internal fun isAppLocalUrl(url: String): Boolean =
    url.startsWith("file://", ignoreCase = true) ||
        url.startsWith("data:", ignoreCase = true)

internal fun resolveInlinePluginHtml(url: String): String? {
    if (!url.startsWith("file://", ignoreCase = true)) return null

    val entryPath = fileUrlToPath(url)
    val html = FileUtils.readFile(entryPath).getOrNull()?.decodeToString() ?: return null
    val entryDirectory = entryPath.substringBeforeLast('/', missingDelimiterValue = "")
        .takeIf { item -> item.isNotBlank() }
        ?: return html

    return inlinePluginAssets(
        html = html,
        entryDirectory = entryDirectory,
    )
}

private fun inlinePluginAssets(
    html: String,
    entryDirectory: String,
): String {
    val withInlineStyles = LOCAL_STYLESHEET_REGEX.replace(html) { match ->
        val relativePath = match.groupValues[1].trim()
        if (shouldSkipInlining(relativePath)) return@replace match.value
        val cssPath = buildPluginInlineAssetPath(entryDirectory, relativePath)
        val cssText = FileUtils.readFile(cssPath).getOrNull()?.decodeToString() ?: return@replace match.value
        "<style>\n$cssText\n</style>"
    }

    return LOCAL_SCRIPT_REGEX.replace(withInlineStyles) { match ->
        val relativePath = match.groupValues[1].trim()
        if (shouldSkipInlining(relativePath)) return@replace match.value
        val scriptPath = buildPluginInlineAssetPath(entryDirectory, relativePath)
        val scriptText = FileUtils.readFile(scriptPath).getOrNull()?.decodeToString() ?: return@replace match.value
        "<script>\n$scriptText\n</script>"
    }
}

private fun buildPluginInlineAssetPath(
    baseDirectory: String,
    relativePath: String,
): String {
    val normalizedBase = baseDirectory.replace('\\', '/').trimEnd('/')
    val normalizedRelative = relativePath.replace('\\', '/').removePrefix("./").trimStart('/')
    return if (normalizedBase.isBlank()) normalizedRelative else "$normalizedBase/$normalizedRelative"
}

private fun shouldSkipInlining(path: String): Boolean {
    if (path.isBlank()) return true
    val normalized = path.replace('\\', '/')
    if (normalized.startsWith("http://", ignoreCase = true) || normalized.startsWith("https://", ignoreCase = true)) {
        return true
    }
    if (normalized.startsWith("data:", ignoreCase = true) || normalized.startsWith("blob:", ignoreCase = true)) {
        return true
    }
    if (normalized.startsWith("/")) return true
    if (WINDOWS_ABSOLUTE_URL_PATH_REGEX.matches(normalized)) return true
    return false
}

private fun fileUrlToPath(url: String): String {
    val withoutScheme = url.removePrefix("file://")
    val normalized = if (withoutScheme.startsWith("/")) withoutScheme else "/$withoutScheme"
    val decoded = decodeFileUrlComponent(normalized)
    return if (decoded.startsWith("/") && WINDOWS_ABSOLUTE_URL_PATH_REGEX.matches(decoded.removePrefix("/"))) {
        decoded.removePrefix("/")
    } else {
        decoded
    }
}

private fun decodeFileUrlComponent(value: String): String {
    val builder = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val current = value[index]
        if (current == '%' && index + 2 < value.length) {
            val hex = value.substring(index + 1, index + 3)
            val decoded = hex.toIntOrNull(16)
            if (decoded != null) {
                builder.append(decoded.toChar())
                index += 3
                continue
            }
        }
        builder.append(current)
        index += 1
    }
    return builder.toString()
}
