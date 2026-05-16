package app.filemanager

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.service.http.tls.currentDeviceTlsFingerprint
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils
import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import platform.Foundation.NSUUID
import platform.UIKit.UIDevice

actual fun createSettings(): Settings {
    val settings = NSUserDefaultsSettings.Factory().create("FileManager")
    if (!settings.hasKey("deviceName")) {
        val name = UIDevice.currentDevice.name
        settings.putString("deviceName", name.ifEmpty { "iOS" })
    }
    if (!settings.hasKey("deviceId")) {
        settings.putString("deviceId", NSUUID().UUIDString)
    }
    return settings
}

actual val PlatformType: DeviceType = DeviceType.IOS

actual fun getSocketDevice(): SocketDevice {
    val settings = createSettings()
    val host = getAllIPAddresses(SocketClientIPEnum.IPV4_UP).firstOrNull() ?: "127.0.0.1"
    return SocketDevice(
        id = settings.getString("deviceId", ""),
        name = settings.getString("deviceName", ""),
        pathSeparator = PathUtils.getPathSeparator(),
        host = host,
        port = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        httpsPort = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        tlsFingerprintSha256 = currentDeviceTlsFingerprint(),
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
