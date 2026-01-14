package app.filemanager.utils

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

@Suppress("UNUSED_PARAMETER")
actual object FileUtils {
    private fun failureBoolean(): Result<Boolean> =
        Result.failure(UnsupportedOperationException("Web 平台不支持文件操作"))

    private fun failureFileSimpleInfo(): Result<FileSimpleInfo> =
        Result.failure(UnsupportedOperationException("Web 平台不支持文件操作"))

    private fun failureFileInfo(): Result<FileInfo> =
        Result.failure(UnsupportedOperationException("Web 平台不支持文件操作"))

    private fun failureBytes(): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("Web 平台不支持文件操作"))

    actual fun getFile(path: String): Result<FileSimpleInfo> = failureFileSimpleInfo()

    actual fun getFile(path: String, fileName: String): Result<FileSimpleInfo> = failureFileSimpleInfo()

    actual fun getFileInfo(path: String): Result<FileInfo> = failureFileInfo()

    actual fun openFile(file: String) {}

    actual fun deleteFile(path: String): Result<Boolean> {
        val normalized = path.trim()
        if (normalized.isEmpty()) {
            return Result.failure(Exception("找不到文件"))
        }
        if (!WebInMemoryFileStore.exists(normalized)) {
            return Result.failure(Exception("找不到文件"))
        }
        WebInMemoryFileStore.deleteDirectory(normalized)
        return Result.success(true)
    }

    actual fun totalSpace(path: String): Long = 0L

    actual fun freeSpace(path: String): Long = 0L

    actual fun createFolder(path: String): Result<Boolean> = failureBoolean()

    actual fun rename(path: String, oldName: String, newName: String): Result<Boolean> = failureBoolean()

    actual fun readFile(path: String): Result<ByteArray> = failureBytes()

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> = failureBytes()

    actual fun readFileChunks(path: String, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flow {
        emit(Result.failure(UnsupportedOperationException("Web 平台不支持文件操作")))
    }

    actual fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> = failureBoolean()

    actual fun createFile(path: String): Result<Boolean> = failureBoolean()

    actual fun readFileLines(path: String): List<String> = emptyList()

    actual fun appendToFile(path: String, content: String) {}
}
