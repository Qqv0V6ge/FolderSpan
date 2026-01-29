package app.filemanager

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.utils.PathUtils
import app.filemanager.utils.buildUserAgentDisplayName
import com.russhwolf.settings.Settings
import com.russhwolf.settings.StorageSettings
import kotlinx.browser.window

actual fun createSettings(): Settings = StorageSettings()

actual val PlatformType: DeviceType = DeviceType.JS

actual fun getSocketDevice(): SocketDevice {
    val location = window.location
    val host = location.hostname
    val userAgent = window.navigator.userAgent
    val deviceId = if (userAgent.isNotBlank()) "$userAgent@$host" else host
    val deviceName = buildUserAgentDisplayName(userAgent)
    return SocketDevice(
        id = deviceId,
        name = deviceName,
        pathSeparator = PathUtils.getPathSeparator(),
        host = host,
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
