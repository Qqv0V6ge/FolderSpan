package app.filemanager.widget

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.DeviceTransportType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.ui.theme.WidgetSnapshotDevice

fun SocketDevice.toWidgetSnapshotDevice(): WidgetSnapshotDevice {
    return WidgetSnapshotDevice(
        id = id,
        name = name,
        pathSeparator = pathSeparator,
        host = host,
        port = port,
        httpsPort = httpsPort,
        tlsFingerprintSha256 = tlsFingerprintSha256,
        type = type.name,
        connectType = connectType.name,
        transportType = transportType.name
    )
}

fun WidgetSnapshotDevice.toSocketDevice(): SocketDevice? {
    val deviceType = runCatching { DeviceType.valueOf(type) }.getOrNull() ?: return null
    val deviceConnectType = runCatching { ConnectType.valueOf(connectType) }.getOrNull() ?: ConnectType.UnConnect
    val deviceTransportType = runCatching { DeviceTransportType.valueOf(transportType) }.getOrNull()
        ?: DeviceTransportType.Http
    return SocketDevice(
        id = id,
        name = name,
        pathSeparator = pathSeparator,
        host = host,
        port = port.takeIf { item ->  item > 0 } ?: HttpRouteClientManager.PORT,
        httpsPort = httpsPort.takeIf { item -> item > 0 }
            ?: port.takeIf { item -> item > 0 }
            ?: HttpRouteClientManager.PORT,
        tlsFingerprintSha256 = tlsFingerprintSha256,
        type = deviceType,
        connectType = deviceConnectType,
        transportType = deviceTransportType
    )
}
