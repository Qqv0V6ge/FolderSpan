package com.folderspan.pro.domain.usecase

import com.folderspan.pro.domain.model.AccountEncryptedConfigurationSnapshot
import com.folderspan.utils.SyncEncryptionKeySettings
import com.russhwolf.settings.MapSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountSyncSnapshotCryptoTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val crypto = AccountSyncSnapshotCrypto(json)

    @Test
    fun sameAccountAndKeyCanDecryptWithoutPuttingSecretInEnvelope() {
        val sourceSettings = MapSettings()
        val targetSettings = MapSettings()
        val syncKey = SyncEncryptionKeySettings.generateKey()
        assertTrue(SyncEncryptionKeySettings.setKey(sourceSettings, syncKey))
        assertTrue(SyncEncryptionKeySettings.setKey(targetSettings, syncKey))
        val plain = JsonObject(mapOf("password" to JsonPrimitive("network-secret-canary")))

        val encrypted = crypto.encrypt(
            settings = sourceSettings,
            accountId = "account-a",
            snapshotKey = "app.networks.snapshot",
            plainValue = plain,
        )

        assertNotNull(encrypted)
        assertFalse(encrypted.toString().contains("network-secret-canary"))
        val envelope = json.decodeFromJsonElement<AccountEncryptedConfigurationSnapshot>(encrypted)
        assertEquals(AccountSyncSnapshotCrypto.ALGORITHM, envelope.algorithm)
        assertEquals(
            plain,
            crypto.decrypt(
                settings = targetSettings,
                accountId = "account-a",
                snapshotKey = "app.networks.snapshot",
                encryptedValue = encrypted,
            ),
        )
    }

    @Test
    fun wrongAccountWrongPurposeAndTamperingFailClosed() {
        val settings = MapSettings()
        assertTrue(
            SyncEncryptionKeySettings.setKey(
                settings,
                SyncEncryptionKeySettings.generateKey(),
            ),
        )
        val encrypted = assertNotNull(
            crypto.encrypt(
                settings = settings,
                accountId = "account-a",
                snapshotKey = "app.networks.snapshot",
                plainValue = JsonPrimitive("secret"),
            ),
        )

        assertNull(
            crypto.decrypt(
                settings = settings,
                accountId = "account-b",
                snapshotKey = "app.networks.snapshot",
                encryptedValue = encrypted,
            ),
        )
        assertNull(
            crypto.decrypt(
                settings = settings,
                accountId = "account-a",
                snapshotKey = "app.webRtcRooms.snapshot",
                encryptedValue = encrypted,
            ),
        )
        val wrongKeySettings = MapSettings()
        assertTrue(
            SyncEncryptionKeySettings.setKey(
                wrongKeySettings,
                SyncEncryptionKeySettings.generateKey(),
            ),
        )
        assertNull(
            crypto.decrypt(
                settings = wrongKeySettings,
                accountId = "account-a",
                snapshotKey = "app.networks.snapshot",
                encryptedValue = encrypted,
            ),
        )

        val envelope = json.decodeFromJsonElement<AccountEncryptedConfigurationSnapshot>(encrypted)
        val replacement = if (envelope.cipherText.last() == 'A') 'B' else 'A'
        val tampered = json.encodeToJsonElement(
            AccountEncryptedConfigurationSnapshot.serializer(),
            envelope.copy(cipherText = envelope.cipherText.dropLast(1) + replacement),
        )
        assertNull(
            crypto.decrypt(
                settings = settings,
                accountId = "account-a",
                snapshotKey = "app.networks.snapshot",
                encryptedValue = tampered,
            ),
        )
    }
}
