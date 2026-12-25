package com.folderspan.cleanup

import com.folderspan.desktopPreferences
import com.folderspan.permission.DesktopLoginStartupManager
import com.folderspan.runtime.FolderSpanInstanceLock
import com.folderspan.settings.DESKTOP_SECURE_SETTINGS_DIRECTORY
import com.folderspan.settings.FileAesGcmSecretVault
import com.folderspan.settings.SensitiveSettingKeys
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.LOG_CAPTURE_FILE_NAME
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.util.Locale
import java.util.prefs.Preferences

private const val CLEANUP_REQUEST_FILE = ".folderspan-cleanup-pending"

private val APPLICATION_DIRECTORY_NAMES = listOf(
    "share-history",
    "sync-tasks",
    "url-downloads",
)

private val APPLICATION_CACHE_ENTRY_NAMES = listOf(
    "scanner_server_cache",
    "device_logs",
    "file-editor-recovery",
    "file-editor-backups",
    "file-editor-line-index",
    "task-runtime",
    "task-failure-results",
    "sync-stage",
    "editor-content",
    "pro_http_cache",
    "mcp-file-staging",
    "content-transfers",
    LOG_CAPTURE_FILE_NAME,
)

actual object ApplicationDataCleanup {
    private val cleaner = DesktopApplicationDataCleaner()

    actual val availableCategories: Set<ApplicationDataCleanupCategory>
        get() = if (desktopOsFamily() == DesktopOsFamily.Unsupported) {
            emptySet()
        } else {
            ApplicationDataCleanupCategory.all
        }

    actual val isSupported: Boolean
        get() = availableCategories.isNotEmpty()

    actual suspend fun requestCleanup(
        categories: Set<ApplicationDataCleanupCategory>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isSupported) {
            return@withContext Result.failure(
                UnsupportedOperationException("Application data cleanup is not supported on this desktop platform")
            )
        }
        requireAvailableApplicationDataCleanupCategories(categories, availableCategories)
        cleaner.requestCleanup(
            applicationDataDirectory = resolveDesktopApplicationDataDirectory(),
            categories = categories,
        )
    }

    actual fun completePendingCleanup(): Result<Boolean> =
        cleaner.completePendingCleanup(defaultDesktopCleanupEnvironment())
}

internal data class DesktopCleanupEnvironment(
    val applicationDataDirectory: Path,
    val cacheDirectory: Path,
    val preferences: Preferences,
    val removeLoginStartup: () -> Unit,
)

internal class DesktopApplicationDataCleaner {
    fun requestCleanup(
        applicationDataDirectory: Path,
        categories: Set<ApplicationDataCleanupCategory>,
    ): Result<Unit> = runCatching {
        require(categories.isNotEmpty()) { "At least one application data category must be selected" }
        val marker = cleanupRequestPath(applicationDataDirectory)
        marker.parent?.let(Files::createDirectories)
        Files.writeString(
            marker,
            encodeApplicationDataCleanupRequest(categories),
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
    }

    fun completePendingCleanup(environment: DesktopCleanupEnvironment): Result<Boolean> = runCatching {
        val marker = cleanupRequestPath(environment.applicationDataDirectory)
        if (!Files.exists(marker)) return@runCatching false

        val categories = decodeApplicationDataCleanupRequest(Files.readString(marker))
        if (ApplicationDataCleanupCategory.TransferHistory in categories &&
            ApplicationDataCleanupCategory.ApplicationData !in categories
        ) {
            val vaultDirectory = environment.applicationDataDirectory.resolve(DESKTOP_SECURE_SETTINGS_DIRECTORY)
            if (Files.isDirectory(vaultDirectory)) {
                val vault = FileAesGcmSecretVault(vaultDirectory)
                vault.keys().filter { it.startsWith(SensitiveSettingKeys.URL_DOWNLOAD_SOURCE_PREFIX) }.forEach(vault::remove)
            }
        }
        val lockPath = environment.applicationDataDirectory.resolve(FolderSpanInstanceLock.FILE_NAME)
        cleanupTargets(environment, categories).forEach { target ->
            // The running process owns this inode. Unlinking it would allow a second instance.
            if (target == environment.applicationDataDirectory && Files.exists(lockPath)) {
                Files.list(target).use { children ->
                    children.filter { it != lockPath }.forEach(::deleteRecursively)
                }
            } else {
                deleteRecursively(target)
            }
        }
        if (ApplicationDataCleanupCategory.PreferencesAndAccount in categories) {
            clearFolderSpanPreferences(environment.preferences)
            val vaultDirectory = environment.applicationDataDirectory.resolve(DESKTOP_SECURE_SETTINGS_DIRECTORY)
            if (Files.isDirectory(vaultDirectory)) {
                // Remaining certificates and database credentials still need their installation keys.
                val retainedKeys = setOf(SettingsUtils.KEY_DEVICE_ID, SettingsUtils.KEY_DEVICE_TLS_PKCS12_PASSWORD,
                    SettingsUtils.KEY_CRYPTO_KEY, SettingsUtils.KEY_DATA_ENCRYPTION_KEY_SYNC)
                val vault = FileAesGcmSecretVault(vaultDirectory)
                vault.keys().filterNot(retainedKeys::contains).forEach(vault::remove)
            }
        }
        if (ApplicationDataCleanupCategory.LoginStartup in categories) {
            runCatching(environment.removeLoginStartup)
        }
        Files.deleteIfExists(marker)
        true
    }

    internal fun cleanupTargets(
        environment: DesktopCleanupEnvironment,
        categories: Set<ApplicationDataCleanupCategory>,
    ): List<Path> =
        buildList {
            if (ApplicationDataCleanupCategory.ApplicationData in categories) {
                add(environment.applicationDataDirectory)
            }
            if (ApplicationDataCleanupCategory.TransferHistory in categories) {
                APPLICATION_DIRECTORY_NAMES.forEach { name ->
                    add(environment.applicationDataDirectory.resolve(name))
                }
            }
            if (ApplicationDataCleanupCategory.CacheAndLogs in categories) {
                APPLICATION_CACHE_ENTRY_NAMES.forEach { name ->
                    add(environment.cacheDirectory.resolve(name))
                }
                add(environment.applicationDataDirectory.resolve("pro_http_cache"))
            }
            if (ApplicationDataCleanupCategory.PreferencesAndAccount in categories) {
                add(environment.applicationDataDirectory.resolve("mac-folder-access.json"))
            }
        }.map { path -> path.toAbsolutePath().normalize() }.distinct()
}

fun resolveDesktopApplicationDataDirectory(
    homeDirectory: Path = Paths.get(System.getProperty("user.home")),
    osName: String = System.getProperty("os.name").orEmpty(),
    appDataEnvironment: String? = System.getenv("APPDATA"),
    xdgDataHomeEnvironment: String? = System.getenv("XDG_DATA_HOME"),
): Path = when (desktopOsFamily(osName)) {
    DesktopOsFamily.MacOs -> homeDirectory.resolve("Library/Application Support/FolderSpan")
    DesktopOsFamily.Windows -> Paths.get(appDataEnvironment ?: homeDirectory.toString()).resolve("FolderSpan")
    DesktopOsFamily.Linux,
    DesktopOsFamily.Unsupported -> {
        val dataHome = xdgDataHomeEnvironment
            ?.takeIf { it.isNotBlank() }
            ?.let { Paths.get(it) }
            ?.takeIf { it.isAbsolute }
            ?: homeDirectory.resolve(".local/share")
        dataHome.resolve("FolderSpan")
    }
}.toAbsolutePath().normalize()

private fun defaultDesktopCleanupEnvironment(): DesktopCleanupEnvironment {
    return DesktopCleanupEnvironment(
        applicationDataDirectory = resolveDesktopApplicationDataDirectory(),
        cacheDirectory = resolveDesktopApplicationDataDirectory().resolve("cache"),
        preferences = desktopPreferences(),
        removeLoginStartup = {
            check(DesktopLoginStartupManager.disable()) {
                "Unable to remove the FolderSpan login startup item"
            }
        },
    )
}

private fun cleanupRequestPath(applicationDataDirectory: Path): Path =
    applicationDataDirectory.toAbsolutePath().normalize().resolve(CLEANUP_REQUEST_FILE)

private fun clearFolderSpanPreferences(preferences: Preferences) {
    preferences.keys()
        .filter(::isFolderSpanPreferenceKey)
        .forEach(preferences::remove)
    preferences.flush()
}

private fun deleteRecursively(path: Path) {
    if (!Files.exists(path)) return
    Files.walk(path).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
    }
}

private enum class DesktopOsFamily {
    Windows,
    MacOs,
    Linux,
    Unsupported,
}

private fun desktopOsFamily(osName: String = System.getProperty("os.name").orEmpty()): DesktopOsFamily {
    val normalized = osName.lowercase(Locale.US)
    return when {
        normalized.contains("win") -> DesktopOsFamily.Windows
        normalized.contains("mac") || normalized.contains("darwin") -> DesktopOsFamily.MacOs
        normalized.contains("linux") -> DesktopOsFamily.Linux
        else -> DesktopOsFamily.Unsupported
    }
}
