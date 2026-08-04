package com.folderspan.utils

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import kotlinx.coroutines.flow.Flow

actual object PathUtils {
    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> =
        WebInMemoryFileStore.list(path)

    actual fun getFileAndFolderWithIssues(path: String): Result<FileListingResult> =
        WebInMemoryFileStore.list(path).map { entries -> FileListingResult(entries = entries) }

    actual fun isSymbolicLink(path: String): Boolean = false

    actual fun isPathWithinRoot(
        rootPath: String,
        targetPath: String,
        allowNonExistentLeaf: Boolean,
    ): Boolean {
        val root = normalizePathForSecurityBoundary(rootPath, "/") ?: return false
        val target = normalizePathForSecurityBoundary(targetPath, "/") ?: return false
        if (!isPathInsideRootLexically(root, target, "/") || !WebInMemoryFileStore.exists(root)) return false
        if (WebInMemoryFileStore.exists(target)) return true
        if (!allowNonExistentLeaf || target == root) return false
        val parent = target.substringBeforeLast('/', missingDelimiterValue = "/").ifEmpty { "/" }
        return WebInMemoryFileStore.exists(parent)
    }

    actual fun getAppPath(): String = "/"

    actual fun getHomePath(): String = "/"

    actual fun getCachePath(): String = "/tmp"

    actual fun getPathSeparator(): String = "/"

    actual fun getRootPaths(): Result<List<PathInfo>> =
        Result.success(listOf(PathInfo("/", 0, 0)))

    actual fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> =
        WebInMemoryFileStore.traverse(path)

    actual fun exists(path: String): Boolean = WebInMemoryFileStore.exists(path)

    actual fun createDirectoryIfNotExists(path: String) {
        WebInMemoryFileStore.ensureDirectory(path).getOrElse { item ->  throw item }
    }

    actual fun deleteDirectory(path: String) {
        WebInMemoryFileStore.deleteDirectory(path).getOrElse { item ->  throw item }
    }
}
