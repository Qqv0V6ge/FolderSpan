package com.folderspan.ui.state.main

import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils

internal actual object LocalTaskArtifacts {
    actual val supported: Boolean = false
    actual fun create(path: String, directory: Boolean, cacheArtifact: Boolean): LocalTaskArtifactIdentity = error("ownership_unverified")
    actual fun inspect(path: String, cacheArtifact: Boolean): LocalTaskArtifactIdentity? = error("ownership_unverified")
    actual fun deliver(path: String, finalPath: String, identity: String): Unit = error("ownership_unverified")
    actual fun delete(path: String, identity: String, fingerprint: String, directory: Boolean, cacheArtifact: Boolean): Unit = error("ownership_unverified")
}

internal actual fun replaceTaskCleanupFile(path: String, content: String) {
    val temporary = "$path.tmp"
    if (PathUtils.exists(FileAccessPermission.Allowed, temporary)) {
        FileUtils.deleteFile(FileAccessPermission.Allowed, temporary).getOrThrow()
    }
    FileUtils.createFile(FileAccessPermission.Allowed, temporary).getOrThrow()
    FileUtils.appendToFile(FileAccessPermission.Allowed, temporary, content)
    if (PathUtils.exists(FileAccessPermission.Allowed, path)) {
        FileUtils.deleteFile(FileAccessPermission.Allowed, path).getOrThrow()
    }
    check(FileUtils.rename(FileAccessPermission.Allowed, path.substringBeforeLast(PathUtils.getPathSeparator()),
        temporary.substringAfterLast(PathUtils.getPathSeparator()), path.substringAfterLast(PathUtils.getPathSeparator())).getOrThrow())
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun taskCleanupPathExists(path: String): Boolean {
    if (platform.posix.access(path, platform.posix.F_OK) == 0) return true
    check(platform.posix.errno == platform.posix.ENOENT || platform.posix.errno == platform.posix.ENOTDIR) { "journal_unreadable" }
    return false
}
