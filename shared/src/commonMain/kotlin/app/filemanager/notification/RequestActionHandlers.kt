package app.filemanager.notification

import app.filemanager.data.main.DeviceCategory
import app.filemanager.data.main.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.service.data.SocketDevice
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.PathUtils
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsOneOrNullAwait
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

sealed class DeviceConnectActionResult {
    object Completed : DeviceConnectActionResult()
    data class RequiresRoleSelection(val pendingType: DeviceConnectType) : DeviceConnectActionResult()
}

@OptIn(ExperimentalTime::class)
suspend fun handleDeviceConnectRequest(
    socketDevice: SocketDevice,
    connectionType: DeviceConnectType,
    database: FileManagerDatabase,
    deviceState: DeviceState,
    roleId: Long? = null
): DeviceConnectActionResult {
    val deviceConnect = database.deviceConnectQueries.queryByIdAndCategory(
        socketDevice.id,
        DeviceCategory.SERVER
    ).executeAsOneOrNullAwait()
    val requestedAt = deviceState.connectionRequest[socketDevice.id]?.second
        ?: Clock.System.now().toEpochMilliseconds()

    if (deviceConnect == null || deviceConnect.roleId == -1L) {
        if (connectionType == DeviceConnectType.PERMANENTLY_BANNED) {
            database.deviceConnectQueries.insert(
                socketDevice.id,
                connectionType,
                DeviceCategory.SERVER,
                -1L
            ).awaitDatabaseReady()
            deviceState.updateConnectionRequest(
                deviceId = socketDevice.id,
                connectionType = connectionType,
                requestedAt = requestedAt,
                deviceName = socketDevice.name
            )
            return DeviceConnectActionResult.Completed
        }
        if (roleId == null) {
            return DeviceConnectActionResult.RequiresRoleSelection(connectionType)
        }
        database.deviceConnectQueries.insert(
            socketDevice.id,
            connectionType,
            DeviceCategory.SERVER,
            roleId
        ).awaitDatabaseReady()
        deviceState.updateConnectionRequest(
            deviceId = socketDevice.id,
            connectionType = connectionType,
            requestedAt = requestedAt,
            deviceName = socketDevice.name
        )
        return DeviceConnectActionResult.Completed
    }

    deviceState.updateConnectionRequest(
        deviceId = socketDevice.id,
        connectionType = connectionType,
        requestedAt = requestedAt,
        deviceName = socketDevice.name
    )
    if (connectionType == DeviceConnectType.AUTO_CONNECT || connectionType == DeviceConnectType.PERMANENTLY_BANNED) {
        database.deviceConnectQueries.updateNameConnectTypeRoleIdByIdAndCategory(
            connectionType,
            deviceConnect.roleId,
            socketDevice.id,
            DeviceCategory.SERVER
        ).awaitDatabaseReady()
    }

    return DeviceConnectActionResult.Completed
}

suspend fun handleDeviceShareRequest(
    socketDevice: SocketDevice,
    connectionType: DeviceConnectType,
    database: FileManagerDatabase,
    deviceState: DeviceState,
    savePath: String? = null
) {
    when (connectionType) {
        DeviceConnectType.AUTO_CONNECT, DeviceConnectType.APPROVED -> {
            deviceState.connectShare(socketDevice)
            deviceState.shareConnectionStates[socketDevice.id] = FileShareStatus.COMPLETED
            if (connectionType == DeviceConnectType.AUTO_CONNECT) {
                database.deviceReceiveShareQueries.insert(
                    socketDevice.id,
                    DeviceConnectType.AUTO_CONNECT,
                    savePath ?: PathUtils.getHomePath()
                ).awaitDatabaseReady()
            }
        }

        else -> {
            if (connectionType == DeviceConnectType.PERMANENTLY_BANNED) {
                database.deviceReceiveShareQueries.insert(
                    socketDevice.id,
                    DeviceConnectType.PERMANENTLY_BANNED,
                    ""
                ).awaitDatabaseReady()
            }
            deviceState.shareConnectionStates[socketDevice.id] = FileShareStatus.REJECTED
        }
    }
    deviceState.removeShareRequest(socketDevice.id)
}
