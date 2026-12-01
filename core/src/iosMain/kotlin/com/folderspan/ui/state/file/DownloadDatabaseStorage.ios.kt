package com.folderspan.ui.state.file

import app.cash.sqldelight.db.SqlDriver
import com.folderspan.download.db.DownloadDatabase
import okio.FileSystem
import okio.Path

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.folderspan.utils.iosApplicationSupportRoot
import com.folderspan.utils.protectIosPrivatePath

internal actual fun openDownloadDatabaseDriver(directory: Path): SqlDriver {
    val root = iosApplicationSupportRoot(checkNotNull(directory.parent)) / "download-database"
    FileSystem.SYSTEM.createDirectories(root)
    protectIosPrivatePath(root.toString())
    return NativeSqliteDriver(DownloadDatabase.Schema, DOWNLOAD_DATABASE_NAME, onConfiguration = { config ->
        config.copy(extendedConfig = config.extendedConfig.copy(basePath = root.toString()))
    })
}
