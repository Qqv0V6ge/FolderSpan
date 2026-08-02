package com.folderspan.utils

internal actual fun copyLocalFileAccessMetadata(
    sourcePath: String,
    targetPath: String,
): Result<Unit> = Result.success(Unit)
