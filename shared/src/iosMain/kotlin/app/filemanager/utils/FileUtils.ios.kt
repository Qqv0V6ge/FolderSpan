package app.filemanager.utils

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.cinterop.ObjCBooleanVar
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSFileCreationDate
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileSystemSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.posix.memcpy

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
        val data = NSData.dataWithContentsOfFile(path) ?: return Result.failure(AuthorityException("Permission denied"))
        return Result.success(data.toByteArray())
    }

    actual fun readFileRange(path: String, start: Long, end: Long): Result<ByteArray> {
        if (!fileManager.fileExistsAtPath(path)) return Result.failure(Exception("File not found"))
        if (start < 0 || end < start) return Result.failure(Exception("Invalid range"))
        val handle = NSFileHandle.fileHandleForReadingAtPath(path)
            ?: return Result.failure(AuthorityException("Permission denied"))
        return try {
            handle.seekToOffset(start.toULong())
            val length = (end - start).coerceAtLeast(0)
            val data = handle.readDataOfLength(length.toULong())
            Result.success(data.toByteArray())
        } finally {
            handle.closeFile()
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
        val handle = NSFileHandle.fileHandleForReadingAtPath(path)
            ?: run {
                emit(Result.failure(AuthorityException("Permission denied")))
                return@flow
            }
        try {
            var index = 0L
            while (true) {
                val data = handle.readDataOfLength(chunkSize.toULong())
                if (data.length == 0UL) break
                emit(Result.success(index to data.toByteArray()))
                index++
            }
        } finally {
            handle.closeFile()
        }
    }

    actual fun writeBytes(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> {
        if (!fileManager.fileExistsAtPath(path)) {
            val created = fileManager.createFileAtPath(path, contents = null, attributes = null)
            if (!created) return Result.failure(Exception("Create file failed"))
        }
        val handle = NSFileHandle.fileHandleForWritingAtPath(path)
            ?: return Result.failure(AuthorityException("Permission denied"))
        return try {
            handle.seekToOffset(offset.toULong())
            handle.writeData(data.toNSData())
            Result.success(true)
        } finally {
            handle.closeFile()
        }
    }

    actual fun createFile(path: String): Result<Boolean> {
        val created = fileManager.createFileAtPath(path, contents = null, attributes = null)
        return if (created) Result.success(true) else Result.failure(Exception("Create file failed"))
    }

    actual fun readFileLines(path: String): List<String> {
        val content = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
            ?.toString() ?: return emptyList()
        return content.split("\n")
    }

    actual fun appendToFile(path: String, content: String) {
        val handle = NSFileHandle.fileHandleForWritingAtPath(path) ?: return
        try {
            handle.seekToEndOfFile()
            handle.writeData(content.encodeToByteArray().toNSData())
        } finally {
            handle.closeFile()
        }
    }

    private fun buildFileSimpleInfo(path: String): Result<FileSimpleInfo> {
        return runCatching {
            memScoped {
                val isDir = alloc<ObjCBooleanVar>()
                val exists = fileManager.fileExistsAtPath(path, isDir.ptr)
                if (!exists) throw Exception("File not found")
                val attributes = fileManager.attributesOfItemAtPath(path, error = null)
                val name = path.substringAfterLast('/')
                val isDirectory = isDir.value
                val isHidden = name.startsWith(".")
                val extension = name.substringAfterLast('.', "").lowercase()
                val mineType = if (!isDirectory && extension.isNotEmpty()) ".${extension}" else ""
                val size = (attributes?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
                val createdDate = (attributes?.get(NSFileCreationDate) as? NSDate)
                    ?.timeIntervalSince1970?.times(1000)?.toLong() ?: 0L
                val updatedDate = (attributes?.get(NSFileModificationDate) as? NSDate)
                    ?.timeIntervalSince1970?.times(1000)?.toLong() ?: 0L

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

    private fun getFileSystemAttribute(path: String, key: String): Long {
        val attributes = fileManager.attributesOfFileSystemForPath(path, error = null) ?: return 0L
        val value = attributes[key] as? NSNumber
        return value?.longLongValue ?: 0L
    }

    private fun NSData.toByteArray(): ByteArray {
        val length = this.length.toInt()
        if (length == 0) return ByteArray(0)
        val result = ByteArray(length)
        val source = bytes ?: return result
        result.usePinned { pinned ->
            memcpy(pinned.addressOf(0), source, length.convert())
        }
        return result
    }

    private fun ByteArray.toNSData(): NSData {
        if (isEmpty()) return NSData()
        return usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
        }
    }
}
