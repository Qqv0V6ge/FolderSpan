package com.folderspan

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.service.http.tls.currentDeviceTlsFingerprint
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import platform.Foundation.NSUUID
import platform.UIKit.UIDevice

actual fun createSettings(): Settings {
    val settings = NSUserDefaultsSettings.Factory().create("FolderSpan")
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
    val host = getAllIPAddresses(SocketClientIPEnum.IPV4_UP).firstOrNull() ?: "127.0.0.1"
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
