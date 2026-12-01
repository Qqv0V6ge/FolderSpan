package com.folderspan.ui.state.file

import app.cash.sqldelight.db.SqlDriver
import com.folderspan.ui.state.main.TaskRuntimeStoreLock
import okio.Path

internal const val DOWNLOAD_DATABASE_NAME = "downloads.db"

internal expect fun openDownloadDatabaseDriver(directory: Path): SqlDriver

internal data class UrlDownloadRecordPage(val records: List<UrlDownloadRecord>, val nextCursor: Long?)

internal fun String.downloadSearchKey(): String = map { it.uppercaseChar().lowercaseChar() }.joinToString("")

internal object DownloadDatabaseLock {
    private val lock = TaskRuntimeStoreLock()

    fun <T> withLock(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
