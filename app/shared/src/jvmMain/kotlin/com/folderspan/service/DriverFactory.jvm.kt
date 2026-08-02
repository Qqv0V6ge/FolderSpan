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
        val databaseDirectory = requireNotNull(dbFile.parentFile) { "数据库目录不可用" }
        if (!databaseDirectory.exists() && !databaseDirectory.mkdirs()) {
            throw SecurityException("无法创建数据库目录")
        }
        requireOwnerOnlyPermissions(databaseDirectory, directory = true)
        val existedBeforeOpen = dbFile.exists()
        val driver: SqlDriver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
        if (!existedBeforeOpen) {
            FolderSpanDatabase.Schema.create(driver)
        }
        requireOwnerOnlyPermissions(dbFile, directory = false)
        DatabaseReady.markReady()
        return driver
    }

    private fun requireOwnerOnlyPermissions(file: File, directory: Boolean) {
        val permissionsApplied = file.setReadable(false, false) &&
            file.setWritable(false, false) &&
            file.setExecutable(false, false) &&
            file.setReadable(true, true) &&
            file.setWritable(true, true) &&
            (!directory || file.setExecutable(true, true))
        if (!permissionsApplied) {
            throw SecurityException("无法为数据库${if (directory) "目录" else "文件"}设置仅所有者权限")
        }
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
