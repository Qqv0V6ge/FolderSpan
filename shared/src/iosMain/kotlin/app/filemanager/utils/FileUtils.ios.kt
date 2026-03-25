@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.filemanager.utils

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.value
import okio.BufferedSource
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileSystemSize
import platform.Foundation.NSNumber
import platform.posix.O_APPEND
import platform.posix.O_RDONLY
import platform.posix.O_WRONLY
import platform.posix.close
import platform.posix.open
import platform.posix.pread
import platform.posix.pwrite
import platform.posix.read
import platform.posix.stat
import platform.posix.timespec
import platform.posix.write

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

    actual fun readFile(path: String): Result<ByteArray> = withFileIoWakeLock("readFile:$path") {
        val normalizedPath = path.trim()
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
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
        withFileIoWakeLock("readFileRange:$path") {
            val normalizedPath = path.trim()
            IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
                if (!fileManager.fileExistsAtPath(normalizedPath)) return@withSecurityScopeIfNeeded Result.failure(Exception("File not found"))
                if (start < 0 || end < start) return@withSecurityScopeIfNeeded Result.failure(Exception("Invalid range"))
                val length = (end - start).coerceAtLeast(0)
                if (length == 0L) return@withSecurityScopeIfNeeded Result.success(ByteArray(0))
                if (length > Int.MAX_VALUE) return@withSecurityScopeIfNeeded Result.failure(Exception("Range too large"))
                val fd = open(normalizedPath, O_RDONLY)
                if (fd < 0) return@withSecurityScopeIfNeeded Result.failure(AuthorityException("Permission denied"))
                try {
                    val buffer = ByteArray(length.toInt())
                    val readCount = buffer.usePinned { pinned ->
                        // 范围读取保持真随机访问，避免每个分片都线性跳过前缀数据。
                        pread(fd, pinned.addressOf(0), length.toULong(), start)
                    }
                    if (readCount < 0L) {
                        Result.failure(Exception("Read failed"))
                    } else {
                        Result.success(buffer.copyOf(readCount.toInt()))
                    }
                } finally {
                    close(fd)
                }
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
    }.withFileIoWakeLock("readFileChunks:$path")

    actual suspend fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> =
        withFileIoWakeLockSuspend("writeBytes:$path") {
            val normalizedPath = path.trim()
            IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
                runCatching {
                    if (!fileManager.fileExistsAtPath(normalizedPath)) {
                        fileSystem.sink(normalizedPath.toOkioPath()).buffer().use { }
                    }
                    if (fileSize == 0L) {
                        return@withSecurityScopeIfNeeded Result.success(true)
                    }
                    val currentSize = existingFileSize(normalizedPath) ?: 0L
                    fileSystem.openReadWrite(normalizedPath.toOkioPath()).use { handle ->
                        if (currentSize > fileSize) {
                            handle.resize(fileSize)
                        }
                        handle.sink(offset).buffer().use { sink ->
                            sink.write(data)
                        }
                    }
                    Result.success(true)
                }.getOrElse { error ->
                    Result.failure(mapFileError(error))
                }
            }
        }

    actual fun createFile(path: String): Result<Boolean> = withFileIoWakeLock("createFile:$path") {
        val normalizedPath = path.trim()
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (fileManager.fileExistsAtPath(normalizedPath)) {
                return@withSecurityScopeIfNeeded Result.failure(Exception("Create file failed"))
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

    actual fun appendToFile(path: String, content: String) = withFileIoWakeLock("appendToFile:$path") {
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
}
