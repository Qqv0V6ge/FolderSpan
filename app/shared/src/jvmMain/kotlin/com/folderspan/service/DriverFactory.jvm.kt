package com.folderspan.service

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.cleanup.resolveDesktopApplicationDataDirectory
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.utils.DatabaseReady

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

    private fun resolveDatabaseFile() =
        resolveDesktopApplicationDataDirectory()
            .resolve("folderspan.db")
            .toFile()
}
