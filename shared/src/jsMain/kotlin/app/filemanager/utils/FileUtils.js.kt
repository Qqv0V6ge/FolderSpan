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

    actual fun deleteFile(path: String): Result<Boolean> {
        val result = WebInMemoryFileStore.delete(path)
        if (result.getOrDefault(false)) {
            WebFileSystemApiStore.delete(path)
        }
        return result
    }

    actual fun totalSpace(path: String): Long = 0L

    actual fun freeSpace(path: String): Long = 0L

    actual fun createFolder(path: String): Result<Boolean> {
        val result = WebInMemoryFileStore.createDirectory(path)
        if (result.getOrDefault(false)) {
            WebFileSystemApiStore.ensureDirectory(path)
        }
        return result
    }

    actual fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        val result = WebInMemoryFileStore.rename(path, oldName, newName)
        if (result.getOrDefault(false)) {
            WebFileSystemApiStore.rename(path, oldName, newName)
        }
        return result
    }

    actual fun readFile(path: String): Result<ByteArray> {
        WebFileSystemApiStore.requestRead(path)
        WebFileSystemApiStore.readCached(path)?.let { item ->
            return Result.success(item)
        }

        val memoryResult = WebInMemoryFileStore.readFile(path)
        if (memoryResult.isSuccess) {
            val bytes = memoryResult.getOrNull() ?: byteArrayOf()
            WebFileSystemApiStore.cacheAndPersist(path, bytes)
            return Result.success(bytes)
        }

        val message = memoryResult.exceptionOrNull()?.message.orEmpty()
        return if (message.contains("仅有元数据")) {
            Result.failure(Exception("文件正在通过 File System API 加载，请稍后重试"))
        } else {
            memoryResult
        }
    }

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> {
        if (start < 0 || end < start) return Result.failure(Exception("无效的范围"))
        val bytes = readFile(path).getOrElse { item -> return Result.failure(item) }
        if (end > bytes.size.toLong()) return Result.failure(Exception("无效的范围"))
        return Result.success(bytes.copyOfRange(start.toInt(), end.toInt()))
    }

    actual fun readFileChunks(path: String, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flow {
        if (chunkSize <= 0L || chunkSize > Int.MAX_VALUE.toLong()) {
            emit(Result.failure(Exception("无效的块大小")))
            return@flow
        }
        val allBytes = readFile(path).getOrElse { item ->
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

    actual fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> {
        val result = WebInMemoryFileStore.writeBytes(path, fileSize, data, offset)
        if (result.getOrDefault(false)) {
            WebFileSystemApiStore.persistLocalFile(
                path = path,
                fileSize = fileSize,
                data = data,
                offset = offset
            )
            WebInMemoryFileStore.readFile(path).getOrNull()?.let { bytes ->
                WebFileSystemApiStore.cacheAndPersist(path, bytes)
            }
        }
        return result
    }

    actual fun createFile(path: String): Result<Boolean> {
        val result = WebInMemoryFileStore.createFile(path)
        if (result.getOrDefault(false)) {
            WebFileSystemApiStore.cacheAndPersist(path, byteArrayOf())
        }
        return result
    }

    actual fun readFileLines(path: String): List<String> {
        val bytes = readFile(path).getOrNull() ?: return emptyList()
        val content = runCatching { bytes.decodeToString() }.getOrNull() ?: return emptyList()
        return content.split("\n")
    }

    actual fun appendToFile(path: String, content: String) {
        WebInMemoryFileStore.appendToFile(path, content)
        WebInMemoryFileStore.readFile(path).getOrNull()?.let { bytes ->
            WebFileSystemApiStore.cacheAndPersist(path, bytes)
        }
    }
}
