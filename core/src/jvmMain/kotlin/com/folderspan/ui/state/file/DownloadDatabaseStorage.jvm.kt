package com.folderspan.ui.state.file

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.folderspan.download.db.DownloadDatabase
import okio.FileSystem
import okio.Path

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.utils.restrictOwnerOnlyPath
import java.nio.file.Paths

internal actual fun openDownloadDatabaseDriver(directory: Path): SqlDriver {
    FileSystem.SYSTEM.createDirectories(directory)
    restrictOwnerOnlyPath(Paths.get(directory.toString()), directory = true)
    val path = directory / DOWNLOAD_DATABASE_NAME
    val driver = JdbcSqliteDriver("jdbc:sqlite:$path")
    try {
        DownloadDatabase(driver).transaction {
            val version = driver.executeQuery(null, "PRAGMA user_version", { cursor ->
                check(cursor.next().value)
                QueryResult.Value(checkNotNull(cursor.getLong(0)))
            }, 0).value
            check(version <= DownloadDatabase.Schema.version)
            if (version != DownloadDatabase.Schema.version) {
                if (version == 0L) DownloadDatabase.Schema.create(driver)
                else DownloadDatabase.Schema.migrate(driver, version, DownloadDatabase.Schema.version)
                driver.execute(null, "PRAGMA user_version = ${DownloadDatabase.Schema.version}", 0)
            }
        }
        restrictOwnerOnlyPath(Paths.get(path.toString()), directory = false)
        return driver
    } catch (error: Throwable) {
        driver.close()
        throw error
    }
}
