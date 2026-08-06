package com.folderspan.utils

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.exception.AuthorityException
import com.folderspan.extensions.toFileSimpleInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import java.awt.Desktop
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermission.*

actual object FileUtils {
    private const val MAX_IN_MEMORY_READ_BYTES = 64L * 1024 * 1024

    actual fun getFileInfo(permission: FileAccessPermission, path: String): Result<FileInfo> {
        if (!hasFileAccess(permission)) return deniedFileAccessResult()
        val file = File(path)
        if (!file.exists() && !file.isSymbolicLinkNoFollow()) return Result.failure(Exception("找不到文件"))

        val simple = file.toFileSimpleInfo().getOrElse { item -> return Result.failure(item) }

        var permissions = 0
        var user = ""
        var userGroup = ""
        try {
            val p = Paths.get(file.absolutePath)
            val attrs = Files.readAttributes(p, PosixFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            val perms = attrs.permissions()
            if (OWNER_READ in perms) permissions = 0 or (1 shl 8)
            if (OWNER_WRITE in perms) permissions = permissions or (1 shl 7)
            if (OWNER_EXECUTE in perms) permissions = permissions or (1 shl 6)
            if (GROUP_READ in perms) permissions = permissions or (1 shl 5)
            if (GROUP_WRITE in perms) permissions = permissions or (1 shl 4)
            if (GROUP_EXECUTE in perms) permissions = permissions or (1 shl 3)
            if (OTHERS_READ in perms) permissions = permissions or (1 shl 2)
            if (OTHERS_WRITE in perms) permissions = permissions or (1 shl 1)
            if (OTHERS_EXECUTE in perms) permissions = permissions or (1 shl 0)
            user = attrs.owner().name
            userGroup = attrs.group().name
        } catch (_: Throwable) {
            try {
                user = Files.getOwner(Paths.get(file.absolutePath)).name
            } catch (_: Throwable) {
            }
        }

        return Result.success(
            FileInfo(
                name = simple.name,
                description = simple.description,
                isDirectory = simple.isDirectory,
                isHidden = simple.isHidden,
                path = simple.path,
                mineType = simple.mineType,
                size = simple.size,
                permissions = permissions,
                user = user,
                userGroup = userGroup,
                createdDate = simple.createdDate,
                updatedDate = simple.updatedDate,
                protocol = simple.protocol,
                protocolId = simple.protocolId,
            )
        )
    }

    actual fun getFile(permission: FileAccessPermission, path: String): Result<FileSimpleInfo> {
        if (!hasFileAccess(permission)) return deniedFileAccessResult()
        val file = File(path)
        if (file.exists() || file.isSymbolicLinkNoFollow()) {
            return File(path).toFileSimpleInfo()
        }
        return Result.failure(Exception("找不到文件"))
    }

    actual fun getFile(
        permission: FileAccessPermission,
        path: String,
        fileName: String,
    ): Result<FileSimpleInfo> =
        if (hasFileAccess(permission)) File(path, fileName).toFileSimpleInfo() else deniedFileAccessResult()

    actual fun openFile(permission: FileAccessPermission, file: String) {
        requireFileAccess(permission)
        File(file).requireNotSymbolicLink()
        Desktop.getDesktop().open(File(file))
    }

    actual fun deleteFile(permission: FileAccessPermission, path: String): Result<Boolean> {
        if (!hasFileAccess(permission)) return deniedFileAccessResult()
        val file = File(path)
        if (!file.exists() && !file.isSymbolicLinkNoFollow()) {
            return Result.failure(Exception("找不到文件"))
        }
        return try {
            if (file.delete()) {
                Result.success(true)
            } else {
                Result.failure(Exception("删除失败"))
            }
        } catch (_: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(Exception(e.message))
        }
    }

    actual fun totalSpace(permission: FileAccessPermission, path: String): Long {
        requireFileAccess(permission)
        return File(path).totalSpace
    }

    actual fun freeSpace(permission: FileAccessPermission, path: String): Long {
        requireFileAccess(permission)
        return File(path).freeSpace
    }

    actual fun createFolder(permission: FileAccessPermission, path: String): Result<Boolean> {
        if (!hasFileAccess(permission)) return deniedFileAccessResult()
        val file = File(path)
        if (file.isSymbolicLinkNoFollow()) return Result.failure(AuthorityException("不允许写入符号链接"))
        if (file.exists()) return Result.success(true)
        return try {
            Result.success(file.mkdir())
        } catch (_: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(AuthorityException(e.message))
        }
    }

    actual fun rename(
        permission: FileAccessPermission,
        path: String,
        oldName: String,
        newName: String,
    ): Result<Boolean> {
        if (!hasFileAccess(permission)) return deniedFileAccessResult()
        val oldFile = File(path, oldName)
        val newFile = File(path, newName)

        if (!oldFile.exists() && !oldFile.isSymbolicLinkNoFollow()) {
            return Result.failure(Exception("原文件不存在，无法重命名"))
        }
        if (newFile.exists() || newFile.isSymbolicLinkNoFollow()) {
            return Result.failure(Exception("目标文件名已存在，无法重命名"))
        }

        return try {
            if (oldFile.renameTo(newFile)) {
                Result.success(true)
            } else {
                Result.failure(Exception("重命名失败"))
            }
        } catch (_: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(Exception(e.message))
        }
    }

    actual fun readFile(permission: FileAccessPermission, path: String): Result<ByteArray> {
        if (!hasFileAccess(permission)) return deniedFileAccessResult()
        return try {
            val file = File(path)
            file.requireNotSymbolicLink()
            if (!file.exists()) {
                Result.failure(Exception("文件不存在"))
            } else if (!file.canRead()) {
                Result.failure(AuthorityException("没有权限读取该文件"))
            } else if (file.length() > MAX_IN_MEMORY_READ_BYTES) {
                Result.failure(Exception("文件过大，无法一次性读入内存：${file.length()} bytes，请改用分块读取"))
            } else {
                Result.success(fileSystem.source(path.toOkioPath()).buffer().use { source -> source.readByteArray() })
            }
        } catch (_: SecurityException) {
            Result.failure(AuthorityException("没有权限"))
        } catch (e: Exception) {
            Result.failure(Exception(e.message))
        }
    }

    actual fun readFileRange(
        permission: FileAccessPermission,
        path: String,
        start: Long,
        end: Long,
    ): Result<ByteArray> =
        run {
            if (!hasFileAccess(permission)) return@run deniedFileAccessResult()
            try {
                val file = File(path)
                file.requireNotSymbolicLink()
                if (!file.exists()) {
                    return@run Result.failure(Exception("文件不存在"))
                }
                if (!file.canRead()) {
                    return@run Result.failure(AuthorityException("没有权限读取该文件"))
                }

                val fileLength = file.length()
                if (start < 0 || end > fileLength || start > end) {
                    return@run Result.failure(Exception("无效的范围"))
                }

                Result.success(
                    // 范围读取必须是定点随机访问；共享传输会并发请求不同 offset。
                    file.readRangeBytesDirect(start, end)
                )
            } catch (_: SecurityException) {
                Result.failure(AuthorityException("没有权限"))
            } catch (e: Exception) {
                Result.failure(Exception(e.message))
            }
        }

    actual fun readFileChunks(
        permission: FileAccessPermission,
        path: String,
        chunkSize: Long,
    ): Flow<Result<Pair<Long, ByteArray>>> = flow {
        if (!hasFileAccess(permission)) {
            emit(deniedFileAccessResult())
            return@flow
        }
        val file = File(path)
        if (file.isSymbolicLinkNoFollow()) {
            emit(Result.failure(AuthorityException("不允许读取符号链接")))
            return@flow
        }
        if (!file.exists()) {
            emit(Result.failure(Exception("文件不存在")))
            return@flow
        }
        if (!file.canRead()) {
            emit(Result.failure(AuthorityException("没有权限读取该文件")))
            return@flow
        }
        if (chunkSize <= 0 || chunkSize > Int.MAX_VALUE) {
            emit(Result.failure(Exception("无效的块大小")))
            return@flow
        }

        if (file.length() == 0L) {
            emit(Result.success(0L to byteArrayOf()))
            return@flow
        }

        val bufferSize = chunkSize.toInt()
        val source = try {
            fileSystem.source(path.toOkioPath()).buffer()
        } catch (_: SecurityException) {
            emit(Result.failure(AuthorityException("没有权限")))
            return@flow
        } catch (e: Exception) {
            emit(Result.failure(Exception(e.message)))
            return@flow
        }

        source.use { bufferedSource ->
            var currentIndex = 0L
            while (true) {
                val chunk = try {
                    bufferedSource.readChunkOrNull(bufferSize)
                } catch (_: SecurityException) {
                    emit(Result.failure(AuthorityException("没有权限")))
                    return@flow
                } catch (e: Exception) {
                    emit(Result.failure(Exception(e.message)))
                    return@flow
                } ?: break
                emit(Result.success(currentIndex to chunk))
                currentIndex++
            }
        }
    }.flowOn(Dispatchers.IO)

    actual fun readFileRangeChunks(
        permission: FileAccessPermission,
        path: String,
        start: Long,
        end: Long,
        chunkSize: Long,
    ): Flow<Result<Pair<Long, ByteArray>>> = flow {
        if (!hasFileAccess(permission)) {
            emit(deniedFileAccessResult())
            return@flow
        }
        val file = File(path)
        if (file.isSymbolicLinkNoFollow()) {
            emit(Result.failure(AuthorityException("不允许读取符号链接")))
            return@flow
        }
        if (!file.exists()) {
            emit(Result.failure(Exception("文件不存在")))
            return@flow
        }
        if (!file.canRead()) {
            emit(Result.failure(AuthorityException("没有权限读取该文件")))
            return@flow
        }
        if (chunkSize <= 0 || chunkSize > Int.MAX_VALUE || start < 0L || end < start || end > file.length()) {
            emit(Result.failure(Exception("无效的范围")))
            return@flow
        }
        if (start == end) return@flow

        RandomAccessFile(file, "r").use { input ->
            val channel = input.channel
            var offset = start
            while (offset < end) {
                val expectedSize = minOf(chunkSize, end - offset).toInt()
                val data = ByteArray(expectedSize)
                val bytes = channel.readFully(offset, data, expectedSize)
                if (bytes.size != expectedSize) {
                    emit(Result.failure(Exception("读取范围长度不匹配")))
                    return@flow
                }
                emit(Result.success(offset to bytes))
                offset += bytes.size
            }
        }
    }.flowOn(Dispatchers.IO)

    actual suspend fun writeBytes(
        permission: FileAccessPermission,
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!hasFileAccess(permission)) return@withContext deniedFileAccessResult()
        try {
            val file = File(path)
            file.requireNotSymbolicLink()

            if (!file.exists()) {
                fileSystem.sink(path.toOkioPath()).buffer().use { }
            }

            if (fileSize == 0L) {
                RandomAccessFile(file, "rw").use { output ->
                    output.setLength(0L)
                }
                Result.success(true)
            } else {
                RandomAccessFile(file, "rw").use { output ->
                    if (output.length() > fileSize) {
                        output.setLength(fileSize)
                    }
                    output.channel.writeFully(data, offset)
                }

                Result.success(true)
            }
        } catch (_: SecurityException) {
            Result.failure(AuthorityException("没有权限写入文件"))
        } catch (e: Exception) {
            Result.failure(Exception(e.messageWithType(), e))
        }
    }

    actual suspend fun writeByteRanges(
        permission: FileAccessPermission,
        path: String,
        fileSize: Long,
        ranges: Flow<Pair<Long, ByteArray>>,
        onRangeWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!hasFileAccess(permission)) return@withContext deniedFileAccessResult()
        try {
            val file = File(path)
            file.requireNotSymbolicLink()
            file.parentFile?.let { parent ->
                if (!parent.exists() && !parent.mkdirs()) {
                    return@withContext Result.failure(Exception("无法创建父目录"))
                }
            }
            if (!file.exists()) {
                fileSystem.sink(path.toOkioPath()).buffer().use { }
            }
            if (fileSize == 0L) {
                RandomAccessFile(file, "rw").use { output ->
                    output.setLength(0L)
                }
                return@withContext Result.success(true)
            }
            RandomAccessFile(file, "rw").use { output ->
                if (output.length() != fileSize) {
                    output.setLength(fileSize)
                }
                val channel = output.channel
                ranges.collect { (offset, data) ->
                    if (offset < 0L || offset + data.size > fileSize) {
                        throw IllegalArgumentException("写入范围无效")
                    }
                    channel.writeFully(data, offset)
                    onRangeWritten(offset, data.size)
                }
            }
            Result.success(true)
        } catch (_: SecurityException) {
            Result.failure(AuthorityException("没有权限写入文件"))
        } catch (e: Exception) {
            Result.failure(Exception(e.messageWithType(), e))
        }
    }

    actual suspend fun writeByteStream(
        permission: FileAccessPermission,
        path: String,
        fileSize: Long,
        startOffset: Long,
        expectedBytes: Long,
        bufferSize: Int,
        readNext: suspend (buffer: ByteArray, length: Int) -> Int,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!hasFileAccess(permission)) return@withContext deniedFileAccessResult()
        try {
            if (startOffset < 0L || expectedBytes < 0L || startOffset + expectedBytes > fileSize) {
                return@withContext Result.failure(IllegalArgumentException("写入范围无效"))
            }
            val file = File(path)
            file.requireNotSymbolicLink()
            file.parentFile?.let { parent ->
                if (!parent.exists() && !parent.mkdirs()) {
                    return@withContext Result.failure(Exception("无法创建父目录"))
                }
            }
            if (!file.exists()) {
                fileSystem.sink(path.toOkioPath()).buffer().use { }
            }
            if (fileSize == 0L) {
                RandomAccessFile(file, "rw").use { output ->
                    output.setLength(0L)
                }
                return@withContext Result.success(true)
            }
            RandomAccessFile(file, "rw").use { output ->
                if (output.length() != fileSize) {
                    output.setLength(fileSize)
                }
                val channel = output.channel
                val buffer = ByteArray(bufferSize.coerceAtLeast(1))
                var remaining = expectedBytes
                var offset = startOffset
                while (remaining > 0L) {
                    val read = readNext(buffer, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) {
                        throw IllegalStateException("文件字节流提前结束")
                    }
                    if (read == 0) continue
                    channel.writeFully(buffer, 0, read, offset)
                    onBytesWritten(offset, read)
                    offset += read
                    remaining -= read
                }
            }
            Result.success(true)
        } catch (_: SecurityException) {
            Result.failure(AuthorityException("没有权限写入文件"))
        } catch (e: Exception) {
            Result.failure(Exception(e.messageWithType(), e))
        }
    }

    actual fun createFile(permission: FileAccessPermission, path: String): Result<Boolean> {
        if (!hasFileAccess(permission)) return deniedFileAccessResult()
        return try {
            val file = File(path)
            file.requireNotSymbolicLink()

            if (!file.exists()) {
                fileSystem.sink(path.toOkioPath()).buffer().use { }
            }

            Result.success(file.exists())
        } catch (e: Exception) {
            Result.failure(Exception(e.message))
        }
    }

    actual fun readFileLines(permission: FileAccessPermission, path: String): List<String> {
        requireFileAccess(permission)
        File(path).requireNotSymbolicLink()
        return fileSystem.source(path.toOkioPath()).buffer().use { source ->
            source.readAllLines()
        }
    }

    actual fun appendToFile(permission: FileAccessPermission, path: String, content: String) {
        requireFileAccess(permission)
        File(path).requireNotSymbolicLink()
        fileSystem.appendingSink(path.toOkioPath()).buffer().use { sink ->
            sink.writeUtf8(content)
        }
        return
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

    private fun File.readRangeBytesDirect(start: Long, end: Long): ByteArray {
        val rangeSize = (end - start).coerceAtLeast(0L)
        if (rangeSize == 0L) return byteArrayOf()
        if (rangeSize > Int.MAX_VALUE) {
            throw IllegalArgumentException("读取范围过大")
        }

        val expectedSize = rangeSize.toInt()
        val data = ByteArray(expectedSize)
        RandomAccessFile(this, "r").use { input ->
            return input.channel.readFully(start, data, expectedSize)
        }
    }

    private fun FileChannel.readFully(start: Long, data: ByteArray, expectedSize: Int): ByteArray {
        val buffer = ByteBuffer.wrap(data)
        var position = start
        while (buffer.hasRemaining()) {
            val read = read(buffer, position)
            if (read < 0) break
            if (read == 0) {
                Thread.yield()
                continue
            }
            position += read
        }
        val totalRead = buffer.position()
        return if (totalRead == expectedSize) data else data.copyOf(totalRead)
    }

    private fun FileChannel.writeFully(data: ByteArray, offset: Long) {
        writeFully(data, 0, data.size, offset)
    }

    private fun FileChannel.writeFully(data: ByteArray, dataOffset: Int, length: Int, offset: Long) {
        val buffer = ByteBuffer.wrap(data, dataOffset, length)
        var position = offset
        while (buffer.hasRemaining()) {
            val written = write(buffer, position)
            if (written < 0) {
                throw IllegalStateException("写入文件失败")
            }
            if (written == 0) {
                Thread.yield()
                continue
            }
            position += written
        }
    }

    private fun BufferedSource.readAllLines(): List<String> {
        val lines = mutableListOf<String>()
        while (true) {
            val line = readUtf8Line() ?: break
            lines += line
        }
        return lines
    }

    private fun Throwable.messageWithType(): String {
        val rawMessage = message?.trim().orEmpty()
        val typeName = this::class.simpleName ?: "Exception"
        return when {
            rawMessage.isEmpty() -> typeName
            rawMessage.all { it == '-' || it.isDigit() } -> "$typeName: $rawMessage"
            else -> rawMessage
        }
    }

    private fun String.toOkioPath() = toPath()

    private fun File.isSymbolicLinkNoFollow(): Boolean = Files.isSymbolicLink(toPath())

    private fun File.requireNotSymbolicLink() {
        if (isSymbolicLinkNoFollow()) {
            throw AuthorityException("不允许读写符号链接: $absolutePath")
        }
    }

    private val fileSystem = FileSystem.SYSTEM
}
