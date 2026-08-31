package com.folderspan.routes

import com.folderspan.utils.FileAccessPermission
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.ParameterErrorException
import com.folderspan.service.data.ReadBytesRequest
import com.folderspan.service.data.WriteBytesStreamRequest
import com.folderspan.service.data.toSerializableResult
import com.folderspan.service.http.archive.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import com.folderspan.utils.ProtoBufCodec
import kotlin.io.encoding.Base64
import strings.AppStrings

internal suspend fun RawHttpApiDispatcher.handleDeviceArchiveDownload(
    request: RawHttpRequest,
    token: String,
): RawHttpResponse {
    val body = request.decodeProtobuf<FolderSpanArchiveDownloadRequest>()
    FolderSpanArchiveCodec.validateDownloadRequest(body)
    return withTransferStatus {
        RawHttpResponse.stream(
            statusCode = 200,
            headers = commonHeaders() + deviceStreamTransferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache",
            ),
        ) {
            write(FolderSpanArchiveCodec.MAGIC)
            body.entries.forEach { entry ->
                val normalizedRelativePath = FolderSpanArchiveCodec.normalizeRelativePath(entry.relativePath)
                if (entry.directory) {
                    writeArchiveHeader(
                        FolderSpanArchiveEntryHeader(
                            relativePath = normalizedRelativePath,
                            kind = FolderSpanArchiveEntryKind.Directory,
                            size = 0L,
                            modifiedTimeMillis = entry.modifiedTimeMillis,
                            hidden = entry.hidden,
                            mimeType = entry.mimeType,
                        )
                    )
                    return@forEach
                }
                val prepared = fileService.prepareReadBytes(
                    authToken = token,
                    request = ReadBytesRequest(entry.sourcePath, 0L, entry.size),
                    maxRangeLength = FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES,
                ).getOrElse { error -> throw error }
                writeArchiveHeader(
                    FolderSpanArchiveEntryHeader(
                        relativePath = normalizedRelativePath,
                        kind = FolderSpanArchiveEntryKind.File,
                        size = prepared.requestSize,
                        modifiedTimeMillis = entry.modifiedTimeMillis,
                        hidden = entry.hidden,
                        mimeType = entry.mimeType,
                    )
                )
                writeFileRangeToArchive(prepared.path, prepared.startOffset, prepared.endOffset)
            }
            write(FolderSpanArchiveCodec.headerLengthBytes(0))
            flush()
        }
    }
}

internal suspend fun RawHttpApiDispatcher.handleShareArchiveDownload(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<FolderSpanArchiveDownloadRequest>()
    FolderSpanArchiveCodec.validateDownloadRequest(body)
    val options = selectShareArchiveStreamOptions(body)
    return withTransferStatus {
        val token = request.authToken()
            ?: return@withTransferStatus shareFailure(
                AuthorityException(AppStrings.error_path_access_denied),
                transferStatusHeaders(),
            )
        RawHttpResponse.stream(
            statusCode = 200,
            headers = commonHeaders() + transferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache",
            ),
        ) {
            ArchiveStreamEncoder.encode(
                entries = body.entries,
                options = options,
                readFileChunks = { entry ->
                    val fileInfo = runCatching {
                        resolveSharedFileInfo(token, entry.sourcePath, request.buildShareTokenFingerprint())
                    }.getOrElse { error -> throw error }
                    if (fileInfo.isDirectory) {
                        throw ParameterErrorException(AppStrings.ui_not_supported_for_archiving_and_reading_directories)
                    }
                    if (fileInfo.size != entry.size) {
                        throw ParameterErrorException(AppStrings.ui_archive_file_size_has_changed)
                    }
                    if (fileInfo.size > FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) {
                        throw ParameterErrorException(AppStrings.ui_archive_file_reading_exceeds_the_threshold)
                    }
                    kotlinx.coroutines.flow.flow {
                        FileUtils.readFileRangeChunks(
                            FileAccessPermission.Allowed,
                            path = fileInfo.path,
                            start = 0L,
                            end = fileInfo.size,
                            chunkSize = FOLDER_SPAN_ARCHIVE_BUFFER_BYTES.toLong(),
                        ).collect { chunk -> emit(chunk.getOrThrow().second) }
                    }
                },
            ).collect { chunk -> write(chunk) }
            flush()
        }
    }
}

internal fun selectShareArchiveStreamOptions(
    request: FolderSpanArchiveDownloadRequest,
): FolderSpanArchiveStreamOptions {
    if (request.acceptedVersions.isEmpty() && request.acceptedCodecs.isEmpty()) {
        return FolderSpanArchiveStreamOptions(FolderSpanArchiveVersion.V1, FolderSpanArchiveCompressionCodec.NONE)
    }
    val localCodecs = FolderSpanArchivePlatformCompression.supportedCodecs
    return when {
        FolderSpanArchiveVersion.V2 in request.acceptedVersions -> {
            val codec = when {
                FolderSpanArchiveCompressionCodec.ZSTD in request.acceptedCodecs &&
                    FolderSpanArchiveCompressionCodec.ZSTD in localCodecs -> FolderSpanArchiveCompressionCodec.ZSTD
                FolderSpanArchiveCompressionCodec.NONE in request.acceptedCodecs &&
                    FolderSpanArchiveCompressionCodec.NONE in localCodecs -> FolderSpanArchiveCompressionCodec.NONE
                else -> throw ParameterErrorException("no mutually supported archive codec")
            }
            FolderSpanArchiveStreamOptions(FolderSpanArchiveVersion.V2, codec)
        }
        FolderSpanArchiveVersion.V1 in request.acceptedVersions &&
            FolderSpanArchiveCompressionCodec.NONE in request.acceptedCodecs &&
            FolderSpanArchiveCompressionCodec.NONE in localCodecs ->
            FolderSpanArchiveStreamOptions(
                FolderSpanArchiveVersion.V1,
                FolderSpanArchiveCompressionCodec.NONE,
            )
        else -> throw ParameterErrorException("no mutually supported archive version and codec")
    }
}

internal suspend fun RawHttpApiDispatcher.handleDeviceArchiveUpload(
    request: RawHttpRequest,
    token: String,
): RawHttpResponse {
    return withTransferStatus {
        val uploadRequest = request.archiveUploadRequestHeader()
            ?: return@withTransferStatus fileFailure(
                Result.failure<Boolean>(IllegalArgumentException(AppStrings.ui_missing_metadata_for_archiving_uploads)),
                extraHeaders = deviceTransferStatusHeaders(),
            )
        val reader = request.bodyReader
            ?: return@withTransferStatus fileFailure(
                Result.failure<Boolean>(IllegalArgumentException(AppStrings.ui_archive_upload_must_use_a_streaming_request_body)),
                extraHeaders = deviceTransferStatusHeaders(),
            )
        val result = runCatching {
            extractArchiveUpload(
                token = token,
                destinationRootPath = uploadRequest.destinationRootPath,
                reader = reader,
            )
            true
        }
        if (result.isSuccess) protobuf(result.toSerializableResult(), extraHeaders = deviceTransferStatusHeaders())
        else fileFailure(result, extraHeaders = deviceTransferStatusHeaders())
    }
}

private suspend fun RawHttpApiDispatcher.extractArchiveUpload(
    token: String,
    destinationRootPath: String,
    reader: RawHttpRequestBodyReader,
) {
    if (destinationRootPath.isBlank()) throw IllegalArgumentException(AppStrings.ui_archive_upload_target_path_cannot_be_empty)
    val magic = reader.readExactBytes(FolderSpanArchiveCodec.MAGIC.size)
    if (!magic.contentEquals(FolderSpanArchiveCodec.MAGIC)) throw IllegalArgumentException(AppStrings.ui_archive_flow_number_invalid)
    var entries = 0
    var totalPayloadBytes = 0L
    val filePaths = mutableSetOf<String>()
    while (true) {
        val headerSize = FolderSpanArchiveCodec.readHeaderLength(reader.readExactBytes(4))
        if (headerSize == 0) return
        if (headerSize !in 0..FOLDER_SPAN_ARCHIVE_BUFFER_BYTES) {
            throw IllegalArgumentException(AppStrings.ui_archive_header_length_invalid)
        }
        entries++
        if (entries > FOLDER_SPAN_ARCHIVE_MAX_ENTRIES) throw IllegalArgumentException(AppStrings.ui_number_of_entries_exceeds_the_limit)
        val header = FolderSpanArchiveCodec.decodeHeader(reader.readExactBytes(headerSize))
        val targetPath = buildArchiveTargetPath(destinationRootPath, header.relativePath)
        when (header.kind) {
            FolderSpanArchiveEntryKind.Directory -> {
                val result = fileService.createFolders(token, com.folderspan.service.data.CreateFolderRequest(listOf(targetPath)))
                val created = result.getOrElse { error -> throw error }.firstOrNull()
                if (created == null || created.isFailure || !created.getOrDefault(false)) {
                    throw created?.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_folder_creation_failed)
                }
            }

            FolderSpanArchiveEntryKind.File -> {
                if (!filePaths.add(targetPath)) throw IllegalArgumentException(AppStrings.ui_archive_file_path_duplication_arg0.format(arg0 = (header.relativePath)))
                if (header.size > FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) {
                    throw IllegalArgumentException(AppStrings.ui_archive_files_exceeding_the_threshold)
                }
                totalPayloadBytes += header.size
                if (totalPayloadBytes > FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES) {
                    throw IllegalArgumentException(AppStrings.ui_archive_total_exceeds_limit)
                }
                val prepared = fileService.prepareWriteBytes(
                    authToken = token,
                    request = WriteBytesStreamRequest(
                        fileSize = header.size,
                        blockIndex = 0L,
                        blockLength = header.size,
                        path = targetPath,
                        actualFileSizeText = header.size.toString(),
                        blockStartOffset = 0L,
                    )
                ).getOrElse { error -> throw error }
                val writeResult = reader.writeArchivePayloadToFile(
                    path = prepared.path,
                    fileSize = prepared.fileSize,
                    startOffset = prepared.blockOffset,
                    expectedBytes = prepared.blockLength,
                    bufferSize = rawRequestBodyBufferBytes(prepared.blockLength),
                )
                if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                    throw writeResult.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_archive_file_write_failure)
                }
            }
        }
    }
}

private suspend fun RawHttpResponseBodyWriter.writeArchiveHeader(header: FolderSpanArchiveEntryHeader) {
    val headerBytes = FolderSpanArchiveCodec.encodeHeader(header)
    write(FolderSpanArchiveCodec.headerLengthBytes(headerBytes.size))
    write(headerBytes)
}

internal suspend fun RawHttpRequestBodyReader.writeArchivePayloadToFile(
    path: String,
    fileSize: Long,
    startOffset: Long,
    expectedBytes: Long,
    bufferSize: Int,
): Result<Boolean> =
    FileUtils.writeByteStream(FileAccessPermission.Allowed,
        path = path,
        fileSize = fileSize,
        startOffset = startOffset,
        expectedBytes = expectedBytes,
        bufferSize = bufferSize,
        readNext = { buffer, length ->
            read(buffer, 0, length)
        },
        onBytesWritten = { _, _ -> },
    )

private suspend fun RawHttpResponseBodyWriter.writeFileRangeToArchive(path: String, startOffset: Long, endOffset: Long) {
    FileUtils.readFileRangeChunks(FileAccessPermission.Allowed,
        path = path,
        start = startOffset,
        end = endOffset,
        chunkSize = FOLDER_SPAN_ARCHIVE_BUFFER_BYTES.toLong(),
    ).collect { chunkResult ->
        val (_, data) = chunkResult.getOrElse { error -> throw error }
        write(data)
    }
}

private fun RawHttpRequest.archiveUploadRequestHeader(): FolderSpanArchiveUploadRequest? {
    val encoded = header(FOLDER_SPAN_ARCHIVE_UPLOAD_REQUEST_HEADER) ?: return null
    return runCatching {
        ProtoBufCodec.decode<FolderSpanArchiveUploadRequest>(Base64.decode(encoded))
    }.getOrNull()
}

private suspend fun RawHttpRequestBodyReader.readExactBytes(length: Int): ByteArray {
    if (length < 0) throw IllegalArgumentException(AppStrings.ui_read_length_invalid)
    val bytes = ByteArray(length)
    var offset = 0
    while (offset < length) {
        val read = read(bytes, offset, length - offset)
        if (read < 0) throw IllegalArgumentException(AppStrings.ui_archive_the_flow_before_it_ends)
        if (read == 0) continue
        offset += read
    }
    return bytes
}

private fun buildArchiveTargetPath(rootPath: String, relativePath: String): String {
    if (rootPath.isBlank()) throw IllegalArgumentException(AppStrings.ui_archive_upload_target_path_cannot_be_empty)
    return FolderSpanArchiveCodec.buildTargetPath(rootPath, relativePath, PathUtils.getPathSeparator().ifBlank { "/" })
}
