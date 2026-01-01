package app.filemanager.service

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.DatabaseReady
import app.filemanager.utils.PathUtils
import platform.Foundation.NSFileManager

actual class DriverFactory {
    actual fun createDriver(): SqlDriver {
        val databasePath = "${PathUtils.getAppPath()}/file_manager.db"
        val driver = NativeSqliteDriver(FileManagerDatabase.Schema, databasePath)
        if (!NSFileManager.defaultManager.fileExistsAtPath(databasePath)) {
            FileManagerDatabase.Schema.create(driver)
        }
        DatabaseReady.markReady()
        return driver
    }
}
