package app.filemanager.notification

import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.service.data.SocketDevice
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.PathUtils
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsOneOrNullAwait
import app.filemanager.utils.SyncSnapshotChangeNotifier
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
            database.deviceConnectQueries.upsert(
                id = socketDevice.id,
                connectionType = connectionType,
                category = DeviceCategory.SERVER,
                roleId = -1L
            ).awaitDatabaseReady()
            SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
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
        database.deviceConnectQueries.upsert(
            id = socketDevice.id,
            connectionType = connectionType,
            category = DeviceCategory.SERVER,
            roleId = roleId
        ).awaitDatabaseReady()
        SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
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
        SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
    }

    return DeviceConnectActionResult.Completed
}

suspend fun handleDeviceShareRequest(
    socketDevice: SocketDevice,
    action: DeviceShareRequestAction,
    database: FileManagerDatabase,
    deviceState: DeviceState,
    savePath: String? = null
) {
    when (action) {
        DeviceShareRequestAction.Save -> {
            val resolvedPath = resolveShareSavePath(database, socketDevice.id, savePath)
            upsertDeviceReceiveShare(
                database = database,
                deviceId = socketDevice.id,
                connectionType = DeviceConnectType.WAITING,
                path = resolvedPath
            )
            deviceState.connectShare(socketDevice, action, resolvedPath)
            deviceState.shareConnectionStates[socketDevice.id] = FileShareStatus.COMPLETED
        }

        DeviceShareRequestAction.View -> {
            deviceState.connectShare(socketDevice, action)
            deviceState.shareConnectionStates[socketDevice.id] = FileShareStatus.COMPLETED
        }

        DeviceShareRequestAction.AutoSave -> {
            val resolvedPath = resolveShareSavePath(database, socketDevice.id, savePath)
            upsertDeviceReceiveShare(
                database = database,
                deviceId = socketDevice.id,
                connectionType = DeviceConnectType.AUTO_CONNECT,
                path = resolvedPath
            )
            deviceState.connectShare(socketDevice, action, resolvedPath)
            deviceState.shareConnectionStates[socketDevice.id] = FileShareStatus.COMPLETED
        }

        DeviceShareRequestAction.Reject -> {
            deviceState.shareConnectionStates[socketDevice.id] = FileShareStatus.REJECTED
        }

        DeviceShareRequestAction.AutoReject -> {
            upsertDeviceReceiveShare(
                database = database,
                deviceId = socketDevice.id,
                connectionType = DeviceConnectType.PERMANENTLY_BANNED,
                path = ""
            )
            deviceState.shareConnectionStates[socketDevice.id] = FileShareStatus.REJECTED
        }
    }
    deviceState.removeShareRequest(socketDevice.id)
}

private suspend fun resolveShareSavePath(
    database: FileManagerDatabase,
    deviceId: String,
    preferredPath: String?
): String {
    val trimmedPreferred = preferredPath?.trim().orEmpty()
    if (trimmedPreferred.isNotEmpty()) {
        return trimmedPreferred
    }
    val cachedPath = database.deviceReceiveShareQueries.selectById(deviceId)
        .executeAsOneOrNullAwait()
        ?.path
        .orEmpty()
    return if (cachedPath.isNotBlank()) cachedPath else PathUtils.getHomePath()
}

private suspend fun upsertDeviceReceiveShare(
    database: FileManagerDatabase,
    deviceId: String,
    connectionType: DeviceConnectType,
    path: String
) {
    val existing = database.deviceReceiveShareQueries.selectById(deviceId).executeAsOneOrNullAwait()
    if (existing == null) {
        database.deviceReceiveShareQueries.insert(deviceId, connectionType, path).awaitDatabaseReady()
        SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
        return
    }
    database.deviceReceiveShareQueries.updateConnectionTypeAndPathById(
        connectionType = connectionType,
        path = path,
        id = deviceId
    ).awaitDatabaseReady()
    SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
}
