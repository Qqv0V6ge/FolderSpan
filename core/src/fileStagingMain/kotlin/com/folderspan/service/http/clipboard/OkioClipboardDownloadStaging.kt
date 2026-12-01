package com.folderspan.service.http.clipboard

import com.folderspan.utils.PathUtils
import okio.FileSystem
import okio.Path.Companion.toPath

internal class OkioClipboardDownloadStagingFactory(
    private val fileSystem: FileSystem,
    private val cacheRoot: () -> String = PathUtils::getCachePath,
) : ClipboardDownloadStagingFactory {
    override suspend fun create(): ClipboardDownloadStagingBatch {
        val id = newClipboardStagingId()
        val separator = PathUtils.getPathSeparator()
        val root = listOf(cacheRoot().trimEnd('/', '\\'), "clipboard-url-download", id)
            .filter(String::isNotBlank)
            .joinToString(separator)
            .toPath()
        fileSystem.createDirectories(root)
        return OkioClipboardDownloadStagingBatch(id, root, fileSystem)
    }
}
