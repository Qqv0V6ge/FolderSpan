package com.folderspan.ui.state.file

import com.folderspan.service.network.StorageContentFileProtection
import com.folderspan.service.http.clipboard.ClipboardBackgroundRangeFiles
import okio.Path

internal actual fun withPlatformDownloadExecution(manager: UrlDownloadManager, queue: UrlDownloadQueue): UrlDownloadManager = manager

internal actual fun platformBackgroundRangeFiles(execution: UrlDownloadExecution): ClipboardBackgroundRangeFiles? = null

internal actual fun createDownloadPublicationTempFile(directory: Path): Path =
    StorageContentFileProtection.createPrivateTempFile(directory, ".folderspan-download-")

internal actual fun publishNewDownloadFile(source: Path, destination: Path): Boolean =
    StorageContentFileProtection.linkWithoutReplacing(source, destination)
