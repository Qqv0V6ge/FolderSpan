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
            Result.failure(Exception("文件仅保存在本地，不在内存中"))
        } else {
            memoryResult
        }
    }

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> =
        run {
            if (start < 0 || end < start) return@run Result.failure(Exception("无效的范围"))
            val bytes = readFile(path).getOrElse { item -> return@run Result.failure(item) }
            if (end > bytes.size.toLong()) return@run Result.failure(Exception("无效的范围"))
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
    }

    actual fun readFileRangeChunks(
        path: String,
        start: Long,
        end: Long,
        chunkSize: Long
    ): Flow<Result<Pair<Long, ByteArray>>> = flow {
        if (chunkSize <= 0L || chunkSize > Int.MAX_VALUE.toLong() || start < 0L || end < start) {
            emit(Result.failure(Exception("无效的范围")))
            return@flow
        }
        val allBytes = readFile(path).getOrElse { item ->
            emit(Result.failure(item))
            return@flow
        }
        if (end > allBytes.size.toLong()) {
            emit(Result.failure(Exception("无效的范围")))
            return@flow
        }
        var offset = start
        while (offset < end) {
            val nextOffset = minOf(offset + chunkSize, end)
            emit(Result.success(offset to allBytes.copyOfRange(offset.toInt(), nextOffset.toInt())))
            offset = nextOffset
        }
    }

    actual suspend fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> =
        run {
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

    actual suspend fun writeByteRanges(
        path: String,
        fileSize: Long,
        ranges: Flow<Pair<Long, ByteArray>>,
        onRangeWritten: suspend (offset: Long, bytesWritten: Int) -> Unit
    ): Result<Boolean> {
        return runCatching {
            ranges.collect { (offset, data) ->
                val result = writeBytes(path, fileSize, data, offset)
                if (result.isFailure || !result.getOrDefault(false)) {
                    throw (result.exceptionOrNull() ?: Exception("写入失败"))
                }
                onRangeWritten(offset, data.size)
            }
            true
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(it) }
        )
    }

    actual suspend fun writeByteStream(
        path: String,
        fileSize: Long,
        startOffset: Long,
        expectedBytes: Long,
        bufferSize: Int,
        readNext: suspend (buffer: ByteArray, length: Int) -> Int,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit
    ): Result<Boolean> {
        return runCatching {
            if (startOffset < 0L || expectedBytes < 0L || startOffset + expectedBytes > fileSize) {
                throw IllegalArgumentException("写入范围无效")
            }
            val buffer = ByteArray(bufferSize.coerceAtLeast(1))
            var remaining = expectedBytes
            var offset = startOffset
            while (remaining > 0L) {
                val read = readNext(buffer, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) {
                    throw IllegalStateException("文件字节流提前结束")
                }
                if (read == 0) continue
                val result = writeBytes(path, fileSize, buffer.copyOf(read), offset)
                if (result.isFailure || !result.getOrDefault(false)) {
                    throw (result.exceptionOrNull() ?: Exception("写入失败"))
                }
                onBytesWritten(offset, read)
                offset += read
                remaining -= read
            }
            true
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(it) }
        )
    }

    actual fun createFile(path: String): Result<Boolean> {
        val result = WebInMemoryFileStore.createFile(path)
        if (result.getOrDefault(false)) {
            WebFileSystemApiStore.cacheAndPersist(path, byteArrayOf())
        }
        return result
    }

    actual fun readFileLines(path: String): List<String> {
        val bytes = readFile(path).getOrElse { item -> throw item }
        val content = runCatching { bytes.decodeToString() }.getOrElse { item ->
            throw Exception(item.message ?: "读取文件失败", item)
        }
        return content.split("\n")
    }

    actual fun appendToFile(path: String, content: String) {
        WebInMemoryFileStore.appendToFile(path, content).getOrElse { item -> throw item }
        val bytes = WebInMemoryFileStore.readFile(path).getOrElse { item -> throw item }
        WebFileSystemApiStore.cacheAndPersist(path, bytes)
    }
}
