package com.folderspan.ui.state.main

import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceDiscoveryStatus
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice

internal fun upsertDiscoveredSocketDevice(
    socketDevices: MutableList<SocketDevice>,
    device: SocketDevice,
): SocketDevice {
    val index = socketDevices.indexOfFirst { item -> item.matchesRecord(device) }
    if (index == -1) {
        socketDevices.add(device)
    } else {
        val existing = socketDevices[index]
        if (device.discoveryStatus == DeviceDiscoveryStatus.Unverified &&
            (existing.discoveryStatus == DeviceDiscoveryStatus.Verified ||
                existing.discoveryStatus == DeviceDiscoveryStatus.Trusted ||
                existing.hasActiveConnection() || existing.connectType == ConnectType.Loading)
        ) return existing
        val keepConnectionState =
            existing.transportType == DeviceTransportType.Session &&
                (existing.hasActiveConnection() || existing.connectType == ConnectType.Loading)
        socketDevices[index] = device.withCopy(
            connectType = if (keepConnectionState) {
                if (existing.connectType == ConnectType.Connect || existing.connectType == ConnectType.Loading) {
                    existing.connectType
                } else {
                    ConnectType.Connect
                }
            } else {
                device.connectType
            },
            host = if (keepConnectionState) existing.host else device.host,
            port = if (keepConnectionState) existing.port else device.port,
            httpsPort = if (keepConnectionState) existing.httpsPort else device.httpsPort,
            tlsFingerprintSha256 = if (keepConnectionState) existing.tlsFingerprintSha256 else device.tlsFingerprintSha256,
            discoveryStatus = if (keepConnectionState) existing.discoveryStatus else device.discoveryStatus,
            httpClient = if (keepConnectionState) existing.httpClient else null,
            sessionClient = if (keepConnectionState) existing.sessionClient else null,
        )
    }
    return device
}
