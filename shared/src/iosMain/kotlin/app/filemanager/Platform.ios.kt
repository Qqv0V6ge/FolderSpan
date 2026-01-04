package app.filemanager

import app.filemanager.data.main.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.client.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.utils.PathUtils
import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import platform.Foundation.NSUUID
import platform.UIKit.UIDevice

actual fun createSettings(): Settings {
    val settings = NSUserDefaultsSettings.Factory().create("FileManager")
    if (!settings.hasKey("deviceName")) {
        val name = UIDevice.currentDevice.name
        settings.putString("deviceName", if (name.isNotEmpty()) name else "iOS")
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
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
