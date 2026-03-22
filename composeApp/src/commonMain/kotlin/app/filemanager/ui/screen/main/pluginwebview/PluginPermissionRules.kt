package app.filemanager.ui.screen.main.pluginwebview

private val URL_PERMISSION_REGEX = Regex("^(https?|wss?)://", RegexOption.IGNORE_CASE)
private val WINDOWS_ABSOLUTE_PATH_REGEX = Regex("^[A-Za-z]:[/\\\\].*")
private val WINDOWS_DRIVE_ROOT_REGEX = Regex("^[A-Za-z]:/$")
private val WINDOWS_DRIVE_PREFIX_REGEX = Regex("^[A-Za-z]:")

internal enum class PluginBridgeCapability(
    val permissionId: String,
    private val displayName: String,
) {
    Network("network", "联网"),
    Device("device", "设备"),
    Path("path", "路径"),
    File("file", "文件"),
    Theme("theme", "主题"),
    Preferences("preferences", "插件首选项"),
    ;

    fun describe(): String = "使用$displayName API"

    fun title(): String = displayName

    fun detailDescription(): String {
        return when (this) {
            Network -> "允许插件向 manifest 里声明过的 host_permissions 目标发起网络请求；未声明的站点仍会被拦截。"
            Device -> "读取当前平台类型与本机设备连接信息，不直接访问文件内容或外部网络。"
            Path -> "读取应用/缓存/根目录路径，遍历目录、检查路径是否存在，以及创建或删除目录。仍受插件声明的本地路径范围限制。"
            File -> "读取文件信息、读写文件内容、创建或删除文件/文件夹，以及调用宿主打开文件。仍受插件声明的本地路径范围限制。"
            Theme -> "读取宿主当前主题模式以及浅色/深色配色，用于页面跟随宿主外观。"
            Preferences -> "读写当前插件自己的私有首选项，数据只保存在该插件的数据目录中，不影响其他插件。"
        }
    }

    companion object {
        fun fromPermission(raw: String): PluginBridgeCapability? {
            val normalized = raw.trim().lowercase()
            return values().firstOrNull { capability -> capability.permissionId == normalized }
        }
    }
}

internal sealed interface PluginPermissionRule {
    val raw: String

    data class UrlPrefix(
        override val raw: String,
        val normalizedPrefix: String,
    ) : PluginPermissionRule

    data class LocalDirectory(
        override val raw: String,
        val normalizedDirectory: String,
    ) : PluginPermissionRule

    data class LocalFile(
        override val raw: String,
        val normalizedPath: String,
    ) : PluginPermissionRule
}

internal fun parsePluginPermissionRule(raw: String): PluginPermissionRule? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || '*' in trimmed) return null

    return if (URL_PERMISSION_REGEX.containsMatchIn(trimmed)) {
        normalizeUrlPermissionPrefix(trimmed)?.let { normalized ->
            PluginPermissionRule.UrlPrefix(
                raw = trimmed,
                normalizedPrefix = normalized,
            )
        }
    } else {
        val normalized = normalizeLocalPermissionPath(trimmed) ?: return null
        if (trimmed.endsWith("/") || trimmed.endsWith("\\")) {
            PluginPermissionRule.LocalDirectory(
                raw = trimmed,
                normalizedDirectory = normalizeLocalDirectoryKey(normalized),
            )
        } else {
            PluginPermissionRule.LocalFile(
                raw = trimmed,
                normalizedPath = normalized.trimEnd('/'),
            )
        }
    }
}

internal fun parsePluginBridgeCapabilityPermission(raw: String): PluginBridgeCapability? =
    PluginBridgeCapability.fromPermission(raw)

internal fun parsePluginLocalPermissionRule(raw: String): PluginPermissionRule? =
    parsePluginPermissionRule(raw)?.takeUnless { rule -> rule is PluginPermissionRule.UrlPrefix }

internal fun parsePluginUrlPermissionRule(raw: String): PluginPermissionRule.UrlPrefix? =
    parsePluginPermissionRule(raw) as? PluginPermissionRule.UrlPrefix

internal fun describePluginPermission(raw: String): String {
    parsePluginBridgeCapabilityPermission(raw)?.let { capability -> return capability.describe() }
    parsePluginPermissionRule(raw)?.let { rule -> return rule.describe() }
    return raw
}

internal fun normalizeUrlPermissionPrefix(raw: String): String? {
    val trimmed = raw.trim()
    val match = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*://)([^/?#]+)(.*)$").matchEntire(trimmed) ?: return null
    val scheme = match.groupValues[1].lowercase()
    val authority = match.groupValues[2].lowercase()
    val tail = match.groupValues[3].ifEmpty { "/" }
    if (!URL_PERMISSION_REGEX.matches(scheme)) return null
    return scheme + authority + tail
}

internal fun normalizeUrlCandidate(raw: String): String {
    val trimmed = raw.trim()
    val match = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*://)([^/?#]+)(.*)$").matchEntire(trimmed) ?: return trimmed
    return match.groupValues[1].lowercase() + match.groupValues[2].lowercase() + match.groupValues[3]
}

internal fun normalizeLocalPermissionPath(raw: String): String? {
    val trimmed = raw.trim().replace('\\', '/')
    if (trimmed.isEmpty()) return null
    if (!trimmed.startsWith("/") && !WINDOWS_ABSOLUTE_PATH_REGEX.matches(trimmed)) return null
    return trimmed.replace(Regex("/{2,}"), "/")
}

internal fun normalizeLocalCandidatePath(raw: String): String = raw.trim().replace('\\', '/').replace(Regex("/{2,}"), "/")

internal fun normalizeLocalDirectoryKey(raw: String): String {
    if (raw == "/") return raw
    if (WINDOWS_DRIVE_ROOT_REGEX.matches(raw)) return raw.removeSuffix("/")
    return raw.trimEnd('/')
}

internal fun PluginPermissionRule.matchesUrl(candidate: String): Boolean {
    if (this !is PluginPermissionRule.UrlPrefix) return false
    return normalizeUrlCandidate(candidate).startsWith(normalizedPrefix)
}

internal fun PluginPermissionRule.matchesLocalPath(candidate: String): Boolean {
    val normalizedCandidate = normalizeLocalCandidatePath(candidate)
    return when (this) {
        is PluginPermissionRule.UrlPrefix -> false
        is PluginPermissionRule.LocalFile -> normalizedCandidate.trimEnd('/') == normalizedPath
        is PluginPermissionRule.LocalDirectory -> {
            val normalizedValue = normalizedCandidate.trimEnd('/')
            when (normalizedDirectory) {
                "/" -> normalizedValue.startsWith("/")
                else -> normalizedValue == normalizedDirectory || normalizedValue.startsWith("$normalizedDirectory/")
            }
        }
    }
}

internal fun PluginPermissionRule.describe(): String {
    return when (this) {
        is PluginPermissionRule.UrlPrefix -> "访问网站 $raw"
        is PluginPermissionRule.LocalDirectory -> "访问目录 $raw"
        is PluginPermissionRule.LocalFile -> "访问文件 $raw"
    }
}

internal fun findBestMatchingUrlPermission(
    rules: Iterable<PluginPermissionRule>,
    candidate: String,
): PluginPermissionRule.UrlPrefix? {
    return rules
        .filterIsInstance<PluginPermissionRule.UrlPrefix>()
        .filter { rule -> rule.matchesUrl(candidate) }
        .maxByOrNull { rule -> rule.normalizedPrefix.length }
}

internal fun findBestMatchingLocalPermission(
    rules: Iterable<PluginPermissionRule>,
    candidate: String,
): PluginPermissionRule? {
    val normalizedCandidate = normalizeLocalCandidatePath(candidate)
    val exactFile = rules
        .filterIsInstance<PluginPermissionRule.LocalFile>()
        .firstOrNull { rule -> rule.matchesLocalPath(normalizedCandidate) }
    if (exactFile != null) return exactFile

    return rules
        .filterIsInstance<PluginPermissionRule.LocalDirectory>()
        .filter { rule -> rule.matchesLocalPath(normalizedCandidate) }
        .maxByOrNull { rule -> rule.normalizedDirectory.length }
}

internal data class PluginWebViewSessionContext(
    val pluginId: String,
    val pluginName: String,
    val pluginPath: String,
    val pluginDataPath: String = resolvePluginDataPath(pluginPath),
    val pluginCachePath: String = resolvePluginCachePath(pluginPath),
    val permissions: List<String>,
    val hostPermissions: List<String>,
    val optionalPermissions: List<String>,
    val grantedOptionalPermissions: MutableSet<String>,
    val reviewedOptionalPermissions: MutableSet<String> = mutableSetOf(),
    val allowOpenDetails: Boolean = true,
) {
    private val autoGrantedRules = listOfNotNull(
        normalizeLocalPermissionPath(pluginDataPath)?.let { normalized ->
            PluginPermissionRule.LocalDirectory(
                raw = normalized.ensureTrailingSlashForDirectory(),
                normalizedDirectory = normalizeLocalDirectoryKey(normalized),
            )
        },
        normalizeLocalPermissionPath(pluginCachePath)?.let { normalized ->
            PluginPermissionRule.LocalDirectory(
                raw = normalized.ensureTrailingSlashForDirectory(),
                normalizedDirectory = normalizeLocalDirectoryKey(normalized),
            )
        },
    )

    private val localRules = buildList {
        addAll(autoGrantedRules)
        addAll(permissions.mapNotNull(::parsePluginLocalPermissionRule))
    }

    private val hostRules = hostPermissions.mapNotNull(::parsePluginUrlPermissionRule)

    private val startupGrantedCapabilities = permissions.mapNotNull(::parsePluginBridgeCapabilityPermission).toSet()

    private val optionalCapabilities = optionalPermissions.mapNotNull(::parsePluginBridgeCapabilityPermission).toSet()

    val grantedUrlPrefixes: List<String> =
        hostRules.map { rule -> rule.normalizedPrefix }.distinct()

    val grantedBridgeCapabilities: Set<PluginBridgeCapability>
        get() = startupGrantedCapabilities + grantedOptionalPermissions.mapNotNull(::parsePluginBridgeCapabilityPermission).toSet()

    fun hasBridgeCapability(capability: PluginBridgeCapability): Boolean = capability in grantedBridgeCapabilities

    fun isOptionalPermissionReviewed(permission: String): Boolean = permission in reviewedOptionalPermissions

    fun isUrlAllowed(url: String): Boolean = findBestMatchingUrlPermission(hostRules, url) != null

    fun isLocalPathAllowed(path: String): Boolean = findBestMatchingLocalPermission(localRules, path) != null

    fun findOptionalBridgePermission(capability: PluginBridgeCapability): String? {
        if (hasBridgeCapability(capability)) return null
        return optionalCapabilities.firstOrNull { item -> item == capability }?.permissionId
    }

    fun isManagedStoragePath(path: String): Boolean {
        val normalized = normalizeLocalCandidatePath(path)
        return autoGrantedRules.any { rule -> rule.matchesLocalPath(normalized) }
    }
}

private fun String.ensureTrailingSlashForDirectory(): String {
    return if (endsWith("/")) this else "$this/"
}
