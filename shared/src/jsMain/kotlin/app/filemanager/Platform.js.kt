package app.filemanager

import app.filemanager.data.main.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.utils.PathUtils
import com.russhwolf.settings.Settings
import com.russhwolf.settings.StorageSettings
import kotlinx.browser.window

actual fun createSettings(): Settings = StorageSettings()

actual val PlatformType: DeviceType = DeviceType.JS

actual fun getSocketDevice(): SocketDevice {
    val location = window.location
    val host = location.hostname
    return SocketDevice(
        id = host,
        name = "Web 客户端",
        pathSeparator = PathUtils.getPathSeparator(),
        host = host,
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
