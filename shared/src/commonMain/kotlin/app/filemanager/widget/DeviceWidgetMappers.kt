package app.filemanager.widget

import app.filemanager.data.main.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.client.HttpRouteClientManager

fun SocketDevice.toWidgetSnapshotDevice(): DeviceWidgetSnapshotDevice {
    return DeviceWidgetSnapshotDevice(
        id = id,
        name = name,
        pathSeparator = pathSeparator,
        host = host,
        port = port,
        type = type.name,
        connectType = connectType.name
    )
}

fun DeviceWidgetSnapshotDevice.toSocketDevice(): SocketDevice? {
    val deviceType = runCatching { DeviceType.valueOf(type) }.getOrNull() ?: return null
    val deviceConnectType = runCatching { ConnectType.valueOf(connectType) }.getOrNull() ?: ConnectType.UnConnect
    return SocketDevice(
        id = id,
        name = name,
        pathSeparator = pathSeparator,
        host = host,
        port = port.takeIf { it > 0 } ?: HttpRouteClientManager.PORT,
        type = deviceType,
        connectType = deviceConnectType
    )
}

