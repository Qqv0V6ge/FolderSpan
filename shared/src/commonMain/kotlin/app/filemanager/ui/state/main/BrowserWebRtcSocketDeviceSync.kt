package app.filemanager.ui.state.main

import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.DeviceTransportType
import app.filemanager.service.data.SocketDevice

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
            it.id == device.id && it.transportType == DeviceTransportType.Http
        }
    }
    val index = socketDevices.indexOfFirst { item -> item.matchesRecord(storedDevice) }
    if (index == -1) {
        socketDevices.add(storedDevice)
    } else {
        val existing = socketDevices[index]
        val keepConnection =
            !browserWebRtcTransport &&
                existing.transportType == DeviceTransportType.Http &&
                (existing.connectType == ConnectType.Connect ||
                    existing.connectType == ConnectType.Loading) &&
                existing.httpClient != null
        socketDevices[index] = storedDevice.withCopy(
            connectType = if (keepConnection) existing.connectType else storedDevice.connectType,
            host = if (keepConnection) existing.host else storedDevice.host,
            port = if (keepConnection) existing.port else storedDevice.port,
            httpsPort = if (keepConnection) existing.httpsPort else storedDevice.httpsPort,
            tlsFingerprintSha256 = if (keepConnection) existing.tlsFingerprintSha256 else storedDevice.tlsFingerprintSha256,
            httpClient = if (keepConnection) existing.httpClient else null,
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
        item.transportType == DeviceTransportType.Http && item.id in peerIds
    }
}
