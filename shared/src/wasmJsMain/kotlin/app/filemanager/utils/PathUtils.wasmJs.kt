package app.filemanager.utils

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal actual object PathUtils {
    private fun unsupportedList(): Result<List<FileSimpleInfo>> =
        Result.failure(UnsupportedOperationException("Web 平台不支持文件系统访问"))

    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> = unsupportedList()

    actual fun getAppPath(): String = "/"

    actual fun getHomePath(): String = "/"

    actual fun getCachePath(): String = "/tmp"

    actual fun getPathSeparator(): String = "/"

    actual fun getRootPaths(): Result<List<PathInfo>> =
        Result.success(listOf(PathInfo("/", 0, 0)))

    actual fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> = flow {
        emit(unsupportedList())
    }

    actual fun exists(path: String): Boolean = false

    actual fun createDirectoryIfNotExists(path: String) = Unit

    actual fun deleteDirectory(path: String) = Unit
}
