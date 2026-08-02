package com.folderspan.utils

import com.folderspan.security.AesGcm256
import com.russhwolf.settings.Settings
import korlibs.crypto.SHA256
import kotlin.io.encoding.Base64

/**
 * 同步加密密钥只保存在本机，并由安装级密钥再次加密。
 *
 * 服务器只会收到使用此密钥生成的账号绑定密文，不会收到密钥本身。
 */
object SyncEncryptionKeySettings {
    fun generateKey(): String =
        Base64.UrlSafe.encode(secureRandomBytes(AesGcm256.KEY_SIZE_BYTES)).trimEnd('=')

    fun isValidKey(value: String): Boolean = decodeUserKey(value)?.let { key ->
        key.fill(0)
        true
    } ?: false

    fun setKey(settings: Settings, value: String): Boolean {
        val syncKey = decodeUserKey(value) ?: return false
        val wrappingKey = localWrappingKey(settings) ?: return false
        return try {
            val nonce = secureRandomBytes(AesGcm256.NONCE_SIZE_BYTES)
            val sealed = AesGcm256.encrypt(
                plainText = syncKey,
                key = wrappingKey,
                nonce = nonce,
                associatedData = WRAPPING_ASSOCIATED_DATA,
            )
            settings.putString(
                SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED,
                listOf(
                    WRAPPING_VERSION.toString(),
                    nonce.base64Url(),
                    sealed.cipherText.base64Url(),
                    sealed.tag.base64Url(),
                ).joinToString(ENVELOPE_SEPARATOR),
            )
            settings.putInt(
                SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_VERSION,
                WRAPPING_VERSION,
            )
            settings.remove(SettingsUtils.KEY_SYNC_ENCRYPTION_ACCOUNT_FINGERPRINT)
            resetRemoteSyncCursor(settings)
            true
        } finally {
            syncKey.fill(0)
            wrappingKey.fill(0)
        }
    }

    fun clear(settings: Settings) {
        settings.remove(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED)
        settings.remove(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_VERSION)
        settings.remove(SettingsUtils.KEY_SYNC_ENCRYPTION_ACCOUNT_FINGERPRINT)
    }

    fun isConfigured(settings: Settings): Boolean =
        readKey(settings)?.let { key ->
            key.fill(0)
            true
        } ?: false

    /**
     * 第一次使用时把本机密钥绑定到当前账号；之后换账号会失败关闭，直到用户重新配置。
     */
    fun keyForAccount(settings: Settings, accountId: String): ByteArray? {
        val normalizedAccountId = accountId.trim().takeIf { it.isNotEmpty() } ?: return null
        val expectedFingerprint = accountFingerprint(normalizedAccountId)
        val enrolledFingerprint = settings.getStringOrNull(
            SettingsUtils.KEY_SYNC_ENCRYPTION_ACCOUNT_FINGERPRINT,
        )
        if (enrolledFingerprint != null && enrolledFingerprint != expectedFingerprint) {
            return null
        }
        val key = readKey(settings) ?: return null
        if (enrolledFingerprint == null) {
            settings.putString(
                SettingsUtils.KEY_SYNC_ENCRYPTION_ACCOUNT_FINGERPRINT,
                expectedFingerprint,
            )
        }
        return key
    }

    private fun readKey(settings: Settings): ByteArray? = runCatching {
        if (
            settings.getInt(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_VERSION, 0) !=
            WRAPPING_VERSION
        ) {
            return null
        }
        val parts = settings.getStringOrNull(SettingsUtils.KEY_SYNC_ENCRYPTION_KEY_WRAPPED)
            ?.split(ENVELOPE_SEPARATOR)
            ?: return null
        if (parts.size != 4 || parts[0].toIntOrNull() != WRAPPING_VERSION) return null
        val nonce = parts[1].base64UrlBytes()
        val cipherText = parts[2].base64UrlBytes()
        val tag = parts[3].base64UrlBytes()
        val wrappingKey = localWrappingKey(settings) ?: return null
        try {
            AesGcm256.decrypt(
                cipherText = cipherText,
                tag = tag,
                key = wrappingKey,
                nonce = nonce,
                associatedData = WRAPPING_ASSOCIATED_DATA,
            ).takeIf { it.size == AesGcm256.KEY_SIZE_BYTES }
        } finally {
            wrappingKey.fill(0)
        }
    }.getOrNull()

    private fun localWrappingKey(settings: Settings): ByteArray? =
        runCatching { Base64.decode(platformCredentialEncryptionKey(settings)) }
            .getOrNull()
            ?.takeIf { it.size == AesGcm256.KEY_SIZE_BYTES }

    private fun decodeUserKey(value: String): ByteArray? {
        val normalized = value.trim()
        if (normalized.isEmpty() || !normalized.all(::isBase64UrlCharacter)) return null
        return runCatching { normalized.base64UrlBytes() }
            .getOrNull()
            ?.takeIf { it.size == AesGcm256.KEY_SIZE_BYTES }
    }

    private fun accountFingerprint(accountId: String): String {
        val digest = SHA256().apply {
            update("folderspan-sync-account\n$accountId".encodeToByteArray())
        }.digest().hexLower
        return digest
    }

    private fun resetRemoteSyncCursor(settings: Settings) {
        settings.remove(SettingsUtils.KEY_SETTINGS_SYNC_LAST_TIMESTAMP)
        settings.remove(SettingsUtils.KEY_SETTINGS_SYNC_ENTRY_TIMESTAMPS)
    }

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

    private fun isBase64UrlCharacter(value: Char): Boolean =
        value in 'A'..'Z' || value in 'a'..'z' || value in '0'..'9' ||
            value == '-' || value == '_' || value == '='

    private const val WRAPPING_VERSION = 1
    private const val ENVELOPE_SEPARATOR = "."
    private val WRAPPING_ASSOCIATED_DATA =
        "folderspan-local-sync-key\n$WRAPPING_VERSION".encodeToByteArray()
}
