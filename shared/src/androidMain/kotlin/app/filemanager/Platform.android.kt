package app.filemanager

import android.os.Build
import app.filemanager.data.main.device.DeviceType
import app.filemanager.security.TinkEncryption
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.service.http.tls.currentDeviceTlsFingerprint
import app.filemanager.settings.DataStoreSettings
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils
import com.russhwolf.settings.Settings
import java.security.Key
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
actual fun createSettings(): Settings {
    val context = androidContext()
    TinkEncryption.initialize(context)

    val settings = DataStoreSettings(context, TinkEncryption.getAead())

    // Initialize default values
    if (!settings.hasKey("deviceName")) {
        settings.putString("deviceName", "${Build.MODEL}-Android")
    }
    if (!settings.hasKey("deviceId")) {
        try {
            val secretKey: Key = SecretKeySpec("1234567890123456".toByteArray(), "AES")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val encryptedBytes = cipher.doFinal(UUID.randomUUID().toString().replace("-", "O").toByteArray())
            val deviceId = Base64.encode(encryptedBytes)
            settings.putString("deviceId", deviceId.replace("+", "Y").replace("/", "L"))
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
        id = settings.getString("deviceId", ""),
        name = settings.getString("deviceName", ""),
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
