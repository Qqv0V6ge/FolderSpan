package com.folderspan.cleanup

import com.folderspan.runtime.FolderSpanInstanceLock
import com.folderspan.settings.FileAesGcmSecretVault
import com.folderspan.utils.SettingsUtils

import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApplicationDataCleanupJvmTest {
    @Test
    fun applicationDataDirectoryMatchesDesktopConventions() {
        val home = Path.of("/test-home")

        assertEquals(
            home.resolve(".local/share/FolderSpan").toAbsolutePath().normalize(),
            resolveDesktopApplicationDataDirectory(home, "Linux", null, null),
        )
        assertEquals(
            home.resolve("Library/Application Support/FolderSpan").toAbsolutePath().normalize(),
            resolveDesktopApplicationDataDirectory(home, "Mac OS X", null, "/xdg-data"),
        )
        assertEquals(
            Path.of("C:/Users/test/AppData/Roaming/FolderSpan").toAbsolutePath().normalize(),
            resolveDesktopApplicationDataDirectory(home, "Windows 11", "C:/Users/test/AppData/Roaming", "/xdg-data"),
        )
    }

    @Test
    fun linuxApplicationDataDirectoryUsesXdgDataHomeIncludingFlatpak() {
        val home = Path.of("/test-home").toAbsolutePath().normalize()
        val dataHomes = listOf(
            home.resolve("custom-data"),
            home.resolve(".var/app/com.folderspan.FolderSpan/data"),
        )

        dataHomes.forEach { dataHome ->
            assertEquals(
                dataHome.resolve("FolderSpan"),
                resolveDesktopApplicationDataDirectory(home, "Linux", null, dataHome.toString()),
            )
        }
    }

    @Test
    fun linuxApplicationDataDirectoryIgnoresEmptyAndRelativeXdgDataHome() {
        val home = Path.of("/test-home")

        listOf(null, "", "  ", "relative/data").forEach { dataHome ->
            assertEquals(
                home.resolve(".local/share/FolderSpan").toAbsolutePath().normalize(),
                resolveDesktopApplicationDataDirectory(home, "Linux", null, dataHome),
            )
        }
    }

    @Test
    fun folderSpanPreferenceFilterPreservesUnrelatedKeys() {
        assertTrue(isFolderSpanPreferenceKey("settings.deviceId"))
        assertTrue(isFolderSpanPreferenceKey("auth.accessToken"))
        assertTrue(isFolderSpanPreferenceKey("trustedTlsFp.device-hash"))
        assertFalse(isFolderSpanPreferenceKey("unrelated.preference"))
    }

    @Test
    fun pendingCleanupDeletesOnlyKnownDataAndPreferences() {
        val root = Files.createTempDirectory("folderspan-cleanup-test")
        val preferences = Preferences.userRoot().node("folderspan-cleanup-test-${UUID.randomUUID()}")
        try {
            val home = Files.createDirectories(root.resolve("home"))
            val appData = Files.createDirectories(root.resolve("app-data"))
            val working = Files.createDirectories(root.resolve("working"))
            val cache = Files.createDirectories(root.resolve("cache"))
            Files.writeString(appData.resolve("folderspan.db"), "database")
            Files.createDirectories(appData.resolve("plugins/data"))
            Files.writeString(appData.resolve("plugins/data/kv.json"), "{}")
            Files.createDirectories(appData.resolve("share-history"))
            Files.writeString(appData.resolve("share-history/item.json"), "history")
            Files.createDirectories(working.resolve("share-history"))
            Files.writeString(working.resolve("share-history/keep.txt"), "keep")
            Files.createDirectories(cache.resolve("editor-content"))
            Files.writeString(cache.resolve("editor-content/page.bin"), "cache")
            Files.createDirectories(cache.resolve("unrelated-cache"))
            Files.writeString(cache.resolve("unrelated-cache/keep.txt"), "keep")
            preferences.put("settings.deviceId", "device")
            preferences.put("auth.accessToken", "token")
            preferences.put("unrelated.preference", "keep")
            var loginStartupRemoved = false
            val environment = DesktopCleanupEnvironment(
                applicationDataDirectory = appData,
                cacheDirectory = cache,
                preferences = preferences,
                removeLoginStartup = { loginStartupRemoved = true },
            )
            val cleaner = DesktopApplicationDataCleaner()

            cleaner.requestCleanup(
                applicationDataDirectory = appData,
                categories = ApplicationDataCleanupCategory.all,
            ).getOrThrow()
            assertTrue(cleaner.completePendingCleanup(environment).getOrThrow())

            assertFalse(Files.exists(appData))
            assertFalse(Files.exists(appData.resolve("plugins")))
            assertTrue(Files.exists(working.resolve("share-history/keep.txt")))
            assertFalse(Files.exists(cache.resolve("editor-content")))
            assertTrue(Files.exists(cache.resolve("unrelated-cache/keep.txt")))
            assertNull(preferences.get("settings.deviceId", null))
            assertNull(preferences.get("auth.accessToken", null))
            assertEquals("keep", preferences.get("unrelated.preference", null))
            assertTrue(loginStartupRemoved)
            assertFalse(Files.exists(home.resolve(".folderspan-cleanup-pending")))
        } finally {
            runCatching { preferences.removeNode() }
            deleteRecursivelyForTest(root)
        }
    }

    @Test
    fun cleanupRetainsTheOwnedInstanceLock() {
        val root = Files.createTempDirectory("folderspan-cleanup-lock")
        val preferences = Preferences.userRoot().node("folderspan-cleanup-lock-${UUID.randomUUID()}")
        try {
            val appData = Files.createDirectories(root.resolve("app-data"))
            val environment = DesktopCleanupEnvironment(appData, root.resolve("cache"), preferences, {})
            val cleaner = DesktopApplicationDataCleaner()
            FolderSpanInstanceLock.tryAcquire(appData)!!.use {
                Files.writeString(appData.resolve("folderspan.db"), "database")
                cleaner.requestCleanup(appData, setOf(ApplicationDataCleanupCategory.ApplicationData)).getOrThrow()
                assertTrue(cleaner.completePendingCleanup(environment).getOrThrow())
                assertFalse(Files.exists(appData.resolve("folderspan.db")))
                assertTrue(Files.exists(appData.resolve(FolderSpanInstanceLock.FILE_NAME)))
                assertNull(FolderSpanInstanceLock.tryAcquire(appData))
            }
            FolderSpanInstanceLock.tryAcquire(appData)!!.close()
        } finally {
            preferences.removeNode()
            deleteRecursivelyForTest(root)
        }
    }

    @Test
    fun pendingCleanupHonorsSelectedCategories() {
        val root = Files.createTempDirectory("folderspan-selective-cleanup-test")
        val preferences = Preferences.userRoot().node("folderspan-selective-cleanup-test-${UUID.randomUUID()}")
        try {
            val appData = Files.createDirectories(root.resolve("app-data"))
            val cache = Files.createDirectories(root.resolve("cache"))
            Files.writeString(appData.resolve("folderspan.db"), "database")
            val vaultDirectory = appData.resolve("secure-settings")
            val vault = FileAesGcmSecretVault(vaultDirectory)
            vault.put("auth.accessToken", "token")
            vault.put(SettingsUtils.KEY_DEVICE_ID, "retained-device")
            vault.put(SettingsUtils.KEY_DEVICE_TLS_PKCS12_PASSWORD, "retained-password")
            vault.put(SettingsUtils.KEY_CRYPTO_KEY, "retained-key")
            Files.createDirectories(appData.resolve("share-history"))
            Files.writeString(appData.resolve("share-history/item.json"), "history")
            Files.createDirectories(appData.resolve("sync-tasks"))
            Files.writeString(appData.resolve("sync-tasks/item.pb64"), "task")
            Files.createDirectories(cache.resolve("editor-content"))
            Files.writeString(cache.resolve("editor-content/page.bin"), "cache")
            preferences.put("settings.deviceId", "device")
            var loginStartupRemoved = false
            val environment = DesktopCleanupEnvironment(
                applicationDataDirectory = appData,
                cacheDirectory = cache,
                preferences = preferences,
                removeLoginStartup = { loginStartupRemoved = true },
            )
            val cleaner = DesktopApplicationDataCleaner()

            cleaner.requestCleanup(
                applicationDataDirectory = appData,
                categories = setOf(
                    ApplicationDataCleanupCategory.PreferencesAndAccount,
                    ApplicationDataCleanupCategory.TransferHistory,
                ),
            ).getOrThrow()
            assertTrue(cleaner.completePendingCleanup(environment).getOrThrow())

            assertTrue(Files.exists(appData.resolve("folderspan.db")))
            val reloadedVault = FileAesGcmSecretVault(vaultDirectory)
            assertNull(reloadedVault.get("auth.accessToken"))
            assertEquals("retained-device", reloadedVault.get(SettingsUtils.KEY_DEVICE_ID))
            assertEquals("retained-password", reloadedVault.get(SettingsUtils.KEY_DEVICE_TLS_PKCS12_PASSWORD))
            assertEquals("retained-key", reloadedVault.get(SettingsUtils.KEY_CRYPTO_KEY))
            assertFalse(Files.exists(appData.resolve("share-history")))
            assertFalse(Files.exists(appData.resolve("sync-tasks")))
            assertTrue(Files.exists(cache.resolve("editor-content/page.bin")))
            assertNull(preferences.get("settings.deviceId", null))
            assertFalse(loginStartupRemoved)
        } finally {
            runCatching { preferences.removeNode() }
            deleteRecursivelyForTest(root)
        }
    }

    @Test
    fun cleanupRequestRejectsEmptySelection() {
        val root = Files.createTempDirectory("folderspan-empty-cleanup-test")
        try {
            val result = DesktopApplicationDataCleaner().requestCleanup(
                applicationDataDirectory = root,
                categories = emptySet(),
            )

            assertTrue(result.isFailure)
            assertFalse(Files.exists(root.resolve(".folderspan-cleanup-pending")))
        } finally {
            deleteRecursivelyForTest(root)
        }
    }

    @Test
    fun cacheCleanupRemovesStagingAndCapturedLogsWithoutDeletingIdentityOrCleanupReceipts() {
        val root = Files.createTempDirectory("folderspan-cache-cleanup")
        val preferences = Preferences.userRoot().node("folderspan-cleanup-test-${UUID.randomUUID()}")
        try {
            val cache = Files.createDirectories(root.resolve("cache"))
            val identityFile = Files.createDirectories(root.resolve("tls-identity")).resolve("identity.fmi")
            Files.writeString(identityFile, "keep-identity")
            val receipt = Files.createDirectories(cache.resolve("task-cleanup")).resolve("receipt.pb64")
            Files.writeString(receipt, "keep-receipt")
            val stagingDirectories = listOf("mcp-file-staging", "content-transfers")
            stagingDirectories.forEach { name ->
                Files.writeString(Files.createDirectories(cache.resolve(name)).resolve("staged.tmp"), "staged")
            }
            val log = cache.resolve("folderspan-capture.log")
            Files.writeString(log, "log")
            val cleaner = DesktopApplicationDataCleaner()
            cleaner.requestCleanup(root, setOf(ApplicationDataCleanupCategory.CacheAndLogs)).getOrThrow()

            cleaner.completePendingCleanup(DesktopCleanupEnvironment(root, cache, preferences, {})).getOrThrow()

            stagingDirectories.forEach { name -> assertFalse(Files.exists(cache.resolve(name))) }
            assertFalse(Files.exists(log))
            assertEquals("keep-identity", Files.readString(identityFile))
            assertEquals("keep-receipt", Files.readString(receipt))
        } finally {
            preferences.removeNode()
            deleteRecursivelyForTest(root)
        }
    }

    @Test
    fun cleanupRequestDoesNotCrossApplicationDataDirectories() {
        val root = Files.createTempDirectory("folderspan-isolated-cleanup")
        val preferences = Preferences.userRoot().node("folderspan-cleanup-test-${UUID.randomUUID()}")
        try {
            val nativeData = Files.createDirectories(root.resolve(".local/share/FolderSpan"))
            val flatpakData = Files.createDirectories(root.resolve(".var/app/com.folderspan.FolderSpan/data/FolderSpan"))
            val nativeHistory = Files.createDirectories(nativeData.resolve("share-history")).resolve("keep.txt")
            Files.writeString(nativeHistory, "native history")
            Files.createDirectories(flatpakData.resolve("share-history"))
            val legacyMarker = root.resolve(".folderspan-cleanup-pending")
            Files.writeString(legacyMarker, encodeApplicationDataCleanupRequest(ApplicationDataCleanupCategory.all))
            val native = DesktopCleanupEnvironment(nativeData, nativeData.resolve("cache"), preferences, {})
            val flatpak = native.copy(applicationDataDirectory = flatpakData, cacheDirectory = flatpakData.resolve("cache"))
            val cleaner = DesktopApplicationDataCleaner()

            cleaner.requestCleanup(flatpakData, setOf(ApplicationDataCleanupCategory.TransferHistory)).getOrThrow()

            assertTrue(Files.exists(flatpakData.resolve(".folderspan-cleanup-pending")))
            assertFalse(cleaner.completePendingCleanup(native).getOrThrow())
            assertTrue(cleaner.completePendingCleanup(flatpak).getOrThrow())
            assertFalse(Files.exists(flatpakData.resolve("share-history")))
            assertFalse(Files.exists(flatpakData.resolve(".folderspan-cleanup-pending")))
            assertEquals("native history", Files.readString(nativeHistory))
            assertTrue(Files.exists(legacyMarker))
        } finally {
            preferences.removeNode()
            deleteRecursivelyForTest(root)
        }
    }
}

private fun deleteRecursivelyForTest(path: Path) {
    if (!Files.exists(path)) return
    Files.walk(path).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
    }
}
