package app.filemanager.pro.core.network

import app.filemanager.PlatformType
import app.filemanager.createSettings
import app.filemanager.getSocketDevice
import app.filemanager.utils.SettingsUtils

data class DeviceIdentity(
    val type: String,
    val key: String,
    val name: String,
)

internal fun runtimeDeviceIdentity(): DeviceIdentity {
    val socketDevice = runCatching { getSocketDevice() }.getOrNull()
    val settings = runCatching { createSettings() }.getOrNull()
    return DeviceIdentity(
        type = socketDevice?.type?.name ?: runCatching { PlatformType.name }.getOrDefault(""),
        key = socketDevice?.id?.takeIf { it.isNotBlank() }
            ?: settings?.getString(SettingsUtils.KEY_DEVICE_ID, "").orEmpty(),
        name = socketDevice?.name?.takeIf { it.isNotBlank() }
            ?: settings?.getString(SettingsUtils.KEY_DEVICE_NAME, "").orEmpty(),
    )
}
