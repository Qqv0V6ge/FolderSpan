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

    actual fun readFile(path: String): Result<ByteArray> = withFileIoWakeLock("readFile:$path") {
        WebFileSystemApiStore.requestRead(path)
        WebFileSystemApiStore.readCached(path)?.let { item ->
            return@withFileIoWakeLock Result.success(item)
        }

        val memoryResult = WebInMemoryFileStore.readFile(path)
        if (memoryResult.isSuccess) {
            val bytes = memoryResult.getOrNull() ?: byteArrayOf()
            WebFileSystemApiStore.cacheAndPersist(path, bytes)
            return@withFileIoWakeLock Result.success(bytes)
        }

        val message = memoryResult.exceptionOrNull()?.message.orEmpty()
        if (message.contains("仅有元数据")) {
            Result.failure(Exception("文件仅保存在本地，不在内存中"))
        } else {
            memoryResult
        }
    }

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> =
        withFileIoWakeLock("readFileRange:$path") {
            if (start < 0 || end < start) return@withFileIoWakeLock Result.failure(Exception("无效的范围"))
            val bytes = readFile(path).getOrElse { item -> return@withFileIoWakeLock Result.failure(item) }
            if (end > bytes.size.toLong()) return@withFileIoWakeLock Result.failure(Exception("无效的范围"))
            Result.success(bytes.copyOfRange(start.toInt(), end.toInt()))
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
    }.withFileIoWakeLock("readFileChunks:$path")

    actual suspend fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> =
        withFileIoWakeLockSuspend("writeBytes:$path") {
            val result = WebInMemoryFileStore.writeBytesMetadataOnly(path, fileSize, data.size, offset)
            if (result.getOrDefault(false)) {
                WebFileSystemApiStore.persistLocalFile(
                    path = path,
                    fileSize = fileSize,
                    data = data,
                    offset = offset
                )
            }
            result
        }

    actual fun createFile(path: String): Result<Boolean> = withFileIoWakeLock("createFile:$path") {
        val result = WebInMemoryFileStore.createFile(path)
        if (result.getOrDefault(false)) {
            WebFileSystemApiStore.cacheAndPersist(path, byteArrayOf())
        }
        result
    }

    actual fun readFileLines(path: String): List<String> {
        val bytes = readFile(path).getOrElse { item -> throw item }
        val content = runCatching { bytes.decodeToString() }.getOrElse { item ->
            throw Exception(item.message ?: "读取文件失败", item)
        }
        return content.split("\n")
    }

    actual fun appendToFile(path: String, content: String) = withFileIoWakeLock("appendToFile:$path") {
        WebInMemoryFileStore.appendToFile(path, content).getOrElse { item -> throw item }
        val bytes = WebInMemoryFileStore.readFile(path).getOrElse { item -> throw item }
        WebFileSystemApiStore.cacheAndPersist(path, bytes)
    }
}
