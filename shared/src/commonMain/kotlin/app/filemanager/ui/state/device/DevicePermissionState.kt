package app.filemanager.ui.state.device

import androidx.compose.runtime.mutableStateListOf
import app.filemanager.db.DevicePermission
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import app.filemanager.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

class DevicePermissionState(private val database: FileManagerDatabase) {
    val permissions = mutableStateListOf<DevicePermission>()
    private val scope = MainScope()

    init {
        scope.launch {
            permissions.addAll(database.devicePermissionQueries.select().executeAsListAwait())
        }
    }

    suspend fun delete(permission: DevicePermission, index: Int) {
        database.devicePermissionQueries.deleteById(permission.id).awaitDatabaseReady()
        permissions.removeAt(index)
    }

    suspend fun update(permission: DevicePermission, index: Int) {
        database.devicePermissionQueries.updateById(
            path = permission.path,
            useAll = permission.useAll,
            read = permission.read,
            write = permission.write,
            remove = permission.remove,
            rename = permission.rename,
            sortOrder = permission.sortOrder,
            comment = permission.comment,
            id = permission.id
        ).awaitDatabaseReady()
        permissions[index] = permission
    }

    suspend fun create(path: String, comment: String?) {
        database.devicePermissionQueries.insert(path, comment).awaitDatabaseReady()
        database.devicePermissionQueries.lastInsertRowId().executeAsOneOrNullAwait()?.let { id ->
            database.devicePermissionQueries.selectById(id).executeAsOneOrNullAwait()?.let { permission ->
                permissions.add(permission)
            }
        }
    }
}
