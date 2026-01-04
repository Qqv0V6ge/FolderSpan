package app.filemanager.service

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.DatabaseReady
import app.filemanager.utils.PathUtils

actual class DriverFactory {
    actual fun createDriver(): SqlDriver {
        val databaseName = "file_manager.db"
        val basePath = PathUtils.getAppPath()
        val driver = NativeSqliteDriver(
            FileManagerDatabase.Schema,
            databaseName,
            onConfiguration = { config ->
                config.copy(extendedConfig = config.extendedConfig.copy(basePath = basePath))
            }
        )
        DatabaseReady.markReady()
        return driver
    }
}
