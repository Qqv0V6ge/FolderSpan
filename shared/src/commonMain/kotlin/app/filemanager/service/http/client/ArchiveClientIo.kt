package app.filemanager.service.http.client

import app.filemanager.service.http.archive.*
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException

internal class FileManagerArchiveTransferException(
    message: String,
    val completedRelativePaths: Set<String>,
    cause: Throwable? = null,
) : Exception(message, cause)

internal fun Throwable.completedArchiveRelativePaths(): Set<String> =
    when (this) {
        is FileManagerArchiveTransferException -> completedRelativePaths
        else -> cause?.completedArchiveRelativePaths().orEmpty()
    }

internal suspend fun extractFileManagerArchiveToLocal(
    channel: ByteReadChannel,
    destinationRootPath: String,
    onEntryWritten: suspend (String) -> Unit = {},
): Set<String> {
    val magic = channel.readArchiveExactBytes(FileManagerArchiveCodec.MAGIC.size)
    require(magic.contentEquals(FileManagerArchiveCodec.MAGIC)) { "归档流魔数无效" }

    val completed = linkedSetOf<String>()
    val filePaths = mutableSetOf<String>()
    var entryCount = 0
    var totalPayloadBytes = 0L

    try {
        while (true) {
            val headerSize = FileManagerArchiveCodec.readHeaderLength(channel.readArchiveExactBytes(4))
            if (headerSize == 0) return completed
            require(headerSize > 0 && headerSize <= FILE_MANAGER_ARCHIVE_BUFFER_BYTES) { "归档头长度无效" }
            entryCount++
            require(entryCount <= FILE_MANAGER_ARCHIVE_MAX_ENTRIES) { "归档条目数量超过限制" }

            val header = FileManagerArchiveCodec.decodeHeader(channel.readArchiveExactBytes(headerSize))
            val relativePath = FileManagerArchiveCodec.normalizeRelativePath(header.relativePath)
            val targetPath = FileManagerArchiveCodec.buildTargetPath(destinationRootPath, relativePath)
            when (header.kind) {
                FileManagerArchiveEntryKind.Directory -> {
                    PathUtils.createDirectoryIfNotExists(targetPath)
                }

                FileManagerArchiveEntryKind.File -> {
                    require(filePaths.add(relativePath)) { "归档文件路径重复: $relativePath" }
                    require(header.size <= FILE_MANAGER_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) { "归档文件超过小文件阈值" }
                    totalPayloadBytes += header.size
                    require(totalPayloadBytes <= FILE_MANAGER_ARCHIVE_MAX_PAYLOAD_BYTES) { "归档总长度超过限制" }
                    createArchiveParentDirectoryIfNeeded(targetPath)
                    val write = channel.writeArchivePayloadToFile(
                        path = targetPath,
                        fileSize = header.size,
                    )
                    if (write.isFailure || !write.getOrDefault(false)) {
                        throw write.exceptionOrNull() ?: Exception("写入归档文件失败: $relativePath")
                    }
                }

                else -> throw IllegalArgumentException("归档条目类型无效")
            }
            completed += relativePath
            onEntryWritten(relativePath)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw FileManagerArchiveTransferException(
            message = e.message ?: "归档传输失败",
            completedRelativePaths = completed.toSet(),
            cause = e,
        )
    }
}

private suspend fun ByteReadChannel.readArchiveExactBytes(length: Int): ByteArray {
    require(length >= 0) { "读取长度无效" }
    val bytes = ByteArray(length)
    readHttpRawByteRangeInto(
        expectedLength = length.toLong(),
        target = bytes,
        endOfStreamMessage = "归档流提前结束",
    )
    return bytes
}

private suspend fun ByteReadChannel.writeArchivePayloadToFile(
    path: String,
    fileSize: Long,
): Result<Boolean> =
    FileUtils.writeByteStream(
        path = path,
        fileSize = fileSize,
        startOffset = 0L,
        expectedBytes = fileSize,
        bufferSize = FILE_MANAGER_ARCHIVE_BUFFER_BYTES,
        readNext = { buffer, length ->
            readAvailable(buffer, 0, length)
        },
        onBytesWritten = { _, _ -> },
    )

private fun createArchiveParentDirectoryIfNeeded(path: String) {
    val separator = PathUtils.getPathSeparator().ifBlank { "/" }
    val parent = path.substringBeforeLast(separator, missingDelimiterValue = "")
    if (parent.isNotBlank()) {
        PathUtils.createDirectoryIfNotExists(parent)
    }
}
