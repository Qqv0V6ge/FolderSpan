package app.filemanager

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.getNetworkInterfacesInfo
import app.filemanager.service.http.server.selectPreferredAdvertisedIpv4Host
import app.filemanager.service.http.tls.currentDeviceTlsFingerprint
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils
import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import platform.Foundation.NSUUID
import platform.UIKit.UIDevice

actual fun createSettings(): Settings {
    val settings = NSUserDefaultsSettings.Factory().create("FileManager")
    if (!settings.hasKey(SettingsUtils.KEY_DEVICE_NAME)) {
        val name = UIDevice.currentDevice.name
        settings.putString(SettingsUtils.KEY_DEVICE_NAME, name.ifEmpty { "iOS" })
    }
    if (!settings.hasKey(SettingsUtils.KEY_DEVICE_ID)) {
        settings.putString(SettingsUtils.KEY_DEVICE_ID, NSUUID().UUIDString)
    }
    return settings
}

actual val PlatformType: DeviceType = DeviceType.IOS

actual fun getSocketDevice(): SocketDevice {
    val settings = createSettings()
    val host = selectPreferredAdvertisedIpv4Host(
        currentHost = "127.0.0.1",
        interfaces = runCatching { getNetworkInterfacesInfo() }.getOrDefault(emptyList()),
    )
    return SocketDevice(
        id = settings.getString(SettingsUtils.KEY_DEVICE_ID, ""),
        name = settings.getString(SettingsUtils.KEY_DEVICE_NAME, ""),
        pathSeparator = PathUtils.getPathSeparator(),
        host = host,
        port = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        httpsPort = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        tlsFingerprintSha256 = currentDeviceTlsFingerprint(),
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
