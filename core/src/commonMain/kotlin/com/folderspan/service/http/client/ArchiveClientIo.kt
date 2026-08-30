package com.folderspan.service.http.client

import com.folderspan.utils.FileAccessPermission
import com.folderspan.service.http.archive.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import strings.AppStrings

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
    require(magic.contentEquals(FolderSpanArchiveCodec.MAGIC)) { AppStrings.ui_archive_flow_number_invalid }

    val completed = linkedSetOf<String>()
    val filePaths = mutableSetOf<String>()
    var entryCount = 0
    var totalPayloadBytes = 0L

    try {
        while (true) {
            val headerSize = FolderSpanArchiveCodec.readHeaderLength(channel.readArchiveExactBytes(4))
            if (headerSize == 0) return completed
            require(headerSize in 1..FOLDER_SPAN_ARCHIVE_BUFFER_BYTES) { AppStrings.ui_archive_header_length_invalid }
            entryCount++
            require(entryCount <= FOLDER_SPAN_ARCHIVE_MAX_ENTRIES) { AppStrings.ui_number_of_entries_exceeds_the_limit }

            val header = FolderSpanArchiveCodec.decodeHeader(channel.readArchiveExactBytes(headerSize))
            val relativePath = FolderSpanArchiveCodec.normalizeRelativePath(header.relativePath)
            val targetPath = FolderSpanArchiveCodec.buildTargetPath(destinationRootPath, relativePath)
            when (header.kind) {
                FolderSpanArchiveEntryKind.Directory -> {
                    PathUtils.createDirectoryIfNotExists(FileAccessPermission.Allowed, targetPath)
                }

                FolderSpanArchiveEntryKind.File -> {
                    require(filePaths.add(relativePath)) { AppStrings.ui_archive_file_path_duplication_arg0.format(arg0 = (relativePath).toString()) }
                    require(header.size <= FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) { AppStrings.ui_archive_files_exceeding_the_threshold }
                    totalPayloadBytes += header.size
                    require(totalPayloadBytes <= FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES) { AppStrings.ui_archive_total_exceeds_limit }
                    createArchiveParentDirectoryIfNeeded(targetPath)
                    val write = channel.writeArchivePayloadToFile(
                        path = targetPath,
                        fileSize = header.size,
                    )
                    if (write.isFailure || !write.getOrDefault(false)) {
                        throw write.exceptionOrNull() ?: Exception(AppStrings.ui_inserting_archive_file_failed_arg0.format(arg0 = (relativePath).toString()))
                    }
                }

                else -> throw IllegalArgumentException(AppStrings.ui_archive_entry_type_invalid)
            }
            completed += relativePath
            onEntryWritten(relativePath)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw FolderSpanArchiveTransferException(
            message = e.message ?: AppStrings.ui_archive_transmission_failed,
            completedRelativePaths = completed.toSet(),
            cause = e,
        )
    }
}

private suspend fun ByteReadChannel.readArchiveExactBytes(length: Int): ByteArray {
    require(length >= 0) { AppStrings.ui_read_length_invalid }
    val bytes = ByteArray(length)
    readHttpRawByteRangeInto(
        expectedLength = length.toLong(),
        target = bytes,
        endOfStreamMessage = AppStrings.ui_archive_the_flow_before_it_ends,
    )
    return bytes
}

private suspend fun ByteReadChannel.writeArchivePayloadToFile(
    path: String,
    fileSize: Long,
): Result<Boolean> =
    FileUtils.writeByteStream(FileAccessPermission.Allowed,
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
        PathUtils.createDirectoryIfNotExists(FileAccessPermission.Allowed, parent)
    }
}
