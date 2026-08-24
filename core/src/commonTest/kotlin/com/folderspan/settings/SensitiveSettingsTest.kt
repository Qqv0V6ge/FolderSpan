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
    fun leftoverPlaintextSecretsAreScrubbedOnReadAndWrite() {
        val plaintext = createInMemorySettings(
            SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY to "leftover-access-key",
            SettingsUtils.KEY_DEVICE_NAME to "Desk",
        )
        val vault = MemoryStringSecretVault()
        val settings = SensitiveSettings(plaintext, vault)

        assertEquals("", settings.getString(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY, ""))
        assertFalse(settings.hasKey(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY))
        assertNull(vault.get(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY))
        assertFalse(plaintext.hasKey(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY))
        assertEquals("Desk", settings.getString(SettingsUtils.KEY_DEVICE_NAME, ""))
        assertTrue(plaintext.hasKey(SettingsUtils.KEY_DEVICE_NAME))

        settings.putString("auth.accessToken", "new-token")
        assertEquals("new-token", vault.get("auth.accessToken"))
        assertFalse(plaintext.hasKey("auth.accessToken"))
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
        assertTrue(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_DATA_ENCRYPTION_KEY_SYNC))
        assertTrue(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_DEVICE_TLS_PKCS12_PASSWORD))
        assertFalse(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_DEVICE_NAME))
        assertFalse(SensitiveSettingKeys.isSensitive(SettingsUtils.KEY_FILE_SHARE_PORT))
        assertFalse(SensitiveSettingKeys.isSensitive("settings.web.secretVault.master"))
        assertFalse(SensitiveSettingKeys.isSensitive("settings.web.secretVault.values"))
    }
}

class AesGcmSettingsSecretVaultTest {
    @Test
    fun encryptedVaultDoesNotLeavePlaintextSecretsInBackingStorage() {
        val plaintext = createInMemorySettings(
            SettingsUtils.KEY_DEVICE_NAME to "Web",
        )
        val vault = AesGcmSettingsSecretVault(plaintext)
        val settings = SensitiveSettings(plaintext, vault)

        settings.putString("auth.refreshToken", "refresh-secret")
        settings.putString(SettingsUtils.KEY_CRYPTO_KEY, "dek-secret")
        settings.putString(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY, "access-key-secret")

        assertEquals("refresh-secret", settings.getString("auth.refreshToken", ""))
        assertEquals("dek-secret", settings.getString(SettingsUtils.KEY_CRYPTO_KEY, ""))
        assertEquals("access-key-secret", settings.getString(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY, ""))
        assertFalse(plaintext.hasKey("auth.refreshToken"))
        assertFalse(plaintext.hasKey(SettingsUtils.KEY_CRYPTO_KEY))
        assertFalse(plaintext.hasKey(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY))
        plaintext.keys.forEach { key ->
            val stored = plaintext.getStringOrNull(key).orEmpty()
            assertFalse(stored.contains("refresh-secret"), key)
            assertFalse(stored.contains("dek-secret"), key)
            assertFalse(stored.contains("access-key-secret"), key)
        }

        val reloaded = SensitiveSettings(plaintext, AesGcmSettingsSecretVault(plaintext))
        assertEquals("refresh-secret", reloaded.getString("auth.refreshToken", ""))
        assertEquals("dek-secret", reloaded.getString(SettingsUtils.KEY_CRYPTO_KEY, ""))
        assertEquals("access-key-secret", reloaded.getString(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY, ""))
    }
}
