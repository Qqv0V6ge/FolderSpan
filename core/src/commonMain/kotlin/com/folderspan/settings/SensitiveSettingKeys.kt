package com.folderspan.settings

import com.folderspan.utils.SettingsUtils

internal object SensitiveSettingKeys {
    fun isSensitive(key: String): Boolean {
        if (key.startsWith("auth.") || key.startsWith("pro.")) return true
        return key in exactKeys
    }

    private val exactKeys = setOf(
        SettingsUtils.KEY_DEVICE_ID,
        SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY,
        SettingsUtils.KEY_CRYPTO_KEY,
        SettingsUtils.KEY_DATA_ENCRYPTION_KEY_SYNC,
        SettingsUtils.KEY_DEVICE_TLS_PKCS12_PASSWORD,
    )
}
