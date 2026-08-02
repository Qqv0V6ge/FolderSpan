package com.folderspan.utils

import com.russhwolf.settings.Settings
import kotlin.io.encoding.Base64

private const val PLATFORM_CREDENTIAL_KEY_SETTING =
    "security.localCredentialEncryptionKey.v2"
private val platformCredentialKeyLock = Any()
private var cachedPlatformCredentialKey: String? = null

internal actual fun platformCredentialEncryptionKey(settings: Settings): String {
    cachedPlatformCredentialKey?.let { return it }
    return synchronized(platformCredentialKeyLock) {
        cachedPlatformCredentialKey ?: run {
            val existing = settings.getStringOrNull(PLATFORM_CREDENTIAL_KEY_SETTING)
                ?.takeIf(::isValidPlatformCredentialKey)
            val key = existing ?: Base64.encode(secureRandomBytes(32)).also { generated ->
                settings.putString(PLATFORM_CREDENTIAL_KEY_SETTING, generated)
                check(settings.getStringOrNull(PLATFORM_CREDENTIAL_KEY_SETTING) == generated) {
                    "无法持久化 Android 安装级凭据密钥"
                }
            }
            key.also { cachedPlatformCredentialKey = it }
        }
    }
}

private fun isValidPlatformCredentialKey(value: String): Boolean =
    runCatching { Base64.decode(value).size == 32 }.getOrDefault(false)
