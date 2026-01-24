package app.filemanager.ui.state.device

import androidx.compose.runtime.mutableStateListOf
import app.filemanager.data.device.DeviceRole
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

class DeviceRoleState(private val database: FileManagerDatabase) {
    val roles = mutableStateListOf<DeviceRole>()
    private val scope = MainScope()

    init {
        scope.launch {
            val map = database.deviceRoleQueries.selectAll().executeAsListAwait().map { item ->
                DeviceRole(
                    id = item.id,
                    name = item.name,
                    comment = item.comment,
                    sortOrder = item.sortOrder,
                    permissionCount = item.roleCount
                )
            }
            roles.addAll(map)
        }
    }

    suspend fun delete(deviceRole: DeviceRole, index: Int) {
        database.devicePermissionQueries.deleteById(deviceRole.id).awaitDatabaseReady()
        roles.removeAt(index)
    }
}
