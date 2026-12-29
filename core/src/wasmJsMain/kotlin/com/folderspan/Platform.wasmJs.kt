package com.folderspan

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils.KEY_DEVICE_ID
import com.folderspan.utils.buildUserAgentDisplayName
import com.russhwolf.settings.Settings
import com.russhwolf.settings.StorageSettings
import kotlinx.browser.window

actual fun createSettings(): Settings = browserRuntimeSettings(StorageSettings())

actual val PlatformType: DeviceType = DeviceType.JS

actual fun currentOsName(): String = ""

actual fun currentDeviceName(): String = buildUserAgentDisplayName(window.navigator.userAgent)

actual fun getSocketDevice(): SocketDevice {
    val settings = createSettings()
    val port = settings.getInt(com.folderspan.utils.SettingsUtils.KEY_FILE_SHARE_PORT, 12040)
    val host = com.folderspan.service.http.server.getAllIPAddresses(com.folderspan.service.http.server.SocketClientIPEnum.IPV4_UP).firstOrNull() ?: "127.0.0.1"
    return SocketDevice(
        id = settings.getString(KEY_DEVICE_ID, ""),
        name = currentDeviceName(),
        pathSeparator = PathUtils.getPathSeparator(),
        host = host,
        port = com.folderspan.service.http.server.defaultDeviceShareApprovalPort(port),
        httpsPort = port,
        tlsFingerprintSha256 = com.folderspan.service.http.tls.currentDeviceTlsFingerprint(),
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
