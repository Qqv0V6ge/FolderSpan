package com.folderspan.security

import com.folderspan.data.file.FileSimpleInfo

private object UnsupportedBrowserHandleBoundLocalPathAccess : HandleBoundLocalPathAccess {
    private fun <T> unavailable(): Result<T> = Result.failure(handleBoundUnavailable("JavaScript"))

    override fun openRead(destination: ContainedDestination): Result<HandleBoundLocalReadHandle> = unavailable()
    override fun fileInfo(destination: ContainedDestination): Result<FileSimpleInfo> = unavailable()
    override fun list(destination: ContainedDestination): Result<List<FileSimpleInfo>> = unavailable()
    override fun exists(destination: ContainedDestination): Result<Boolean> = unavailable()
    override fun createDirectories(destination: ContainedDestination): Result<Boolean> = unavailable()
    override fun createFile(destination: ContainedDestination): Result<Boolean> = unavailable()
    override fun writeRange(
        destination: ContainedDestination,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean> = unavailable()
    override fun deleteFile(destination: ContainedDestination): Result<Boolean> = unavailable()
    override fun deleteDirectory(destination: ContainedDestination): Result<Boolean> = unavailable()
    override fun move(
        source: ContainedDestination,
        destination: ContainedDestination,
        replaceExisting: Boolean,
    ): Result<Boolean> = unavailable()
}

internal actual fun platformHandleBoundLocalPathAccess(): HandleBoundLocalPathAccess =
    UnsupportedBrowserHandleBoundLocalPathAccess

internal actual fun platformCanonicalTrustedDirectory(path: String): String = path
