@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.folderspan.utils

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.S_IFLNK
import platform.posix.S_IFMT
import platform.posix.chmod
import platform.posix.chown
import platform.posix.lstat
import platform.posix.stat

internal actual fun copyLocalFileAccessMetadata(
    sourcePath: String,
    targetPath: String,
): Result<Unit> = runCatching {
    memScoped {
        val source = alloc<stat>()
        val target = alloc<stat>()
        require(lstat(sourcePath, source.ptr) == 0 && lstat(targetPath, target.ptr) == 0)
        require(source.st_mode.toInt() and S_IFMT != S_IFLNK)
        require(target.st_mode.toInt() and S_IFMT != S_IFLNK)
        require(chmod(targetPath, (source.st_mode.toInt() and 0xFFF).toUShort()) == 0)
        require(chown(targetPath, source.st_uid, source.st_gid) == 0)
    }
}
