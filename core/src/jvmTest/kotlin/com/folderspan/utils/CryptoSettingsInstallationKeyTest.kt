package com.folderspan.utils

import com.folderspan.test.createInMemorySettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CryptoSettingsInstallationKeyTest {
    @Test
    fun defaultCredentialKeyIsStableWithoutBeingStoredInOrdinarySettings() {
        val settings = createInMemorySettings()
        CryptoSettings.init(settings)

        val first = CryptoSettings.getKey()
        val second = CryptoSettings.getKey()

        assertTrue(first.isNotBlank())
        assertEquals(first, second)
        assertFalse(settings.hasKey(SettingsUtils.KEY_CRYPTO_KEY))
        assertFalse(settings.hasKey("security.localCredentialEncryptionKey.v2"))
    }

    @Test
    fun unmarkedLegacyKeyDoesNotRestorePortableCredentialEncryption() {
        val settings = createInMemorySettings(
            SettingsUtils.KEY_CRYPTO_KEY to "legacy-unmarked-key",
        )
        CryptoSettings.init(settings)

        assertFalse(CryptoSettings.hasInstallationSpecificKey(settings))
        assertNotEquals("legacy-unmarked-key", CryptoSettings.getKey())
    }

    @Test
    fun explicitlyEnrolledPortableKeyCanBeUsedForCredentialSnapshotMigration() {
        val settings = createInMemorySettings(
            SettingsUtils.KEY_CRYPTO_KEY to "user-enrolled-portable-key",
            SettingsUtils.KEY_CRYPTO_KEY_ENROLLMENT_VERSION to
                CryptoSettings.PORTABLE_KEY_ENROLLMENT_VERSION,
        )
        CryptoSettings.init(settings)

        assertTrue(CryptoSettings.hasInstallationSpecificKey(settings))
        assertEquals("user-enrolled-portable-key", CryptoSettings.getKey())
    }
}
