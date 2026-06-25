@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.filemanager.utils

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.Foundation.*
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.S_IRGRP
import platform.posix.S_IROTH
import platform.posix.S_IRUSR
import platform.posix.S_IWUSR
import platform.posix.close
import platform.posix.ftruncate
import platform.posix.open
import platform.posix.pread
import platform.posix.pwrite
import platform.posix.stat
import platform.posix.strerror
import platform.posix.timespec

actual object FileUtils {
    private val fileManager = NSFileManager.defaultManager
    private val fileSystem = FileSystem.SYSTEM
    private const val MAX_IN_MEMORY_READ_BYTES = 64L * 1024 * 1024

    actual fun getFile(path: String): Result<FileSimpleInfo> {
        val normalizedPath = path.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            buildFileSimpleInfo(normalizedPath)
        }
    }

    actual fun getFile(path: String, fileName: String): Result<FileSimpleInfo> {
        val fullPath = if (path.endsWith("/")) "$path$fileName" else "$path/$fileName"
        val normalizedPath = fullPath.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            buildFileSimpleInfo(normalizedPath)
        }
    }

    actual fun getFileInfo(path: String): Result<FileInfo> {
        val normalizedPath = path.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            val simple = buildFileSimpleInfo(normalizedPath).getOrElse { item ->  return@withSecurityScopeIfNeeded Result.failure(item) }
            Result.success(
                FileInfo(
                    name = simple.name,
                    description = simple.description,
                    isDirectory = simple.isDirectory,
                    isHidden = simple.isHidden,
                    path = simple.path,
                    mineType = simple.mineType,
                    size = simple.size,
                    permissions = 0,
                    user = "",
                    userGroup = "",
                    createdDate = simple.createdDate,
                    updatedDate = simple.updatedDate,
                    protocol = simple.protocol,
                    protocolId = simple.protocolId
                )
            )
        }
    }

    actual fun openFile(file: String) {
    }

    actual fun deleteFile(path: String): Result<Boolean> {
        val normalizedPath = path.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (!fileManager.fileExistsAtPath(normalizedPath)) {
                return@withSecurityScopeIfNeeded Result.failure(Exception("File not found"))
            }
            memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                val success = fileManager.removeItemAtPath(normalizedPath, error.ptr)
                if (success) {
                    Result.success(true)
                } else {
                    Result.failure(Exception(error.value?.localizedDescription ?: "Delete failed"))
                }
            }
        }
    }

    actual fun totalSpace(path: String): Long = getFileSystemAttribute(path, NSFileSystemSize)

    actual fun freeSpace(path: String): Long = getFileSystemAttribute(path, NSFileSystemFreeSize)

    actual fun createFolder(path: String): Result<Boolean> {
        val normalizedPath = path.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (fileManager.fileExistsAtPath(normalizedPath)) return@withSecurityScopeIfNeeded Result.success(true)
            memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                val success = fileManager.createDirectoryAtPath(
                    normalizedPath,
                    true,
                    attributes = null,
                    error = error.ptr
                )
                if (success) {
                    Result.success(true)
                } else {
                    Result.failure(Exception(error.value?.localizedDescription ?: "Create failed"))
                }
            }
        }
    }

    actual fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        val oldPath = (if (path.endsWith("/")) "$path$oldName" else "$path/$oldName").trim()
        val newPath = (if (path.endsWith("/")) "$path$newName" else "$path/$newName").trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(oldPath) {
            if (!fileManager.fileExistsAtPath(oldPath)) {
                return@withSecurityScopeIfNeeded Result.failure(Exception("Source file not found"))
            }
            if (fileManager.fileExistsAtPath(newPath)) {
                return@withSecurityScopeIfNeeded Result.failure(Exception("Target already exists"))
            }
            memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                val success = fileManager.moveItemAtPath(oldPath, newPath, error.ptr)
                if (success) {
                    Result.success(true)
                } else {
                    Result.failure(Exception(error.value?.localizedDescription ?: "Rename failed"))
                }
            }
        }
    }

    actual fun readFile(path: String): Result<ByteArray> {
        val normalizedPath = path.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (!fileManager.fileExistsAtPath(normalizedPath)) {
                return@withSecurityScopeIfNeeded Result.failure(Exception("File not found"))
            }
            val size = existingFileSize(normalizedPath)
                ?: return@withSecurityScopeIfNeeded Result.failure(Exception("File not found"))
            if (size <= 0L) return@withSecurityScopeIfNeeded Result.success(ByteArray(0))
            if (size > MAX_IN_MEMORY_READ_BYTES) {
                return@withSecurityScopeIfNeeded Result.failure(
                    Exception("文件过大，无法一次性读入内存：${size} bytes，请改用分块读取")
                )
            }
            runCatching {
                fileSystem.source(normalizedPath.toOkioPath()).buffer().use { source ->
                    source.readByteArray()
                }
            }.fold(
                onSuccess = { Result.success(it) },
                onFailure = { Result.failure(mapFileError(it)) }
            )
        }
    }

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> =
        run {
            val normalizedPath = path.trim()
            IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
                if (!fileManager.fileExistsAtPath(normalizedPath)) return@withSecurityScopeIfNeeded Result.failure(Exception("File not found"))
                if (start < 0 || end < start) return@withSecurityScopeIfNeeded Result.failure(Exception("Invalid range"))
                val fileSize = existingFileSize(normalizedPath)
                    ?: return@withSecurityScopeIfNeeded Result.failure(Exception("File not found"))
                if (end > fileSize) return@withSecurityScopeIfNeeded Result.failure(Exception("Invalid range"))
                val length = (end - start).coerceAtLeast(0)
                if (length == 0L) return@withSecurityScopeIfNeeded Result.success(ByteArray(0))
                if (length > Int.MAX_VALUE) return@withSecurityScopeIfNeeded Result.failure(Exception("Range too large"))

                runCatching {
                    readBytesAt(normalizedPath, start, length.toInt())
                }.fold(
                    onSuccess = { Result.success(it) },
                    onFailure = { Result.failure(mapFileError(it)) }
                )
            }
        }

    actual fun readFileChunks(path: String, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flow {
        val normalizedPath = path.trim()
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (!fileManager.fileExistsAtPath(normalizedPath)) {
                emit(Result.failure(Exception("File not found")))
                return@withSecurityScopeIfNeeded
            }
            if (chunkSize <= 0) {
                emit(Result.failure(Exception("Invalid chunk size")))
                return@withSecurityScopeIfNeeded
            }
            if (chunkSize > Int.MAX_VALUE) {
                emit(Result.failure(Exception("Chunk size too large")))
                return@withSecurityScopeIfNeeded
            }

            val bufferSize = chunkSize.toInt()
            val source = try {
                fileSystem.source(normalizedPath.toOkioPath()).buffer()
            } catch (error: Throwable) {
                emit(Result.failure(mapFileError(error)))
                return@withSecurityScopeIfNeeded
            }

            source.use { bufferedSource ->
                var index = 0L
                while (true) {
                    val chunk = try {
                        bufferedSource.readChunkOrNull(bufferSize)
                    } catch (error: Throwable) {
                        emit(Result.failure(mapFileError(error)))
                        return@withSecurityScopeIfNeeded
                    } ?: break
                    emit(Result.success(index to chunk))
                    index++
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    actual fun readFileRangeChunks(
        path: String,
        start: Long,
        end: Long,
        chunkSize: Long
    ): Flow<Result<Pair<Long, ByteArray>>> = flow {
        val normalizedPath = path.trim()
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (!fileManager.fileExistsAtPath(normalizedPath)) {
                emit(Result.failure(Exception("File not found")))
                return@withSecurityScopeIfNeeded
            }
            if (chunkSize <= 0 || chunkSize > Int.MAX_VALUE || start < 0L || end < start) {
                emit(Result.failure(Exception("Invalid range")))
                return@withSecurityScopeIfNeeded
            }
            val fileSize = existingFileSize(normalizedPath)
            if (fileSize == null) {
                emit(Result.failure(Exception("File not found")))
                return@withSecurityScopeIfNeeded
            }
            if (end > fileSize) {
                emit(Result.failure(Exception("Invalid range")))
                return@withSecurityScopeIfNeeded
            }
            if (start == end) return@withSecurityScopeIfNeeded

            runCatching {
                val fd = openFileDescriptor(normalizedPath, O_RDONLY)
                try {
                    var offset = start
                    while (offset < end) {
                        val expectedSize = minOf(chunkSize, end - offset).toInt()
                        val chunk = readBytesAt(fd, offset, expectedSize)
                        if (chunk.size != expectedSize) {
                            emit(Result.failure(Exception("Range read length mismatch")))
                            return@withSecurityScopeIfNeeded
                        }
                        emit(Result.success(offset to chunk))
                        offset += chunk.size
                    }
                } finally {
                    close(fd)
                }
            }.onFailure { error ->
                emit(Result.failure(mapFileError(error)))
            }
        }
    }.flowOn(Dispatchers.Default)

    actual suspend fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> =
        withContext(Dispatchers.Default) {
            val normalizedPath = path.trim()
            IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
                runCatching {
                    if (!fileManager.fileExistsAtPath(normalizedPath)) {
                        fileSystem.sink(normalizedPath.toOkioPath()).buffer().use { }
                    }
                    if (fileSize == 0L) {
                        return@withSecurityScopeIfNeeded Result.success(true)
                    }
                    val fd = openFileDescriptor(normalizedPath, O_RDWR or O_CREAT)
                    try {
                        val currentSize = existingFileSize(normalizedPath) ?: 0L
                        if (currentSize != fileSize) {
                            truncateFile(fd, fileSize)
                        }
                        writeBytesAt(fd, data, offset)
                    } finally {
                        close(fd)
                    }
                    Result.success(true)
                }.getOrElse { error ->
                    Result.failure(mapFileError(error))
                }
            }
        }

    actual suspend fun writeByteRanges(
        path: String,
        fileSize: Long,
        ranges: Flow<Pair<Long, ByteArray>>,
        onRangeWritten: suspend (offset: Long, bytesWritten: Int) -> Unit
    ): Result<Boolean> = withContext(Dispatchers.Default) {
        val normalizedPath = path.trim()
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            runCatching {
                if (!fileManager.fileExistsAtPath(normalizedPath)) {
                    fileSystem.sink(normalizedPath.toOkioPath()).buffer().use { }
                }
                if (fileSize == 0L) {
                    return@withSecurityScopeIfNeeded Result.success(true)
                }
                val fd = openFileDescriptor(normalizedPath, O_RDWR or O_CREAT)
                try {
                    val currentSize = existingFileSize(normalizedPath) ?: 0L
                    if (currentSize != fileSize) {
                        truncateFile(fd, fileSize)
                    }
                    ranges.collect { (offset, data) ->
                        if (offset < 0L || offset + data.size > fileSize) {
                            throw IllegalArgumentException("写入范围无效")
                        }
                        writeBytesAt(fd, data, offset)
                        onRangeWritten(offset, data.size)
                    }
                } finally {
                    close(fd)
                }
                Result.success(true)
            }.getOrElse { error ->
                Result.failure(mapFileError(error))
            }
        }
    }

    actual suspend fun writeByteStream(
        path: String,
        fileSize: Long,
        startOffset: Long,
        expectedBytes: Long,
        bufferSize: Int,
        readNext: suspend (buffer: ByteArray, length: Int) -> Int,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit
    ): Result<Boolean> = withContext(Dispatchers.Default) {
        val normalizedPath = path.trim()
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            runCatching {
                if (startOffset < 0L || expectedBytes < 0L || startOffset + expectedBytes > fileSize) {
                    throw IllegalArgumentException("写入范围无效")
                }
                if (!fileManager.fileExistsAtPath(normalizedPath)) {
                    fileSystem.sink(normalizedPath.toOkioPath()).buffer().use { }
                }
                if (fileSize == 0L) {
                    return@withSecurityScopeIfNeeded Result.success(true)
                }
                val fd = openFileDescriptor(normalizedPath, O_RDWR or O_CREAT)
                try {
                    val currentSize = existingFileSize(normalizedPath) ?: 0L
                    if (currentSize != fileSize) {
                        truncateFile(fd, fileSize)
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
                        writeBytesAt(fd, buffer, 0, read, offset)
                        onBytesWritten(offset, read)
                        offset += read
                        remaining -= read
                    }
                } finally {
                    close(fd)
                }
                Result.success(true)
            }.getOrElse { error ->
                Result.failure(mapFileError(error))
            }
        }
    }

    actual fun createFile(path: String): Result<Boolean> {
        val normalizedPath = path.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (fileManager.fileExistsAtPath(normalizedPath)) {
                return@withSecurityScopeIfNeeded Result.success(true)
            }
            runCatching {
                fileSystem.sink(normalizedPath.toOkioPath()).buffer().use { }
                Result.success(true)
            }.getOrElse { error ->
                Result.failure(mapFileError(error))
            }
        }
    }

    actual fun readFileLines(path: String): List<String> {
        val normalizedPath = path.trim()
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (!fileManager.fileExistsAtPath(normalizedPath)) {
                throw Exception("File not found")
            }
            runCatching {
                fileSystem.source(normalizedPath.toOkioPath()).buffer().use { source ->
                    source.readAllLines()
                }
            }.getOrElse { error ->
                throw mapFileError(error)
            }
        }
    }

    actual fun appendToFile(path: String, content: String) {
        val normalizedPath = path.trim()
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (!fileManager.fileExistsAtPath(normalizedPath)) {
                throw Exception("File not found")
            }
            runCatching {
                fileSystem.appendingSink(normalizedPath.toOkioPath()).buffer().use { sink ->
                    sink.writeUtf8(content)
                }
            }.getOrElse { error ->
                throw mapFileError(error)
            }
        }
        Unit
    }

    private fun BufferedSource.readChunkOrNull(chunkSize: Int): ByteArray? {
        if (chunkSize <= 0) return null
        val buffer = ByteArray(chunkSize)
        var totalRead = 0
        while (totalRead < chunkSize) {
            val bytesRead = read(buffer, totalRead, chunkSize - totalRead)
            if (bytesRead <= 0) break
            totalRead += bytesRead
        }
        return when {
            totalRead <= 0 -> null
            totalRead == chunkSize -> buffer
            else -> buffer.copyOf(totalRead)
        }
    }

    private fun BufferedSource.skipUpTo(byteCount: Long): Long {
        var remaining = byteCount.coerceAtLeast(0L)
        if (remaining == 0L) return 0L
        val scratch = ByteArray(minOf(remaining, 8_192L).toInt())
        var skipped = 0L
        while (remaining > 0) {
            val bytesRead = read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (bytesRead <= 0) break
            skipped += bytesRead
            remaining -= bytesRead
        }
        return skipped
    }

    private fun BufferedSource.readRangeBytes(start: Long, end: Long): ByteArray {
        val safeStart = start.coerceAtLeast(0L)
        val rangeSize = (end - safeStart).coerceAtLeast(0L)
        if (rangeSize == 0L) return byteArrayOf()

        val skipped = skipUpTo(safeStart)
        if (skipped < safeStart) {
            return byteArrayOf()
        }

        val expectedSize = rangeSize.toInt()
        val buffer = ByteArray(expectedSize)
        var totalRead = 0
        while (totalRead < expectedSize) {
            val bytesRead = read(buffer, totalRead, expectedSize - totalRead)
            if (bytesRead <= 0) break
            totalRead += bytesRead
        }
        return if (totalRead == expectedSize) buffer else buffer.copyOf(totalRead)
    }

    private fun BufferedSource.readAllLines(): List<String> {
        val lines = mutableListOf<String>()
        while (true) {
            val line = readUtf8Line() ?: break
            lines += line
        }
        return lines
    }

    private fun String.toOkioPath() = toPath()

    private fun openFileDescriptor(path: String, flags: Int): Int {
        val fd = open(path, flags, FILE_MODE)
        if (fd < 0) throw posixFileException("Open failed")
        return fd
    }

    private fun truncateFile(fd: Int, size: Long) {
        if (ftruncate(fd, size) != 0) throw posixFileException("Resize failed")
    }

    private fun readBytesAt(path: String, offset: Long, length: Int): ByteArray {
        val fd = openFileDescriptor(path, O_RDONLY)
        return try {
            readBytesAt(fd, offset, length)
        } finally {
            close(fd)
        }
    }

    private fun readBytesAt(fd: Int, offset: Long, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var totalRead = 0
        bytes.usePinned { pinned ->
            while (totalRead < length) {
                val read = pread(fd, pinned.addressOf(totalRead), (length - totalRead).toULong(), offset + totalRead)
                if (read < 0) throw posixFileException("Read failed")
                if (read == 0L) break
                totalRead += read.toInt()
            }
        }
        return if (totalRead == length) bytes else bytes.copyOf(totalRead)
    }

    private fun writeBytesAt(fd: Int, data: ByteArray, offset: Long) {
        writeBytesAt(fd, data, 0, data.size, offset)
    }

    private fun writeBytesAt(fd: Int, data: ByteArray, dataOffset: Int, length: Int, fileOffset: Long) {
        var totalWritten = 0
        data.usePinned { pinned ->
            while (totalWritten < length) {
                val written = pwrite(
                    fd,
                    pinned.addressOf(dataOffset + totalWritten),
                    (length - totalWritten).toULong(),
                    fileOffset + totalWritten
                )
                if (written < 0) throw posixFileException("Write failed")
                if (written == 0L) throw Exception("Write failed: wrote 0 bytes")
                totalWritten += written.toInt()
            }
        }
    }

    private fun posixFileException(message: String): Exception {
        val detail = strerror(platform.posix.errno)?.toKString() ?: "unknown"
        return Exception("$message: $detail")
    }

    private fun existingFileSize(path: String): Long? {
        return memScoped {
            val statBuf = alloc<stat>()
            if (stat(path, statBuf.ptr) != 0) null else statBuf.st_size
        }
    }

    private fun mapFileError(throwable: Throwable): Throwable {
        val message = throwable.message.orEmpty()
        return when {
            message.contains("permission denied", ignoreCase = true) ||
                message.contains("operation not permitted", ignoreCase = true) -> AuthorityException("Permission denied")

            throwable is Exception -> throwable
            else -> Exception(message.ifEmpty { "IO failed" })
        }
    }

    private fun buildFileSimpleInfo(path: String): Result<FileSimpleInfo> {
        return runCatching {
            memScoped {
                val isDir = alloc<BooleanVar>()
                val exists = fileManager.fileExistsAtPath(path, isDir.ptr)
                if (!exists) throw Exception("File not found")
                val statBuf = alloc<stat>()
                if (stat(path, statBuf.ptr) != 0) throw Exception("File not found")
                val name = path.substringAfterLast('/')
                val isDirectory = isDir.value
                val isHidden = name.startsWith(".")
                val extension = name.substringAfterLast('.', "").lowercase()
                val mineType = if (!isDirectory && extension.isNotEmpty()) ".${extension}" else ""
                val size = statBuf.st_size
                val directorySize = if (isDirectory) {
                    countDirectoryEntries(path)
                } else {
                    size
                }
                val createdDate = timespecToMillis(statBuf.st_birthtimespec).takeIf { item ->  item != 0L }
                    ?: timespecToMillis(statBuf.st_ctimespec)
                val updatedDate = timespecToMillis(statBuf.st_mtimespec)

                FileSimpleInfo(
                    name = name,
                    description = "",
                    isDirectory = isDirectory,
                    isHidden = isHidden,
                    path = path,
                    mineType = mineType,
                    size = directorySize,
                    createdDate = createdDate,
                    updatedDate = updatedDate
                )
            }
        }
    }

    private fun countDirectoryEntries(path: String): Long {
        return memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            val contents = fileManager.contentsOfDirectoryAtPath(path, error.ptr)
            contents?.size?.toLong() ?: 0L
        }
    }

    private fun getFileSystemAttribute(path: String, key: String?): Long {
        val resolvedKey = key ?: return 0L
        val attributes = fileManager.attributesOfFileSystemForPath(path, error = null) ?: return 0L
        val value = attributes[resolvedKey] as? NSNumber
        return value?.longLongValue ?: 0L
    }

    private fun timespecToMillis(spec: timespec): Long {
        return spec.tv_sec * 1_000L + spec.tv_nsec / 1_000_000L
    }

    private const val FILE_MODE = S_IRUSR or S_IWUSR or S_IRGRP or S_IROTH
}
