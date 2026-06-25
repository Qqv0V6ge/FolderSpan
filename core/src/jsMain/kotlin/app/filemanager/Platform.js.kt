package app.filemanager

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils.KEY_DEVICE_ID
import app.filemanager.utils.SettingsUtils.KEY_DEVICE_NAME
import app.filemanager.utils.buildUserAgentDisplayName
import com.russhwolf.settings.Settings
import com.russhwolf.settings.StorageSettings
import kotlinx.browser.window
import kotlin.random.Random

actual fun createSettings(): Settings {
    val settings = StorageSettings()
    val userAgent = window.navigator.userAgent
    if (!settings.hasKey(KEY_DEVICE_NAME) || settings.getString(KEY_DEVICE_NAME, "").isBlank()) {
        settings.putString(KEY_DEVICE_NAME, buildUserAgentDisplayName(userAgent))
    }
    if (!settings.hasKey(KEY_DEVICE_ID) || settings.getString(KEY_DEVICE_ID, "").isBlank()) {
        settings.putString(
            KEY_DEVICE_ID,
            "web-${Random.nextLong().toString().removePrefix("-")}-${Random.nextInt(100000, 999999)}"
        )
    }
    return settings
}

actual val PlatformType: DeviceType = DeviceType.JS

actual fun getSocketDevice(): SocketDevice {
    val settings = createSettings()
    val location = window.location
    val host = location.hostname
    val userAgent = window.navigator.userAgent
    return SocketDevice(
        id = settings.getString(KEY_DEVICE_ID, ""),
        name = settings.getString(KEY_DEVICE_NAME, buildUserAgentDisplayName(userAgent)),
        pathSeparator = PathUtils.getPathSeparator(),
        host = host,
        httpsPort = location.port.toIntOrNull() ?: 0,
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
