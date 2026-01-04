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

    actual fun getFile(path: String): Result<FileSimpleInfo> = buildFileSimpleInfo(path)

    actual fun getFile(path: String, fileName: String): Result<FileSimpleInfo> {
        val fullPath = if (path.endsWith("/")) "$path$fileName" else "$path/$fileName"
        return buildFileSimpleInfo(fullPath)
    }

    actual fun getFileInfo(path: String): Result<FileInfo> {
        val simple = buildFileSimpleInfo(path).getOrElse { return Result.failure(it) }
        return Result.success(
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

    actual fun openFile(file: String) {
    }

    actual fun deleteFile(path: String): Result<Boolean> {
        if (!fileManager.fileExistsAtPath(path)) {
            return Result.failure(Exception("File not found"))
        }
        return memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            val success = fileManager.removeItemAtPath(path, error.ptr)
            if (success) {
                Result.success(true)
            } else {
                Result.failure(Exception(error.value?.localizedDescription ?: "Delete failed"))
            }
        }
    }

    actual fun totalSpace(path: String): Long = getFileSystemAttribute(path, NSFileSystemSize)

    actual fun freeSpace(path: String): Long = getFileSystemAttribute(path, NSFileSystemFreeSize)

    actual fun createFolder(path: String): Result<Boolean> {
        if (fileManager.fileExistsAtPath(path)) return Result.success(true)
        return memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            val success = fileManager.createDirectoryAtPath(
                path,
                true,
                attributes = null,
                error = error.ptr
            )
            if (success) Result.success(true) else Result.failure(Exception(error.value?.localizedDescription ?: "Create failed"))
        }
    }

    actual fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        val oldPath = if (path.endsWith("/")) "$path$oldName" else "$path/$oldName"
        val newPath = if (path.endsWith("/")) "$path$newName" else "$path/$newName"
        if (!fileManager.fileExistsAtPath(oldPath)) {
            return Result.failure(Exception("Source file not found"))
        }
        if (fileManager.fileExistsAtPath(newPath)) {
            return Result.failure(Exception("Target already exists"))
        }
        return memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            val success = fileManager.moveItemAtPath(oldPath, newPath, error.ptr)
            if (success) Result.success(true) else Result.failure(Exception(error.value?.localizedDescription ?: "Rename failed"))
        }
    }

    actual fun readFile(path: String): Result<ByteArray> {
        if (!fileManager.fileExistsAtPath(path)) return Result.failure(Exception("File not found"))
        val size = memScoped {
            val statBuf = alloc<stat>()
            if (stat(path, statBuf.ptr) != 0) return Result.failure(Exception("File not found"))
            statBuf.st_size
        }
        if (size <= 0L) return Result.success(ByteArray(0))
        if (size > Int.MAX_VALUE) return Result.failure(Exception("File too large"))
        val fd = open(path, O_RDONLY)
        if (fd < 0) return Result.failure(AuthorityException("Permission denied"))
        return try {
            val buffer = ByteArray(size.toInt())
            var offset = 0
            var error: String? = null
            buffer.usePinned { pinned ->
                while (offset < buffer.size) {
                    val readCount = read(fd, pinned.addressOf(offset), (buffer.size - offset).toULong())
                    if (readCount < 0L) {
                        error = "Read failed"
                        break
                    }
                    if (readCount == 0L) break
                    offset += readCount.toInt()
                }
            }
            if (error != null) {
                Result.failure(Exception(error))
            } else {
                Result.success(buffer.copyOf(offset))
            }
        } finally {
            close(fd)
        }
    }

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> {
        if (!fileManager.fileExistsAtPath(path)) return Result.failure(Exception("File not found"))
        if (start < 0 || end < start) return Result.failure(Exception("Invalid range"))
        val length = (end - start).coerceAtLeast(0)
        if (length == 0L) return Result.success(ByteArray(0))
        if (length > Int.MAX_VALUE) return Result.failure(Exception("Range too large"))
        val fd = open(path, O_RDONLY)
        if (fd < 0) return Result.failure(AuthorityException("Permission denied"))
        return try {
            val buffer = ByteArray(length.toInt())
            val readCount = buffer.usePinned { pinned ->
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

    actual fun readFileChunks(path: String, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flow {
        if (!fileManager.fileExistsAtPath(path)) {
            emit(Result.failure(Exception("File not found")))
            return@flow
        }
        if (chunkSize <= 0) {
            emit(Result.failure(Exception("Invalid chunk size")))
            return@flow
        }
        if (chunkSize > Int.MAX_VALUE) {
            emit(Result.failure(Exception("Chunk size too large")))
            return@flow
        }
        val fd = open(path, O_RDONLY)
        if (fd < 0) {
            emit(Result.failure(AuthorityException("Permission denied")))
            return@flow
        }
        try {
            val buffer = ByteArray(chunkSize.toInt())
            var index = 0L
            while (true) {
                val readCount = buffer.usePinned { pinned ->
                    read(fd, pinned.addressOf(0), chunkSize.toULong())
                }
                if (readCount < 0L) {
                    emit(Result.failure(Exception("Read failed")))
                    return@flow
                }
                if (readCount == 0L) break
                val chunk = if (readCount.toInt() == buffer.size) {
                    buffer.copyOf()
                } else {
                    buffer.copyOf(readCount.toInt())
                }
                emit(Result.success(index to chunk))
                index++
            }
        } finally {
            close(fd)
        }
    }

    actual fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> {
        if (!fileManager.fileExistsAtPath(path)) {
            val created = fileManager.createFileAtPath(path, contents = null, attributes = null)
            if (!created) return Result.failure(Exception("Create file failed"))
        }
        val fd = open(path, O_WRONLY)
        if (fd < 0) return Result.failure(AuthorityException("Permission denied"))
        return try {
            var written = 0
            var error: String? = null
            data.usePinned { pinned ->
                while (written < data.size) {
                    val writeCount = pwrite(
                        fd,
                        pinned.addressOf(written),
                        (data.size - written).toULong(),
                        offset + written
                    )
                    if (writeCount < 0L) {
                        error = "Write failed"
                        break
                    }
                    if (writeCount == 0L) {
                        error = "Write failed"
                        break
                    }
                    written += writeCount.toInt()
                }
            }
            if (error != null) Result.failure(Exception(error)) else Result.success(true)
        } finally {
            close(fd)
        }
    }

    actual fun createFile(path: String): Result<Boolean> {
        val created = fileManager.createFileAtPath(path, contents = null, attributes = null)
        return if (created) Result.success(true) else Result.failure(Exception("Create file failed"))
    }

    actual fun readFileLines(path: String): List<String> {
        val data = readFile(path).getOrNull() ?: return emptyList()
        val content = runCatching { data.decodeToString() }.getOrNull() ?: return emptyList()
        return content.split("\n")
    }

    actual fun appendToFile(path: String, content: String) {
        val fd = open(path, O_WRONLY or O_APPEND)
        if (fd < 0) return
        val data = content.encodeToByteArray()
        try {
            var written = 0
            data.usePinned { pinned ->
                while (written < data.size) {
                    val writeCount = write(
                        fd,
                        pinned.addressOf(written),
                        (data.size - written).toULong()
                    )
                    if (writeCount <= 0L) break
                    written += writeCount.toInt()
                }
            }
        } finally {
            close(fd)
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
                val createdDate = timespecToMillis(statBuf.st_birthtimespec).takeIf { it != 0L }
                    ?: timespecToMillis(statBuf.st_ctimespec)
                val updatedDate = timespecToMillis(statBuf.st_mtimespec)

                FileSimpleInfo(
                    name = name,
                    description = "",
                    isDirectory = isDirectory,
                    isHidden = isHidden,
                    path = path,
                    mineType = mineType,
                    size = if (isDirectory) 0L else size,
                    createdDate = createdDate,
                    updatedDate = updatedDate
                )
            }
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
