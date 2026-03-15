package app.filemanager.ui.screen.main.pluginwebview

private val URL_PERMISSION_REGEX = Regex("^(https?|wss?)://", RegexOption.IGNORE_CASE)
private val WINDOWS_ABSOLUTE_PATH_REGEX = Regex("^[A-Za-z]:[/\\\\].*")
private val WINDOWS_DRIVE_ROOT_REGEX = Regex("^[A-Za-z]:/$")
private val WINDOWS_DRIVE_PREFIX_REGEX = Regex("^[A-Za-z]:")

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
    val mandatoryPermissions: List<String>,
    val hostPermissions: List<String>,
    val optionalPermissions: List<String>,
    val grantedOptionalPermissions: MutableSet<String>,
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

    private val grantedRules = buildList {
        addAll(autoGrantedRules)
        addAll((mandatoryPermissions + hostPermissions).mapNotNull(::parsePluginPermissionRule))
        addAll(grantedOptionalPermissions.mapNotNull(::parsePluginPermissionRule))
    }

    private val optionalRules = optionalPermissions.mapNotNull(::parsePluginPermissionRule)

    val grantedUrlPrefixes: List<String> =
        grantedRules.filterIsInstance<PluginPermissionRule.UrlPrefix>().map { rule -> rule.normalizedPrefix }.distinct()

    fun isUrlAllowed(url: String): Boolean = findBestMatchingUrlPermission(grantedRules, url) != null

    fun isLocalPathAllowed(path: String): Boolean = findBestMatchingLocalPermission(grantedRules, path) != null

    fun findOptionalUrlPermission(url: String): String? {
        if (isUrlAllowed(url)) return null
        return findBestMatchingUrlPermission(optionalRules, url)?.raw
    }

    fun findOptionalLocalPermission(path: String): String? {
        if (isLocalPathAllowed(path)) return null
        return findBestMatchingLocalPermission(optionalRules, path)?.raw
    }

    fun isManagedStoragePath(path: String): Boolean {
        val normalized = normalizeLocalCandidatePath(path)
        return autoGrantedRules.any { rule -> rule.matchesLocalPath(normalized) }
    }
}

private fun String.ensureTrailingSlashForDirectory(): String {
    return if (endsWith("/")) this else "$this/"
}
