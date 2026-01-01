package app.filemanager.service

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.PathUtils
import app.filemanager.utils.DatabaseReady
import java.io.File
import java.util.Locale

actual class DriverFactory {
    actual fun createDriver(): SqlDriver {
        val dbFile = resolveDatabaseFile()
        dbFile.parentFile?.mkdirs()
        val driver: SqlDriver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
        if (!dbFile.exists()) {
            FileManagerDatabase.Schema.create(driver)
        }
        DatabaseReady.markReady()
        return driver
    }

    private fun resolveDatabaseFile(): File {
        val osName = System.getProperty("os.name").lowercase(Locale.US)
        val home = PathUtils.getHomePath()
        val baseDir = when {
            osName.contains("mac") -> File(home, "Library/Application Support/FileManager")
            osName.contains("win") -> File(System.getenv("APPDATA") ?: home, "FileManager")
            else -> File(home, ".local/share/FileManager")
        }
        return File(baseDir, "file_manager.db")
    }
}
