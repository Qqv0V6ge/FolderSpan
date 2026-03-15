package app.filemanager.ui.screen.main.pluginwebview

private val DEBUG_WIDGET_HTTP_URL_REGEX = Regex("^http://[^\\s/?#]+(?:[^\\s]*)?$", RegexOption.IGNORE_CASE)
private val DEBUG_WIDGET_HTTP_ORIGIN_REGEX = Regex("^(http://[^/?#]+)", RegexOption.IGNORE_CASE)

internal const val DEBUG_WIDGET_PLUGIN_ID = "__debug_widget__"
internal const val DEBUG_WIDGET_TITLE = "开发者模式"

internal fun normalizeDebugWidgetHttpUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (!DEBUG_WIDGET_HTTP_URL_REGEX.matches(trimmed)) return null
    return normalizeUrlCandidate(trimmed)
}

internal fun resolveDebugWidgetOriginPermission(url: String): String? {
    val normalizedUrl = normalizeDebugWidgetHttpUrl(url) ?: return null
    val match = DEBUG_WIDGET_HTTP_ORIGIN_REGEX.find(normalizedUrl) ?: return null
    return "${match.value}/"
}

internal fun resolveDebugWidgetPluginPath(): String = resolvePluginInstallPath(DEBUG_WIDGET_PLUGIN_ID)

internal fun buildDebugWidgetSessionContext(url: String): PluginWebViewSessionContext {
    val normalizedUrl = normalizeDebugWidgetHttpUrl(url)
        ?: throw IllegalArgumentException("仅支持有效的 http:// 地址")
    val originPermission = resolveDebugWidgetOriginPermission(normalizedUrl)
        ?: throw IllegalArgumentException("无法解析开发者模式地址所属站点")
    return PluginWebViewSessionContext(
        pluginId = DEBUG_WIDGET_PLUGIN_ID,
        pluginName = DEBUG_WIDGET_TITLE,
        pluginPath = resolveDebugWidgetPluginPath(),
        mandatoryPermissions = emptyList(),
        hostPermissions = listOf(originPermission),
        optionalPermissions = emptyList(),
        grantedOptionalPermissions = mutableSetOf(),
        allowOpenDetails = false,
    )
}
