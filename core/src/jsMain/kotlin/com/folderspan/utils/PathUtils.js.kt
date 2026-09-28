package com.folderspan.utils

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.service.webui.WebUiAttachment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

actual object PathUtils {
    actual fun getFileAndFolder(permission: FileAccessPermission, path: String): Result<List<FileSimpleInfo>> =
        unsupportedBrowserFileOperation(permission)

    actual fun getFileAndFolderWithIssues(permission: FileAccessPermission, path: String): Result<FileListingResult> =
        unsupportedBrowserFileOperation(permission)

    actual fun isSymbolicLink(permission: FileAccessPermission, path: String): Boolean = false

    actual fun isPathWithinRoot(
        permission: FileAccessPermission,
        rootPath: String,
        targetPath: String,
        allowNonExistentLeaf: Boolean,
    ): Boolean = false

    actual fun resolveCanonicalPath(
        permission: FileAccessPermission,
        path: String,
        allowNonExistentLeaf: Boolean,
    ): String? = null

    actual fun getAppPath(): String = "/"
    actual fun getHomePath(): String = WebUiAttachment.homePath.ifBlank { "/" }
    actual fun getCachePath(): String = WebUiAttachment.cachePath.ifBlank { "/tmp" }
    actual fun getPathSeparator(): String = WebUiAttachment.pathSeparator.ifBlank { "/" }

    actual fun getRootPaths(permission: FileAccessPermission): Result<List<PathInfo>> =
        if (hasFileAccess(permission)) Result.success(WebUiAttachment.rootPaths) else deniedFileAccessResult()

    actual fun traverse(permission: FileAccessPermission, path: String): Flow<Result<List<FileSimpleInfo>>> =
        flowOf(unsupportedBrowserFileOperation(permission))

    actual fun exists(permission: FileAccessPermission, path: String): Boolean = false

    actual fun createDirectoryIfNotExists(permission: FileAccessPermission, path: String): Unit =
        rejectBrowserFileOperation(permission)

    actual fun deleteDirectory(permission: FileAccessPermission, path: String): Unit =
        rejectBrowserFileOperation(permission)
}

private fun <T> unsupportedBrowserFileOperation(permission: FileAccessPermission): Result<T> =
    if (hasFileAccess(permission)) {
        Result.failure(UnsupportedOperationException(BROWSER_FILE_OPERATION_MESSAGE))
    } else {
        deniedFileAccessResult()
    }

private fun rejectBrowserFileOperation(permission: FileAccessPermission): Nothing {
    requireFileAccess(permission)
    throw UnsupportedOperationException(BROWSER_FILE_OPERATION_MESSAGE)
}

private const val BROWSER_FILE_OPERATION_MESSAGE =
    "Browser file operations must be executed by the attached runtime"
