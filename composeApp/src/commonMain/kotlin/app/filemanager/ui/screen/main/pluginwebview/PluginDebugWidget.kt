package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.service.http.client.createNoProxyHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json

private val DEBUG_WIDGET_HTTP_URL_REGEX = Regex("^http://[^\\s/?#]+(?:[^\\s]*)?$", RegexOption.IGNORE_CASE)
private val DEBUG_WIDGET_HTTP_ORIGIN_REGEX = Regex("^(http://[^/?#]+)", RegexOption.IGNORE_CASE)
private val DEBUG_WIDGET_HTTP_URL_PARTS_REGEX = Regex("^(http://[^/]+)(/.*)?$", RegexOption.IGNORE_CASE)

private val debugWidgetManifestJson = Json {
    ignoreUnknownKeys = true
}

private val debugWidgetManifestHttpClient: HttpClient by lazy {
    createNoProxyHttpClient {
        expectSuccess = false
    }
}

internal const val DEBUG_WIDGET_PLUGIN_ID = "__debug_widget__"
internal const val DEBUG_WIDGET_TITLE = "开发者模式"

internal data class DebugWidgetRemoteManifestInfo(
    val manifestUrl: String,
    val manifest: PluginWebViewManifest,
    val entryUrl: String,
)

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

internal suspend fun loadDebugWidgetRemoteManifestInfo(
    configuredUrl: String,
    fetchText: suspend (String) -> String = ::fetchDebugWidgetRemoteText,
): DebugWidgetRemoteManifestInfo {
    val normalizedUrl = normalizeDebugWidgetHttpUrl(configuredUrl)
        ?: throw IllegalArgumentException("仅支持有效的 http:// 地址")
    val manifestUrl = resolveDebugWidgetManifestUrl(normalizedUrl)
    val manifestText = fetchText(manifestUrl)
    val manifest = debugWidgetManifestJson.decodeFromString(PluginWebViewManifest.serializer(), manifestText)
    validateDebugWidgetManifest(manifest)
    return DebugWidgetRemoteManifestInfo(
        manifestUrl = manifestUrl,
        manifest = manifest,
        entryUrl = resolveDebugWidgetRemoteResourceUrl(manifestUrl, manifest.entry),
    )
}

internal fun resolveDebugWidgetManifestUrl(configuredUrl: String): String {
    val normalizedUrl = normalizeDebugWidgetHttpUrl(configuredUrl)
        ?: throw IllegalArgumentException("仅支持有效的 http:// 地址")
    val sanitizedUrl = stripUrlQueryAndFragment(normalizedUrl)
    val (origin, path) = splitDebugWidgetHttpUrl(sanitizedUrl)
    if (path.equals("/manifest.json", ignoreCase = true) || path.endsWith("/manifest.json", ignoreCase = true)) {
        return origin + path
    }
    if (path == "/") {
        return "$origin/manifest.json"
    }
    if (path.endsWith("/")) {
        return origin + path + "manifest.json"
    }

    val lastSegment = path.substringAfterLast('/')
    return if ('.' in lastSegment) {
        origin + parentDebugWidgetUrlPath(path) + "manifest.json"
    } else {
        origin + path + "/manifest.json"
    }
}

internal fun resolveDebugWidgetRemoteResourceUrl(
    manifestUrl: String,
    relativePath: String,
): String {
    val normalizedRelativePath = normalizeDebugWidgetRelativeResourcePath(relativePath)
    val sanitizedManifestUrl = stripUrlQueryAndFragment(manifestUrl)
    val (origin, path) = splitDebugWidgetHttpUrl(sanitizedManifestUrl)
    return origin + parentDebugWidgetUrlPath(path) + normalizedRelativePath
}

internal fun buildDebugWidgetSessionContext(manifestInfo: DebugWidgetRemoteManifestInfo): PluginWebViewSessionContext {
    val originPermission = resolveDebugWidgetOriginPermission(manifestInfo.manifestUrl)
        ?: throw IllegalArgumentException("无法解析开发者模式地址所属站点")
    return PluginWebViewSessionContext(
        pluginId = DEBUG_WIDGET_PLUGIN_ID,
        pluginName = manifestInfo.manifest.name,
        pluginPath = resolveDebugWidgetPluginPath(),
        permissions = manifestInfo.manifest.permissions,
        hostPermissions = listOf(originPermission, *manifestInfo.manifest.hostPermissions.toTypedArray()).distinct(),
        optionalPermissions = manifestInfo.manifest.optionalPermissions,
        grantedOptionalPermissions = mutableSetOf(),
        allowOpenDetails = false,
    )
}

private suspend fun fetchDebugWidgetRemoteText(url: String): String {
    val response = debugWidgetManifestHttpClient.get(url)
    if (!response.status.isSuccess()) {
        throw IllegalStateException("读取远程资源失败: HTTP ${response.status.value}")
    }
    return response.bodyAsText()
}

private fun splitDebugWidgetHttpUrl(url: String): Pair<String, String> {
    val match = DEBUG_WIDGET_HTTP_URL_PARTS_REGEX.matchEntire(url)
        ?: throw IllegalArgumentException("开发者模式地址非法")
    val origin = match.groupValues[1]
    val path = match.groupValues.getOrNull(2).orEmpty().ifBlank { "/" }
    return origin to path
}

private fun parentDebugWidgetUrlPath(path: String): String {
    val normalized = if (path.startsWith("/")) path else "/$path"
    if (normalized == "/") return "/"
    val trimmed = normalized.trimEnd('/')
    val lastSlashIndex = trimmed.lastIndexOf('/')
    return if (lastSlashIndex <= 0) "/" else trimmed.substring(0, lastSlashIndex + 1)
}

private fun stripUrlQueryAndFragment(url: String): String {
    val queryIndex = url.indexOf('?').takeIf { it >= 0 } ?: url.length
    val fragmentIndex = url.indexOf('#').takeIf { it >= 0 } ?: url.length
    return url.substring(0, minOf(queryIndex, fragmentIndex))
}

private fun validateDebugWidgetManifest(manifest: PluginWebViewManifest) {
    require(manifest.manifestVersion == 1) { "仅支持 manifest_version = 1" }
    require(manifest.id.isNotBlank()) { "插件缺少 id" }
    require(!manifest.id.contains('/') && !manifest.id.contains('\\') && !manifest.id.contains("..")) { "插件 id 非法" }
    require(manifest.name.isNotBlank()) { "插件缺少 name" }
    require(manifest.version.isNotBlank()) { "插件缺少 version" }
    normalizeDebugWidgetRelativeResourcePath(manifest.entry)

    manifest.permissions.forEach { permission ->
        require(
            parsePluginBridgeCapabilityPermission(permission) != null ||
                parsePluginLocalPermissionRule(permission) != null
        ) { "存在非法 permissions 权限: $permission" }
    }
    manifest.hostPermissions.forEach { permission ->
        require(parsePluginUrlPermissionRule(permission) != null) { "存在非法 host_permissions 权限: $permission" }
    }
    manifest.optionalPermissions.forEach { permission ->
        require(parsePluginBridgeCapabilityPermission(permission) != null) { "存在非法 optional_permissions 权限: $permission" }
    }
}

private fun normalizeDebugWidgetRelativeResourcePath(relativePath: String): String {
    val trimmed = relativePath.trim().replace('\\', '/')
    require(trimmed.isNotEmpty()) { "插件资源路径非法: $relativePath" }
    require(!trimmed.startsWith("/")) { "插件资源路径非法: $relativePath" }
    require(!Regex("^[A-Za-z]:").containsMatchIn(trimmed)) { "插件资源路径非法: $relativePath" }

    val segments = trimmed.split('/').filter { segment -> segment.isNotBlank() }
    require(segments.isNotEmpty()) { "插件资源路径非法: $relativePath" }
    require(segments.none { segment -> segment == "." || segment == ".." }) { "插件资源路径非法: $relativePath" }
    return segments.joinToString("/")
}
