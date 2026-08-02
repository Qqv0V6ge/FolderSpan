package com.folderspan.service.http.client

import com.folderspan.security.DestinationOperation
import com.folderspan.security.LocalFileStagingTransaction
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.platformDestinationContainment
import com.folderspan.service.http.archive.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException

internal class FolderSpanArchiveTransferException(
    message: String,
    val completedRelativePaths: Set<String>,
    cause: Throwable? = null,
) : Exception(message, cause)

internal fun Throwable.completedArchiveRelativePaths(): Set<String> =
    when (this) {
        is FolderSpanArchiveTransferException -> completedRelativePaths
        else -> cause?.completedArchiveRelativePaths().orEmpty()
    }

internal suspend fun extractFolderSpanArchiveToLocal(
    channel: ByteReadChannel,
    destinationRootPath: String,
    onEntryWritten: suspend (String) -> Unit = {},
): Set<String> {
    val magic = channel.readArchiveExactBytes(FolderSpanArchiveCodec.MAGIC.size)
    require(magic.contentEquals(FolderSpanArchiveCodec.MAGIC)) { "归档流魔数无效" }

    val completed = linkedSetOf<String>()
    val filePaths = mutableSetOf<String>()
    var entryCount = 0
    var totalPayloadBytes = 0L

    try {
        while (true) {
            val headerSize = FolderSpanArchiveCodec.readHeaderLength(channel.readArchiveExactBytes(4))
            if (headerSize == 0) return completed
            require(headerSize in 1..FOLDER_SPAN_ARCHIVE_BUFFER_BYTES) { "归档头长度无效" }
            entryCount++
            require(entryCount <= FOLDER_SPAN_ARCHIVE_MAX_ENTRIES) { "归档条目数量超过限制" }

            val header = FolderSpanArchiveCodec.decodeHeader(channel.readArchiveExactBytes(headerSize))
            val untrustedRelativePath = UntrustedRelativePath.parse(
                FolderSpanArchiveCodec.normalizeRelativePath(header.relativePath),
            )
            val relativePath = untrustedRelativePath.normalized
            when (header.kind) {
                FolderSpanArchiveEntryKind.Directory -> {
                    val targetPath = platformDestinationContainment()
                        .resolve(
                            authorizedRoot = destinationRootPath,
                            relativePath = untrustedRelativePath,
                            operation = DestinationOperation.ArchiveExtract,
                        )
                        .getOrThrow()
                        .targetPath
                    PathUtils.createDirectoryIfNotExists(targetPath)
                }

                FolderSpanArchiveEntryKind.File -> {
                    require(filePaths.add(relativePath)) { "归档文件路径重复: $relativePath" }
                    require(header.size <= FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) { "归档文件超过小文件阈值" }
                    totalPayloadBytes += header.size
                    require(totalPayloadBytes <= FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES) { "归档总长度超过限制" }
                    var targetPath = platformDestinationContainment()
                        .resolve(
                            authorizedRoot = destinationRootPath,
                            relativePath = untrustedRelativePath,
                            operation = DestinationOperation.ArchiveExtract,
                        )
                        .getOrThrow()
                        .targetPath
                    createArchiveParentDirectoryIfNeeded(targetPath)
                    targetPath = platformDestinationContainment()
                        .resolve(
                            authorizedRoot = destinationRootPath,
                            relativePath = untrustedRelativePath,
                            operation = DestinationOperation.ArchiveExtract,
                        )
                        .getOrThrow()
                        .targetPath
                    val transaction = LocalFileStagingTransaction(
                        finalPath = targetPath,
                        expectedBytes = header.size,
                    )
                    transaction.prepare().getOrThrow()
                    val write = channel.writeArchivePayloadToFile(
                        path = transaction.stagingPath,
                        fileSize = header.size,
                    )
                    if (write.isFailure || !write.getOrDefault(false)) {
                        transaction.rollback()
                        throw write.exceptionOrNull() ?: Exception("写入归档文件失败: $relativePath")
                    }
                    transaction.commit().getOrThrow()
                }

                else -> throw IllegalArgumentException("归档条目类型无效")
            }
            completed += relativePath
            onEntryWritten(relativePath)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw FolderSpanArchiveTransferException(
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
        bufferSize = FOLDER_SPAN_ARCHIVE_BUFFER_BYTES,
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
