package com.folderspan.ui.state.file

import app.cash.sqldelight.db.SqlDriver
import okio.Path

internal actual fun openDownloadDatabaseDriver(directory: Path): SqlDriver =
    error("Managed download storage requires a native host")
