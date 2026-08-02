package com.folderspan.pro.domain.usecase

import com.folderspan.pro.domain.model.AccountEncryptedConfigurationSnapshot
import com.folderspan.security.AesGcm256
import com.folderspan.utils.SyncEncryptionKeySettings
import com.folderspan.utils.secureRandomBytes
import com.russhwolf.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.io.encoding.Base64

class AccountSyncSnapshotCrypto(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    },
) {
    fun encrypt(
        settings: Settings,
        accountId: String,
        snapshotKey: String,
        plainValue: JsonElement,
    ): JsonElement? {
        val normalizedAccountId = accountId.trim().takeIf { it.isNotEmpty() } ?: return null
        val key = SyncEncryptionKeySettings.keyForAccount(settings, normalizedAccountId) ?: return null
        val plainBytes = json.encodeToString(JsonElement.serializer(), plainValue).encodeToByteArray()
        return try {
            val nonce = secureRandomBytes(AesGcm256.NONCE_SIZE_BYTES)
            val sealed = AesGcm256.encrypt(
                plainText = plainBytes,
                key = key,
                nonce = nonce,
                associatedData = associatedData(normalizedAccountId, snapshotKey),
            )
            json.encodeToJsonElement(
                AccountEncryptedConfigurationSnapshot(
                    nonce = nonce.base64Url(),
                    cipherText = sealed.cipherText.base64Url(),
                    tag = sealed.tag.base64Url(),
                ),
            )
        } finally {
            key.fill(0)
            plainBytes.fill(0)
        }
    }

    fun decrypt(
        settings: Settings,
        accountId: String,
        snapshotKey: String,
        encryptedValue: JsonElement,
    ): JsonElement? = runCatching {
        val normalizedAccountId = accountId.trim().takeIf { it.isNotEmpty() } ?: return null
        val envelope = json.decodeFromJsonElement<AccountEncryptedConfigurationSnapshot>(encryptedValue)
        if (envelope.version != FORMAT_VERSION || envelope.algorithm != ALGORITHM) return null
        val nonce = envelope.nonce.base64UrlBytes()
        val cipherText = envelope.cipherText.base64UrlBytes()
        val tag = envelope.tag.base64UrlBytes()
        if (nonce.size != AesGcm256.NONCE_SIZE_BYTES || tag.size != AesGcm256.TAG_SIZE_BYTES) {
            return null
        }
        val key = SyncEncryptionKeySettings.keyForAccount(settings, normalizedAccountId) ?: return null
        val plainBytes = try {
            AesGcm256.decrypt(
                cipherText = cipherText,
                tag = tag,
                key = key,
                nonce = nonce,
                associatedData = associatedData(normalizedAccountId, snapshotKey),
            )
        } finally {
            key.fill(0)
        }
        try {
            json.parseToJsonElement(plainBytes.decodeToString())
        } finally {
            plainBytes.fill(0)
        }
    }.getOrNull()

    fun isAvailable(settings: Settings, accountId: String?): Boolean {
        val normalizedAccountId = accountId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return SyncEncryptionKeySettings.keyForAccount(settings, normalizedAccountId)
            ?.let { key ->
                key.fill(0)
                true
            }
            ?: false
    }

    private fun associatedData(accountId: String, snapshotKey: String): ByteArray =
        listOf(FORMAT_VERSION.toString(), accountId, snapshotKey)
            .joinToString("\n")
            .encodeToByteArray()

    private fun ByteArray.base64Url(): String =
        Base64.UrlSafe.encode(this).trimEnd('=')

    private fun String.base64UrlBytes(): ByteArray {
        val padded = if (length % 4 == 0) {
            this
        } else {
            padEnd(((length + 3) / 4) * 4, '=')
        }
        return Base64.UrlSafe.decode(padded)
    }

    companion object {
        const val FORMAT_VERSION = 2
        const val ALGORITHM = "AES-GCM-256"
    }
}
