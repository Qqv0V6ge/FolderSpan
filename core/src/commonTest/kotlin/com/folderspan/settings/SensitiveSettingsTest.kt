package com.folderspan.settings

import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SensitiveSettingsTest {
    @Test
    fun leftoverPlaintextSecretsAreIgnored() {
        val plaintext = createInMemorySettings(
            SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY to "leftover-access-key",
            SettingsUtils.KEY_DEVICE_NAME to "Desk",
        )
        val vault = MemoryStringSecretVault()
        val settings = SensitiveSettings(plaintext, vault)

        assertEquals("", settings.getString(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY, ""))
        assertFalse(settings.hasKey(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY))
        assertNull(vault.get(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY))
        assertEquals("leftover-access-key", plaintext.getString(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY, ""))
        assertEquals("Desk", settings.getString(SettingsUtils.KEY_DEVICE_NAME, ""))
        assertTrue(plaintext.hasKey(SettingsUtils.KEY_DEVICE_NAME))
    }

    @Test
    fun newSensitiveWritesDoNotStayInPlaintextStorage() {
        val plaintext = createInMemorySettings()
        val vault = MemoryStringSecretVault()
        val settings = SensitiveSettings(plaintext, vault)

        settings.putString("auth.accessToken", "secret-token")
        settings.putString(SettingsUtils.KEY_APPEARANCE_THEME_MODE, "Dark")

        assertEquals("secret-token", settings.getString("auth.accessToken", ""))
        assertEquals("secret-token", vault.get("auth.accessToken"))
        assertFalse(plaintext.hasKey("auth.accessToken"))
        assertEquals("Dark", plaintext.getString(SettingsUtils.KEY_APPEARANCE_THEME_MODE, ""))
    }

    @Test
    fun removingASensitiveKeyClearsTheVault() {
        val vault = MemoryStringSecretVault(mapOf(SettingsUtils.KEY_CRYPTO_KEY to "k"))
        val settings = SensitiveSettings(createInMemorySettings(), vault)

        settings.remove(SettingsUtils.KEY_CRYPTO_KEY)

        assertNull(settings.getStringOrNull(SettingsUtils.KEY_CRYPTO_KEY))
        assertFalse(settings.hasKey(SettingsUtils.KEY_CRYPTO_KEY))
        assertFalse(vault.contains(SettingsUtils.KEY_CRYPTO_KEY))
    }
}

class SensitiveSettingKeysTest {
    @Test
    fun classifiesSessionAndTlsSecrets() {
        assertTrue(SensitiveSettingKeys.isSensitive("auth.accessToken"))
        assertTrue(SensitiveSettingKeys.isSensitive("auth.refreshToken"))
        assertTrue(SensitiveSettingKeys.isSensitive("pro.session"))
        assertTrue(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_DEVICE_ID))
        assertTrue(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY))
        assertTrue(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_CRYPTO_KEY))
        assertTrue(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_DEVICE_TLS_PKCS12_PASSWORD))
        assertFalse(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_DEVICE_NAME))
        assertFalse(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_FILE_SHARE_PORT))
    }
}
