package com.folderspan

import android.os.Build
import com.folderspan.data.main.device.DeviceType
import com.folderspan.security.TinkEncryption
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.service.http.tls.currentDeviceTlsFingerprint
import com.folderspan.settings.DataStoreSettings
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.Settings
import java.security.Key
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

actual fun createSettings(): Settings {
    val context = androidContext()
    TinkEncryption.initialize(context)

    val settings = DataStoreSettings(context, TinkEncryption.getAead())

    // Initialize default values
    if (!settings.hasKey(SettingsUtils.KEY_DEVICE_NAME)) {
        settings.putString(SettingsUtils.KEY_DEVICE_NAME, "${Build.MODEL}-Android")
    }
    if (!settings.hasKey(SettingsUtils.KEY_DEVICE_ID)) {
        try {
            val secretKey: Key = SecretKeySpec("1234567890123456".toByteArray(), "AES")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val encryptedBytes = cipher.doFinal(UUID.randomUUID().toString().replace("-", "O").toByteArray())
            val deviceId = Base64.encode(encryptedBytes)
            settings.putString(SettingsUtils.KEY_DEVICE_ID, deviceId.replace("+", "Y").replace("/", "L"))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    return settings
}

actual val PlatformType: DeviceType = DeviceType.Android

actual fun getSocketDevice(): SocketDevice {
    val settings = createSettings()
    return SocketDevice(
        id = settings.getString(SettingsUtils.KEY_DEVICE_ID, ""),
        name = settings.getString(SettingsUtils.KEY_DEVICE_NAME, ""),
        pathSeparator = PathUtils.getPathSeparator(),
        host = getLocalHostAddress(),
        port = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        httpsPort = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        tlsFingerprintSha256 = currentDeviceTlsFingerprint(),
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}

private fun getLocalHostAddress(): String {
    return runCatching {
        getAllIPAddresses(SocketClientIPEnum.IPV4_UP).firstOrNull()
    }.getOrNull() ?: "127.0.0.1"
}
