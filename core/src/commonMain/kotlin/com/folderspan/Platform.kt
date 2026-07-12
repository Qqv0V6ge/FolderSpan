package com.folderspan

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.SocketDevice
import com.russhwolf.settings.Settings

expect fun createSettings(): Settings

expect val PlatformType: DeviceType

expect fun getSocketDevice() : SocketDevice