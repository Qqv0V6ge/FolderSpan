package com.folderspan.ui.state.file

import app.cash.sqldelight.db.SqlDriver
import com.folderspan.download.db.DownloadDatabase
import okio.FileSystem
import okio.Path

import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.folderspan.androidContext

internal actual fun openDownloadDatabaseDriver(directory: Path): SqlDriver {
    FileSystem.SYSTEM.createDirectories(directory)
    return AndroidSqliteDriver(DownloadDatabase.Schema, androidContext(), (directory / DOWNLOAD_DATABASE_NAME).toString())
}
