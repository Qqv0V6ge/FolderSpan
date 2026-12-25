package com.folderspan.service.data

import kotlinx.serialization.Serializable

@Serializable
enum class DeviceTransportType {
    Session;

    internal fun isActive(device: SocketDevice): Boolean = device.sessionClient != null || device.httpClient != null
}
