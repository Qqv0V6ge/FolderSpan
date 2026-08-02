package com.folderspan.service

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.PathUtils
import java.io.File
import java.util.Locale

actual class DriverFactory {
    actual fun createDriver(): SqlDriver {
        val dbFile = resolveDatabaseFile()
        dbFile.parentFile?.mkdirs()
        val driver: SqlDriver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
        if (!dbFile.exists()) {
            FolderSpanDatabase.Schema.create(driver)
        }
        DatabaseReady.markReady()
        return driver
    }

    private fun resolveDatabaseFile(): File {
        val osName = System.getProperty("os.name").lowercase(Locale.US)
        val home = PathUtils.getHomePath()
        val baseDir = when {
            osName.contains("mac") -> File(home, "Library/Application Support/FolderSpan")
            osName.contains("win") -> File(System.getenv("APPDATA") ?: home, "FolderSpan")
            else -> File(home, ".local/share/FolderSpan")
        }
        return File(baseDir, "folderspan.db")
    }
}
