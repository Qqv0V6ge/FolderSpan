package app.filemanager

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.tls.currentDeviceTlsFingerprint
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils
import com.russhwolf.settings.PreferencesSettings
import com.russhwolf.settings.Settings
import org.jasypt.encryption.pbe.StandardPBEStringEncryptor
import java.net.InetAddress
import java.util.*
import java.util.prefs.Preferences

internal val isMacOs: Boolean = run {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    osName.contains("mac") || osName.contains("darwin")
}
internal val isMacAppBundle: Boolean = run {
    val marker = ".app/Contents"
    val javaHome = System.getProperty("java.home").orEmpty()
    val classPath = System.getProperty("java.class.path").orEmpty()
    val userDir = System.getProperty("user.dir").orEmpty()
    listOf(javaHome, classPath, userDir).any { item ->  item.contains(marker) }
}


actual fun createSettings(): Settings {
    val encryptor = StandardPBEStringEncryptor()
    encryptor.setPasswordCharArray("your password".toCharArray())
    val preferences = Preferences.userRoot()

    if (preferences.get("deviceName", "").isEmpty()) {
        preferences.put("deviceName", "${System.getProperty("user.name")}-${System.getProperty("os.name")}")
    }
    if (preferences.get("deviceId", "").isEmpty()) {
        val deviceId = encryptor.encrypt(UUID.randomUUID().toString().replace("-", "O"))
        preferences.put("deviceId", deviceId.replace("+", "Y").replace("/", "L"))
    }
    return PreferencesSettings(preferences)
}

actual val PlatformType: DeviceType = DeviceType.JVM

actual fun getSocketDevice(): SocketDevice {
    val settings = createSettings()
    return SocketDevice(
        id = settings.getString("deviceId", ""),
        name = settings.getString("deviceName", ""),
        pathSeparator = PathUtils.getPathSeparator(),
        host = InetAddress.getLocalHost().hostAddress,
        port = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        httpsPort = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        tlsFingerprintSha256 = currentDeviceTlsFingerprint(),
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
