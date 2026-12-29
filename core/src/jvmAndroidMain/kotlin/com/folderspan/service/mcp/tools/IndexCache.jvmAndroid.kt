package com.folderspan.service.mcp.tools

import com.folderspan.editor.EDITOR_LINE_INDEX_CACHE_DIRECTORY
import com.folderspan.editor.EditorIndexActivity
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SecureDirectoryStream
import java.nio.file.attribute.BasicFileAttributeView

internal actual fun indexCache(): IndexCache? {
    val root = Paths.get(PathUtils.getCachePath())
    return try {
        Files.newDirectoryStream(root).use { if (it is SecureDirectoryStream<*>) LocalIndexCache(root) else null }
    } catch (_: Exception) { null }
}

internal class LocalIndexCache(private val root: Path) : IndexCache {
    private val allowed = Regex("[0-9]+_(?:none|-?[0-9]+)_[a-fA-F0-9]*_[a-zA-Z0-9_]+\\.fsli")

    private fun <T> inDirectory(block: (SecureDirectoryStream<Path>) -> T): T {
        if (root.toRealPath() != root.toAbsolutePath().normalize()) unsupported()
        return Files.newDirectoryStream(root).use { directory ->
            val cache = directory as? SecureDirectoryStream<Path> ?: unsupported()
            cache.newDirectoryStream(root.fileSystem.getPath(EDITOR_LINE_INDEX_CACHE_DIRECTORY), NOFOLLOW_LINKS).use(block)
        }
    }

    private fun unsupported(): Nothing = throw McpAutomationException("unsupported", "secure cache cleanup unavailable")

    private fun SecureDirectoryStream<Path>.inspectFile(name: Path): IndexCacheEntry? {
        if (!allowed.matches(name.toString())) return null
        val attrs = getFileAttributeView(name, BasicFileAttributeView::class.java, NOFOLLOW_LINKS).readAttributes()
        if (!attrs.isRegularFile) return null
        val key = attrs.fileKey() ?: unsupported()
        return IndexCacheEntry(name.toString(), "$key/${attrs.creationTime()}/${attrs.lastModifiedTime()}", attrs.size())
    }

    override suspend fun inspect(): List<IndexCacheEntry> = withContext(Dispatchers.IO) {
        try {
            inDirectory { directory ->
                val entries = directory.asSequence().mapNotNull { directory.inspectFile(it.fileName) }.take(1025).toList()
                if (entries.size > 1024) unsupported()
                entries.sortedBy { it.name }
            }
        } catch (_: NoSuchFileException) { emptyList() }
    }

    override suspend fun remove(entry: IndexCacheEntry): Boolean = withContext(Dispatchers.IO) {
        EditorIndexActivity.ifIdle(entry.name.removeSuffix(".fsli")) {
            try {
                inDirectory { directory ->
                    val name = root.fileSystem.getPath(entry.name)
                    if (directory.inspectFile(name) != entry) return@inDirectory false
                    directory.deleteFile(name)
                    true
                }
            } catch (_: NoSuchFileException) { false }
        } ?: false
    }
}
