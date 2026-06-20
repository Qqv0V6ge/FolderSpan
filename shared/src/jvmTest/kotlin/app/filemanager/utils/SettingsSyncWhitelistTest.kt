package app.filemanager.utils

import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import java.nio.file.Path

class SettingsSyncWhitelistTest {
    @Test
    fun syncableSettingsMatchDocumentedUploadWhitelist() {
        val documentedKeys = readDocumentedUploadKeys()
        val codeKeys = SettingsUtils.syncableSettings.map { it.key }.toSet()

        assertEquals(documentedKeys, codeKeys)
    }

    @Test
    fun syncableSettingsExcludeSensitiveAndLocalOnlyKeys() {
        val keys = SettingsUtils.syncableSettings.map { it.key }.toSet()

        assertFalse(SettingsUtils.KEY_DEVICE_ID in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_KEY in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_ALGORITHM in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_KEY_ALGORITHM in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_KEY_DIGEST_ALGORITHM in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_IV_SIZE in keys)
        assertFalse(SettingsUtils.KEY_LAST_CRASH in keys)
        assertFalse(SettingsUtils.KEY_ONBOARDING_COMPLETED in keys)
        assertFalse(SettingsUtils.KEY_REMOTE_OPEN_DOWNLOAD_DIR in keys)
    }

    @Test
    fun syncableSettingsIncludeExpectedSafeUiKeys() {
        val keys = SettingsUtils.syncableSettings.map { it.key }.toSet()

        assertTrue(SettingsUtils.KEY_FILE_SHARE_ENABLED in keys)
        assertTrue(SettingsUtils.KEY_FILE_SHARE_PORT in keys)
        assertTrue(SettingsUtils.KEY_EASY_FILE_SHARE_SHARE_PATHS in keys)
        assertTrue(SettingsUtils.KEY_APPEARANCE_THEME_MODE in keys)
        assertTrue(SettingsUtils.KEY_APPEARANCE_DYNAMIC_COLOR in keys)
        assertTrue(SettingsUtils.KEY_ROOT_REQUEST_ON_STARTUP in keys)
        assertTrue(SettingsUtils.KEY_REMOTE_OPEN_CONFIRM in keys)
    }

    private fun readDocumentedUploadKeys(): Set<String> {
        val path = listOf(
            Path.of("docs/settings-sync-whitelist.md"),
            Path.of("../docs/settings-sync-whitelist.md"),
        ).firstOrNull { it.exists() } ?: error("找不到 docs/settings-sync-whitelist.md")

        return path.readLines()
            .asSequence()
            .filter { it.startsWith("| `") }
            .map { line -> line.split("|").map { it.trim() } }
            .filter { columns -> columns.size >= 5 && columns[2] == "是" }
            .map { columns -> columns[1].removeSurrounding("`") }
            .toSet()
    }
}
