package com.folderspan.utils

import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
        assertFalse(SettingsUtils.KEY_CRYPTO_KEY_ENROLLMENT_VERSION in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_ALGORITHM in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_KEY_ALGORITHM in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_KEY_DIGEST_ALGORITHM in keys)
        assertFalse(SettingsUtils.KEY_CRYPTO_IV_SIZE in keys)
        assertFalse(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED in keys)
        assertFalse(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_VERSION in keys)
        assertFalse(SettingsUtils.KEY_SYNC_ENCRYPTION_ACCOUNT_FINGERPRINT in keys)
        assertFalse(SettingsUtils.KEY_LAST_CRASH in keys)
        assertFalse(SettingsUtils.KEY_ONBOARDING_COMPLETED in keys)
        assertFalse(SettingsUtils.KEY_REMOTE_OPEN_DOWNLOAD_DIR in keys)
        assertFalse(SettingsUtils.KEY_EDITOR_SHOW_LINE_NUMBERS in keys)
        assertFalse(SettingsUtils.KEY_EDITOR_AUTOMATIC_WRAP in keys)
        assertFalse(SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT in keys)
        assertFalse(SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID in keys)
        assertFalse(SettingsUtils.KEY_EASY_FILE_SHARE_AUTO_APPROVE in keys)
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

    @Test
    fun remoteApplicationWhitelistContainsOnlyUiPreferences() {
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_FILE_VIEW_GRID) != null)
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_APPEARANCE_THEME_MODE) != null)
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_FILE_SHARE_ENABLED) == null)
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_FILE_SHARE_PORT) == null)
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_EASY_FILE_SHARE_SHARE_PATHS) == null)
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_EASY_FILE_SHARE_ALLOW_UPLOAD) == null)
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_ROOT_REQUEST_ON_STARTUP) == null)
        assertTrue(SettingsUtils.remotelyApplicableSettingOrNull(SettingsUtils.KEY_REMOTE_OPEN_CONFIRM) == null)
    }

    @Test
    fun allSettingsKeysUseSettingsPrefixExceptSnapshots() {
        val keys = SettingsUtils::class.java.declaredFields
            .filter { it.name.startsWith("KEY_") && it.type == String::class.java }
            .mapNotNull { it.get(null) as? String }

        val unexpected = keys.filterNot {
                it.startsWith("settings.") ||
                it == SettingsUtils.KEY_BOOKMARKS_SYNC_SNAPSHOT ||
                it == SettingsUtils.KEY_EDITOR_SEARCH_HISTORY_SYNC_SNAPSHOT ||
                it == SettingsUtils.KEY_FAVORITES_SYNC_SNAPSHOT
        }

        assertEquals(emptyList(), unexpected.sorted())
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
