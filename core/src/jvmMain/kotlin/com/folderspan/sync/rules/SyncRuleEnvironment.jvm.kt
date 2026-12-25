package com.folderspan.sync.rules

import com.folderspan.currentOsName
import com.folderspan.ui.state.main.SyncDeviceIdentity
import com.folderspan.utils.MacAppStoreAccess
import com.folderspan.utils.SensitiveFileAccessPolicy
import com.folderspan.utils.isRestrictedAliasFilesystemPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

actual suspend fun syncRuleEnvironment(): SyncRuleEnvironment = withContext(Dispatchers.IO) {
    val identity = SyncDeviceIdentity.current()
    val osName = currentOsName().lowercase()
    val os = when {
        osName.startsWith("windows") -> "windows"
        osName.startsWith("mac") -> "macos"
        osName.startsWith("linux") -> "linux"
        else -> ""
    }
    val home = absoluteSyncRulePath(System.getProperty("user.home"))
    val temporary = System.getProperty("java.io.tmpdir")
    val candidates = when (os) {
        "windows" -> windowsSyncRuleDirectories(temporary)
        "macos" -> macSyncRuleDirectories()
        "linux" -> linuxSyncRuleDirectories(home, System.getenv("XDG_CONFIG_HOME"), temporary)
        else -> emptyMap()
    }
    val directories = accessibleSyncRuleDirectories(candidates, macSandboxRoots()).toMutableMap()
    if (os == "windows" && "photos" !in directories) {
        directories["pictures"]?.let { directories["photos"] = it }
    }
    SyncRuleEnvironment(
        os = os,
        osVersion = System.getProperty("os.version").orEmpty(),
        arch = syncRuleArchitecture(System.getProperty("os.arch").orEmpty()),
        deviceName = identity.name,
        deviceType = "desktop",
        directories = directories,
        hostId = identity.id,
    )
}

actual suspend fun checkRuleDirectory(path: String, write: Boolean): Boolean = withContext(Dispatchers.IO) {
    val candidate = absoluteSyncRulePath(path) ?: return@withContext false
    verifiedSyncRuleDirectory(candidate, macSandboxRoots()?.realRootPairs(), write)
}

internal fun absoluteSyncRulePath(path: String?): Path? =
    path?.takeIf(String::isNotBlank)?.let { runCatching { Path.of(it) }.getOrNull() }?.takeIf(Path::isAbsolute)

private fun Path.realPathOrNull(): Path? = runCatching { toRealPath() }.getOrNull()

private fun macSandboxRoots(): List<Path>? = if (MacAppStoreAccess.isEnabled) {
    (listOf(System.getProperty("user.home"), System.getProperty("java.io.tmpdir")) +
        MacAppStoreAccess.accessibleDirectories()).mapNotNull(::absoluteSyncRulePath)
} else null

private fun List<Path>.realRootPairs(): List<Pair<Path, Path>> = mapNotNull { root ->
    root.realPathOrNull()?.let { root.normalize() to it }
}

internal suspend fun accessibleSyncRuleDirectories(
    candidates: Map<String, String>,
    allowedRoots: List<Path>? = null,
): Map<String, String> {
    val realRoots = allowedRoots?.realRootPairs()
    return buildMap {
        for ((purpose, candidate) in candidates) {
            val path = absoluteSyncRulePath(candidate) ?: continue
            if (verifiedSyncRuleDirectory(path, realRoots, write = false)) put(purpose, path.normalize().toString())
        }
    }
}

private suspend fun verifiedSyncRuleDirectory(
    path: Path,
    roots: List<Pair<Path, Path>>?,
    write: Boolean,
): Boolean {
    if (path.any { it.toString() == ".." }) return false
    val normalized = path.normalize()
    val real = path.realPathOrNull() ?: return false
    if (roots != null && roots.none { (root, resolved) ->
        (normalized.startsWith(root) || normalized.startsWith(resolved)) && real.startsWith(resolved)
    }) return false
    for (directory in listOf(normalized, real).distinct()) {
        if (isRestrictedAliasFilesystemPath(directory.toString(), directory.fileSystem.separator) ||
            SensitiveFileAccessPolicy.lexicalDeniedException(directory.toString()) != null) return false
    }
    if (!Files.isDirectory(real) || !Files.isReadable(real) || write && !Files.isWritable(real)) return false
    return runCatching { Files.newDirectoryStream(real).use { it.iterator().hasNext() } }.isSuccess
}
