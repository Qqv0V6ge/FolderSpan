package app.filemanager.utils

import android.os.ParcelFileDescriptor
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import app.filemanager.extensions.toFileSimpleInfo
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.shizuku.ShizukuFileServiceClient
import app.filemanager.shizuku.ShizukuManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okio.BufferedSource
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.source
import java.io.File
import java.nio.ByteBuffer

private val fileSystem = FileSystem.SYSTEM
internal const val MAX_IN_MEMORY_READ_BYTES = 64L * 1024 * 1024

private fun String.toOkioPath() = toPath()

private fun ensureInMemoryReadAllowed(size: Long): Result<Unit> {
    if (size <= MAX_IN_MEMORY_READ_BYTES) return Result.success(Unit)
    return Result.failure(Exception("文件过大，无法一次性读入内存：${size} bytes，请改用分块读取"))
}

fun localGetFileInfo(path: String): Result<FileInfo> {
    val file = File(path)
    if (!file.exists()) return Result.failure(Exception("找不到文件"))
    val simple = file.toFileSimpleInfo().getOrElse { item -> return Result.failure(item) }
    var mode = 0
    var uid = ""
    var gid = ""
    try {
        val stat = android.system.Os.lstat(path)
        mode = stat.st_mode and 0x1FF
        uid = stat.st_uid.toString()
        gid = stat.st_gid.toString()
    } catch (_: Throwable) {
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
            permissions = mode,
            user = uid,
            userGroup = gid,
            createdDate = simple.createdDate,
            updatedDate = simple.updatedDate,
            protocol = simple.protocol,
            protocolId = simple.protocolId,
        )
    )
}

fun localGetFile(path: String): Result<FileSimpleInfo> {
    val file = File(path)
    return if (file.exists()) file.toFileSimpleInfo() else Result.failure(Exception("找不到文件"))
}

fun localGetFile(path: String, fileName: String): Result<FileSimpleInfo> =
    File(path, fileName).toFileSimpleInfo()

fun localDeleteFile(path: String): Result<Boolean> {
    val file = File(path)
    if (!file.exists()) return Result.failure(Exception("找不到文件"))
    return try {
        if (file.delete()) Result.success(true) else Result.failure(Exception("删除失败"))
    } catch (e: SecurityException) {
        Result.failure(AuthorityException("没有权限"))
    } catch (e: Exception) {
        Result.failure(Exception(e.message))
    }
}

fun localTotalSpace(path: String): Long? = try {
    File(path).totalSpace
} catch (t: Throwable) {
    if (t.isPermissionError()) null else throw t
}

fun localFreeSpace(path: String): Long? = try {
    File(path).freeSpace
} catch (t: Throwable) {
    if (t.isPermissionError()) null else throw t
}

fun localCreateFolder(path: String): Result<Boolean> {
    val file = File(path)
    if (file.exists()) return Result.success(true)
    return try {
        Result.success(file.mkdir())
    } catch (e: SecurityException) {
        Result.failure(AuthorityException("没有权限"))
    } catch (e: Exception) {
        Result.failure(AuthorityException(e.message))
    }
}

fun localRename(path: String, oldName: String, newName: String): Result<Boolean> {
    val oldFile = File(path, oldName)
    val newFile = File(path, newName)
    if (!oldFile.exists()) return Result.failure(Exception("原文件不存在，无法重命名"))
    if (newFile.exists()) return Result.failure(Exception("目标文件名已存在，无法重命名"))
    return try {
        if (oldFile.renameTo(newFile)) Result.success(true) else Result.failure(Exception("重命名失败"))
    } catch (e: SecurityException) {
        Result.failure(AuthorityException("没有权限"))
    } catch (e: Exception) {
        Result.failure(Exception(e.message))
    }
}

fun localReadFile(path: String): Result<ByteArray> = try {
    val file = File(path)
    when {
        !file.exists() -> Result.failure(Exception("文件不存在"))
        !file.canRead() -> Result.failure(AuthorityException("没有权限读取该文件"))
        else -> {
            ensureInMemoryReadAllowed(file.length()).getOrElse { error -> return Result.failure(error) }
            Result.success(fileSystem.source(path.toOkioPath()).buffer().use { source -> source.readByteArray() })
        }
    }
} catch (e: SecurityException) {
    Result.failure(AuthorityException("没有权限"))
} catch (e: Exception) {
    Result.failure(Exception(e.message))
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

fun BufferedSource.readRangeBytes(start: Long, end: Long): ByteArray {
    val safeStart = start.coerceAtLeast(0L)
    val rangeSize = (end - safeStart).coerceAtLeast(0L)
    if (rangeSize == 0L) return byteArrayOf()
    if (rangeSize > MAX_LENGTH.toLong()) {
        throw IllegalArgumentException("读取范围超过单块限制: $MAX_LENGTH")
    }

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

fun BufferedSource.readAllLines(): List<String> {
    val lines = mutableListOf<String>()
    while (true) {
        val line = readUtf8Line() ?: break
        lines += line
    }
    return lines
}

fun BufferedSource.readChunkOrNull(chunkSize: Int): ByteArray? {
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

fun localReadFileRange(path: String, start: Long, end: Long): Result<ByteArray> {
    return try {
        val file = File(path)
        when {
            !file.exists() -> Result.failure(Exception("文件不存在"))
            !file.canRead() -> Result.failure(AuthorityException("没有权限读取该文件"))
            else -> {
                val fileLength = file.length()
                if (start < 0 || end > fileLength || start > end) {
                    Result.failure(Exception("无效的范围"))
                } else {
                    Result.success(
                        // 范围读取必须使用随机访问；否则每个分片都从头跳过会让越后的块越慢。
                        fileSystem.openReadOnly(path.toOkioPath()).use { handle ->
                            handle.source(start).buffer().use { source ->
                                source.readByteArray(end - start)
                            }
                        }
                    )
                }
            }
        }
    } catch (_: SecurityException) {
        Result.failure(AuthorityException("没有权限"))
    } catch (e: Exception) {
        Result.failure(Exception(e.message))
    }
}

fun readFileChunksWithFallback(
    path: String,
    chunkSize: Long
): Flow<Result<Pair<Long, ByteArray>>> = flow {
    val file = File(path)
    if (!file.exists()) {
        emit(Result.failure(Exception("文件不存在")))
        return@flow
    }
    if (chunkSize <= 0 || chunkSize > Int.MAX_VALUE) {
        emit(Result.failure(Exception("无效的块大小")))
        return@flow
    }
    if (file.canRead()) {
        if (file.length() == 0L) {
            emit(Result.success(0L to byteArrayOf()))
            return@flow
        }
        fileSystem.source(path.toOkioPath()).buffer().use { source ->
            val bufferSize = chunkSize.toInt()
            var currentIndex = 0L
            while (true) {
                val chunk = source.readChunkOrNull(bufferSize) ?: break
                emit(Result.success(currentIndex to chunk))
                currentIndex++
            }
        }
        return@flow
    }

    val openResult = ShizukuManager.withClient { client -> client.openFile(path, ParcelFileDescriptor.MODE_READ_ONLY) }
    if (openResult.isFailure) {
        emit(
            Result.failure(
                openResult.exceptionOrNull() ?: AuthorityException("没有权限读取该文件")
            )
        )
        return@flow
    }
    openResult.getOrNull()!!.use { descriptor ->
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).source().buffer().use { source ->
            val bufferSize = chunkSize.toInt()
            var currentIndex = 0L
            while (true) {
                val chunk = source.readChunkOrNull(bufferSize) ?: break
                emit(Result.success(currentIndex to chunk))
                currentIndex++
            }
        }
    }
}

fun localWriteBytes(
    path: String,
    fileSize: Long,
    data: ByteArray,
    offset: Long
): Result<Boolean> {
    return try {
        val file = File(path)
        file.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs()) {
                return Result.failure(Exception("无法创建父目录"))
            }
        }
        if (!file.exists()) {
            fileSystem.sink(path.toOkioPath()).buffer().use { }
        }
        if (fileSize == 0L) {
            return Result.success(true)
        }
        fileSystem.openReadWrite(path.toOkioPath()).use { handle ->
            if (handle.size() > fileSize) {
                handle.resize(fileSize)
            }
            handle.sink(offset).buffer().use { sink ->
                sink.write(data)
            }
        }
        Result.success(true)
    } catch (e: SecurityException) {
        Result.failure(AuthorityException("没有权限写入文件"))
    } catch (e: Exception) {
        Result.failure(Exception(e.messageWithType(), e))
    }
}

fun remoteWriteBytes(
    client: ShizukuFileServiceClient,
    path: String,
    fileSize: Long,
    data: ByteArray,
    offset: Long
): Result<Boolean> {
    val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
    return client.openFile(path, mode).mapCatching { descriptor ->
        descriptor.use { item ->
            ParcelFileDescriptor.AutoCloseOutputStream(item).use { stream ->
                val channel = stream.channel
                if (fileSize > 0L && channel.size() > fileSize) {
                    channel.truncate(fileSize)
                }
                channel.position(offset)
                channel.write(ByteBuffer.wrap(data))
                channel.force(true)
            }
        }
        true
    }
}

fun localCreateFile(path: String): Result<Boolean> = try {
    val file = File(path)
    if (!file.exists()) {
        file.parentFile?.let { parent ->
            if (!parent.exists()) {
                parent.mkdirs()
            }
        }
        fileSystem.sink(path.toOkioPath()).buffer().use { }
    }
    Result.success(file.exists())
} catch (e: Exception) {
    Result.failure(Exception(e.message))
}

fun localReadFileLines(path: String): List<String> {
    return fileSystem.source(path.toOkioPath()).buffer().use { source ->
        source.readAllLines()
    }
}

fun localAppendToFile(path: String, content: String) {
    fileSystem.appendingSink(path.toOkioPath()).buffer().use { sink ->
        sink.writeUtf8(content)
    }
}

fun remoteReadFile(
    client: ShizukuFileServiceClient,
    path: String
): Result<ByteArray> = client.openFile(path, ParcelFileDescriptor.MODE_READ_ONLY).mapCatching { descriptor ->
    descriptor.use { item ->
        ParcelFileDescriptor.AutoCloseInputStream(item).use { input ->
            ensureInMemoryReadAllowed(input.channel.size()).getOrElse { error -> throw error }
            input.source().buffer().use { source ->
                source.readByteArray()
            }
        }
    }
}

fun remoteReadFileRange(
    client: ShizukuFileServiceClient,
    path: String,
    start: Long,
    end: Long
): Result<ByteArray> = client.openFile(path, ParcelFileDescriptor.MODE_READ_ONLY).mapCatching { descriptor ->
    descriptor.use { item ->
        if (end < start) throw IllegalArgumentException("无效的范围")
        val expectedSize = end - start
        ParcelFileDescriptor.AutoCloseInputStream(item).use { input ->
            input.channel.position(start)
            input.source().buffer().use { source ->
                source.readByteArray(expectedSize)
            }
        }
    }
}


fun Throwable.messageWithType(): String {
    val rawMessage = message?.trim().orEmpty()
    val typeName = this::class.simpleName ?: "Exception"
    return when {
        rawMessage.isEmpty() -> typeName
        rawMessage.all { it == '-' || it.isDigit() } -> "$typeName: $rawMessage"
        else -> rawMessage
    }
}

inline fun <T> withShizukuFallback(
    primary: () -> Result<T>,
    fallback: (ShizukuFileServiceClient) -> Result<T>
): Result<T> {
    val primaryResult = primary()
    if (primaryResult.isSuccess) return primaryResult
    val error = primaryResult.exceptionOrNull()
    if (!error.isPermissionError()) return primaryResult
    val fallbackResult = ShizukuManager.withClient { client -> fallback(client) }
    return if (fallbackResult.isSuccess) fallbackResult else primaryResult
}

fun Throwable?.isPermissionError(): Boolean {
    return when (this) {
        is AuthorityException -> true
        is SecurityException -> true
        else -> {
            val message = this?.message ?: return false
            message.contains("没有权限") ||
                    message.contains("permission", ignoreCase = true) ||
                    message.contains("Permission", ignoreCase = true)
        }
    }
}
