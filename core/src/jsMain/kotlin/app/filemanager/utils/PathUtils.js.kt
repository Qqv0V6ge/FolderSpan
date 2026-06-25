package app.filemanager.utils

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import kotlinx.coroutines.flow.Flow

actual object PathUtils {
    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> =
        WebInMemoryFileStore.list(path)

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
