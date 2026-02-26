package app.filemanager.utils

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

@Suppress("UNUSED_PARAMETER")
actual object FileUtils {
    actual fun getFile(path: String): Result<FileSimpleInfo> = WebInMemoryFileStore.get(path)

    actual fun getFile(path: String, fileName: String): Result<FileSimpleInfo> {
        val fullPath = if (path.endsWith("/")) "$path$fileName" else "$path/$fileName"
        return WebInMemoryFileStore.get(fullPath)
    }

    actual fun getFileInfo(path: String): Result<FileInfo> = WebInMemoryFileStore.getInfo(path)

    actual fun openFile(file: String) {}

    actual fun deleteFile(path: String): Result<Boolean> = WebInMemoryFileStore.delete(path)

    actual fun totalSpace(path: String): Long = 0L

    actual fun freeSpace(path: String): Long = 0L

    actual fun createFolder(path: String): Result<Boolean> = WebInMemoryFileStore.createDirectory(path)

    actual fun rename(path: String, oldName: String, newName: String): Result<Boolean> =
        WebInMemoryFileStore.rename(path, oldName, newName)

    actual fun readFile(path: String): Result<ByteArray> = WebInMemoryFileStore.readFile(path)

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> =
        WebInMemoryFileStore.readFileRange(path, start, end)

    actual fun readFileChunks(path: String, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flow {
        if (chunkSize <= 0L || chunkSize > Int.MAX_VALUE.toLong()) {
            emit(Result.failure(Exception("无效的块大小")))
            return@flow
        }
        val allBytes = WebInMemoryFileStore.readFile(path).getOrElse { item ->
            emit(Result.failure(item))
            return@flow
        }
        if (allBytes.isEmpty()) {
            emit(Result.success(0L to byteArrayOf()))
            return@flow
        }
        val bufferSize = chunkSize.toInt()
        var index = 0L
        var offset = 0
        while (offset < allBytes.size) {
            val end = minOf(offset + bufferSize, allBytes.size)
            emit(Result.success(index to allBytes.copyOfRange(offset, end)))
            offset = end
            index++
        }
    }

    actual fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> =
        WebInMemoryFileStore.writeBytes(path, fileSize, data, offset)

    actual fun createFile(path: String): Result<Boolean> = WebInMemoryFileStore.createFile(path)

    actual fun readFileLines(path: String): List<String> = WebInMemoryFileStore.readFileLines(path)

    actual fun appendToFile(path: String, content: String) {
        WebInMemoryFileStore.appendToFile(path, content)
    }
}
