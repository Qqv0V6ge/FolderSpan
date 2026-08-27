package com.folderspan.ui.state.main

import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice

internal fun upsertDiscoveredSocketDevice(
    socketDevices: MutableList<SocketDevice>,
    device: SocketDevice,
    browserWebRtcTransport: Boolean,
): SocketDevice {
    val storedDevice = if (browserWebRtcTransport) {
        device.withCopy(
            connectType = device.connectType,
            transportType = DeviceTransportType.WebRtc,
            httpClient = null,
        )
    } else {
        device
    }
    if (browserWebRtcTransport) {
        socketDevices.removeAll {
            it.id == device.id && it.transportType == DeviceTransportType.Session
        }
    }
    val index = socketDevices.indexOfFirst { item -> item.matchesRecord(storedDevice) }
    if (index == -1) {
        socketDevices.add(storedDevice)
    } else {
        val existing = socketDevices[index]
        val keepConnection =
            !browserWebRtcTransport &&
                existing.transportType == DeviceTransportType.Session &&
                existing.hasActiveConnection()
        socketDevices[index] = storedDevice.withCopy(
            connectType = if (keepConnection) {
                if (existing.connectType == ConnectType.Connect || existing.connectType == ConnectType.Loading) {
                    existing.connectType
                } else {
                    ConnectType.Connect
                }
            } else {
                storedDevice.connectType
            },
            host = if (keepConnection) existing.host else storedDevice.host,
            port = if (keepConnection) existing.port else storedDevice.port,
            httpsPort = if (keepConnection) existing.httpsPort else storedDevice.httpsPort,
            tlsFingerprintSha256 = if (keepConnection) existing.tlsFingerprintSha256 else storedDevice.tlsFingerprintSha256,
            httpClient = if (keepConnection) existing.httpClient else null,
            sessionClient = if (keepConnection) existing.sessionClient else null,
        )
    }
    return storedDevice
}

internal fun removeHttpDevicesForBrowserWebRtcPeers(
    socketDevices: MutableList<SocketDevice>,
    peerIds: Set<String>,
    browserWebRtcTransport: Boolean,
) {
    if (!browserWebRtcTransport || peerIds.isEmpty()) return
    socketDevices.removeAll { item ->
        item.transportType == DeviceTransportType.Session && item.id in peerIds
    }
}
