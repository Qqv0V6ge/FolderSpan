package com.folderspan.utils

import android.system.Os

internal actual fun copyLocalFileAccessMetadata(
    sourcePath: String,
    targetPath: String,
): Result<Unit> = runCatching {
    val source = Os.lstat(sourcePath)
    val target = Os.lstat(targetPath)
    require(source.st_mode and android.system.OsConstants.S_IFMT != android.system.OsConstants.S_IFLNK)
    require(target.st_mode and android.system.OsConstants.S_IFMT != android.system.OsConstants.S_IFLNK)
    Os.chmod(targetPath, source.st_mode and 0xFFF)
    Os.chown(targetPath, source.st_uid, source.st_gid)
}
