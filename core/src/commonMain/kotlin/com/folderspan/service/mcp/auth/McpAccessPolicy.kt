package com.folderspan.service.mcp.auth

import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.service.mcp.file.normalizeEndpointPath
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SensitiveFileAccessPolicy
import com.folderspan.utils.isRestrictedAliasFilesystemPath
import kotlinx.serialization.Serializable
import kotlin.time.Clock

object McpActions {
    private val original = mapOf(
        McpTokenScope.BookmarksRead to setOf("bookmarks.list"),
        McpTokenScope.BookmarksWrite to setOf("bookmarks.create", "bookmarks.update", "bookmarks.delete"),
        McpTokenScope.FavoritesRead to setOf("favorites.list"),
        McpTokenScope.FavoritesWrite to setOf("favorites.add", "favorites.remove", "favorites.pin"),
        McpTokenScope.RecentsRead to setOf("recents.list"),
        McpTokenScope.RecentsWrite to setOf("recents.delete", "recents.clear"),
        McpTokenScope.TasksRead to setOf("tasks.list", "tasks.get"),
        McpTokenScope.TasksControl to setOf("tasks.pause", "tasks.resume", "tasks.cancel", "tasks.delete"),
        McpTokenScope.DevicesRead to setOf("devices.list", "p2p.devices_list"),
        McpTokenScope.DevicesConnect to setOf("device.connect", "p2p.device_connect"),
        McpTokenScope.NetworksRead to setOf("networks.list"),
        McpTokenScope.NetworksConnect to setOf("network.connect"),
        McpTokenScope.SyncRead to setOf("sync.list"),
        McpTokenScope.SyncRun to setOf("sync.run"),
        McpTokenScope.FilesRead to setOf("files.list", "files.read"),
        McpTokenScope.FilesWrite to setOf("files.create", "files.overwrite", "files.append", "files.rename", "files.delete"),
        McpTokenScope.FilesShare to setOf("files.share", "files.upload"),
    )
    val legacyScopes: Set<McpTokenScope> = original.keys
    val files: Set<String> = original.values.flatten().filter {
        it.startsWith("files.") || it.startsWith("bookmarks.") || it.startsWith("favorites.") || it.startsWith("recents.")
    }.toSet() + setOf("files.analyze", "files.search", "files.batch", "files.archive")

    fun requiresRecipient(action: String): Boolean = action == "files.share"

    fun forScope(scope: McpTokenScope): Set<String> = original[scope] ?: when (scope.value) {
        "capabilities.read", "operations.read" -> emptySet()
        else -> setOf(scope.value)
    }
}

@Serializable
enum class McpAccessDecision { Allow, Ask, Deny }

@Serializable
data class McpAccessRule(
    val action: String,
    val resource: String,
    val decision: McpAccessDecision,
    val protocol: String? = null,
    val directory: String? = null,
    val recipient: String? = null,
    val expiresAt: Long? = null,
    val enabled: Boolean = true,
) {
    fun isValid(): Boolean {
        if (expiresAt != null && expiresAt <= 0L) return false
        if (recipient != null && !recipient.validId()) return false
        if (McpActions.requiresRecipient(action) && recipient == null) return false
        if (action !in McpActions.files) {
            return protocol == null && directory == null && resource.validId() &&
                McpTokenScope.entries.any { action in McpActions.forScope(it) }
        }
        if (protocol !in setOf("Local", "Device", "Network", "Share")) return false
        if (protocol == "Local" && resource.isNotEmpty() || protocol != "Local" && !resource.validId()) return false
        return directory != null && canonicalSegments(directory, protocol == "Local") != null
    }
}

@Serializable
data class McpAccessPolicy(
    val rules: List<McpAccessRule> = emptyList(),
    val expiresAt: Long? = null,
    val legacy: Boolean = false,
) {
    fun isValid(): Boolean = (!legacy || rules.isEmpty()) && (expiresAt == null || expiresAt > 0) &&
        rules.all(McpAccessRule::isValid)

    internal fun active(now: Long): Boolean = expiresAt == null || expiresAt > now
}

private fun String.validId(): Boolean = isNotBlank() && this != "*" && none { it.isISOControl() }

private fun canonicalSegments(path: String, local: Boolean): String? {
    val windows = if (local) PathUtils.getPathSeparator() == "\\" else path.getOrNull(1) == ':' || path.startsWith("\\\\")
    val separator = if (windows) "\\" else "/"
    if (!windows && !path.startsWith('/')) return null
    if (windows && !path.startsWith("\\\\") && (path.length < 3 || !path[0].isLetter() || path[1] != ':')) return null
    val normalized = try {
        normalizeEndpointPath(path, separator)
    } catch (_: FileEndpointException) {
        return null
    }
    if (normalized.isEmpty() || !windows && normalized.startsWith("//")) return null
    val value = if (windows) normalized.replace('\\', '/') else normalized
    if (windows && value.substring(2).split('/').any { it.endsWith(' ') || it.endsWith('.') || ':' in it }) return null
    if (!windows && !local && '\\' in value) return null
    if ("//" in value.removePrefix("//")) return null
    return value.trimEnd('/').ifEmpty { "/" }
}

/** The registry checks tool scopes separately. Only trusted endpoint identities belong here. */
suspend fun McpTokenPrincipal.decide(
    action: String,
    resource: String,
    protocol: String? = null,
    path: String? = null,
    recipient: String? = null,
    now: Long = Clock.System.now().toEpochMilliseconds(),
    descendants: Boolean = false,
): McpAccessDecision {
    if (!policy.active(now) || !policy.isValid()) return McpAccessDecision.Deny
    if (scopes.none { action in McpActions.forScope(it) }) return McpAccessDecision.Deny
    if (policy.legacy && scopes.any { it !in McpActions.legacyScopes }) return McpAccessDecision.Deny
    if (action == "files.upload" && McpTokenScope.FilesWrite !in scopes) return McpAccessDecision.Deny
    val local = protocol == "Local"
    val target = if (action in McpActions.files) {
        if (path == null || protocol == null) return McpAccessDecision.Deny
        if (local && (SensitiveFileAccessPolicy.classify(path).isProtected ||
                isRestrictedAliasFilesystemPath(path, PathUtils.getPathSeparator()))) return McpAccessDecision.Deny
        canonicalSegments(path, local) ?: return McpAccessDecision.Deny
    } else {
        if (protocol != null || path != null) return McpAccessDecision.Deny
        null
    }
    if (policy.legacy) return McpAccessDecision.Allow
    var result = McpAccessDecision.Deny
    var allowedRoot: String? = null
    // A plugin-wide grant covers its operations. An operation-specific denial still wins.
    val parent = if (action == "plugins.manage" || action == "plugins.permissions") resource.substringBefore('/') else resource
    for (rule in policy.rules) {
        if (!rule.enabled || rule.action != action || rule.protocol != protocol ||
            (rule.resource != resource && rule.resource != parent)) continue
        if (rule.recipient != null && recipient != rule.recipient) continue
        if (target != null) {
            val root = canonicalSegments(rule.directory ?: continue, local) ?: return McpAccessDecision.Deny
            if (descendants && root.startsWith(target.trimEnd('/') + "/") &&
                (rule.decision != McpAccessDecision.Allow || rule.expiresAt != null && rule.expiresAt <= now)
            ) return McpAccessDecision.Deny
            if (target != root && !target.startsWith(root.trimEnd('/') + "/")) continue
            if (!descendants && target == root && action in setOf("files.rename", "files.delete")) return McpAccessDecision.Deny
        }
        if (rule.decision == McpAccessDecision.Deny || rule.expiresAt != null && rule.expiresAt <= now) {
            return McpAccessDecision.Deny
        }
        allowedRoot = rule.directory
        if (result != McpAccessDecision.Ask) result = rule.decision
    }
    if (local && path != null && result != McpAccessDecision.Deny) {
        val root = allowedRoot ?: return McpAccessDecision.Deny
        val permission = FileAccessPermission.Allowed
        if (!PathUtils.isPathWithinRoot(permission, root, path, allowNonExistentLeaf = true)) return McpAccessDecision.Deny
        val real = PathUtils.resolveCanonicalPath(permission, path, allowNonExistentLeaf = true)
            ?: return McpAccessDecision.Deny
        // An alias above the granted directory must not bypass a nested denial.
        if (canonicalSegments(real, local = true) != target || SensitiveFileAccessPolicy.classify(real).isProtected) {
            return McpAccessDecision.Deny
        }
    }
    return result
}
