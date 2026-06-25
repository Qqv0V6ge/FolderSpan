package app.filemanager.service

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.filemanager.androidContext
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.DatabaseReady

actual class DriverFactory {
    actual fun createDriver(): SqlDriver {
        val driver = AndroidSqliteDriver(FileManagerDatabase.Schema, androidContext(), "file_manager.db")
        DatabaseReady.markReady()
        return driver
    }
}
