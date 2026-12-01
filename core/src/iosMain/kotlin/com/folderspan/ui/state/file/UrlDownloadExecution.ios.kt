package com.folderspan.ui.state.file

import com.folderspan.service.network.StorageContentFileProtection
import okio.Path

internal actual fun withPlatformDownloadExecution(manager: UrlDownloadManager, queue: UrlDownloadQueue): UrlDownloadManager =
    object : UrlDownloadManager by manager {
        override suspend fun onClientClosed() = Unit
    }

internal actual fun createDownloadPublicationTempFile(directory: Path): Path =
    StorageContentFileProtection.createPrivateTempFile(directory, ".folderspan-download-")

internal actual fun publishNewDownloadFile(source: Path, destination: Path): Boolean =
    StorageContentFileProtection.linkWithoutReplacing(source, destination)
