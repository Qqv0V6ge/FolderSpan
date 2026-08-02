package com.folderspan.utils

import com.folderspan.test.createInMemorySettings
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEncryptionKeySettingsTest {
    @Test
    fun keyIsWrappedLocallyAndBoundToFirstAccount() {
        val settings = createInMemorySettings()
        val key = SyncEncryptionKeySettings.generateKey()
        settings.putLong(SettingsUtils.KEY_SETTINGS_SYNC_LAST_TIMESTAMP, 99L)
        settings.putString(SettingsUtils.KEY_SETTINGS_SYNC_ENTRY_TIMESTAMPS, "stored")

        assertTrue(SyncEncryptionKeySettings.isValidKey(key))
        assertTrue(SyncEncryptionKeySettings.setKey(settings, key))

        val wrapped = settings.getString(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED, "")
        assertTrue(wrapped.isNotBlank())
        assertFalse(wrapped.contains(key))
        assertNotEquals(key, wrapped)
        assertFalse(settings.hasKey(SettingsUtils.KEY_SETTINGS_SYNC_LAST_TIMESTAMP))
        assertFalse(settings.hasKey(SettingsUtils.KEY_SETTINGS_SYNC_ENTRY_TIMESTAMPS))
        assertNotNull(SyncEncryptionKeySettings.keyForAccount(settings, "account-a"))
        assertNull(SyncEncryptionKeySettings.keyForAccount(settings, "account-b"))
    }

    @Test
    fun tamperedWrappedKeyFailsClosed() {
        val settings = createInMemorySettings()
        assertTrue(
            SyncEncryptionKeySettings.setKey(
                settings,
                SyncEncryptionKeySettings.generateKey(),
            ),
        )
        val wrapped = settings.getString(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED, "")
        val replacement = if (wrapped.last() == 'A') 'B' else 'A'
        settings.putString(
            SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED,
            wrapped.dropLast(1) + replacement,
        )

        assertFalse(SyncEncryptionKeySettings.isConfigured(settings))
        assertNull(SyncEncryptionKeySettings.keyForAccount(settings, "account-a"))
    }

    @Test
    fun invalidShortTextIsRejectedAndClearRemovesLocalMaterial() {
        val settings = createInMemorySettings()

        assertFalse(SyncEncryptionKeySettings.setKey(settings, "short-password"))
        assertTrue(
            SyncEncryptionKeySettings.setKey(
                settings,
                SyncEncryptionKeySettings.generateKey(),
            ),
        )
        SyncEncryptionKeySettings.clear(settings)

        assertFalse(SyncEncryptionKeySettings.isConfigured(settings))
        assertFalse(settings.hasKey(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED))
        assertFalse(settings.hasKey(SettingsUtils.KEY_SYNC_ENCRYPTION_ACCOUNT_FINGERPRINT))
    }
}
