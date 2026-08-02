package com.folderspan.routes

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
                val readPath = fileService.revalidatePreparedRead(token, prepared)
                    .getOrElse { error -> throw error }
                writeFileRangeToArchive(readPath, prepared.startOffset, prepared.endOffset)
            }
            write(FolderSpanArchiveCodec.headerLengthBytes(0))
            flush()
        }
    }
}

internal suspend fun RawHttpApiDispatcher.handleShareArchiveDownload(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<FolderSpanArchiveDownloadRequest>()
    FolderSpanArchiveCodec.validateDownloadRequest(body)
    return withTransferStatus {
        val token = request.authToken()
            ?: return@withTransferStatus shareFailure(AuthorityException("没有权限访问该路径"), transferStatusHeaders())
        val fingerprint = request.buildShareTokenFingerprint()
        RawHttpResponse.stream(
            statusCode = 200,
            headers = commonHeaders() + transferStatusHeaders() + mapOf(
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
                val fileInfo = runCatching {
                    resolveSharedFileInfo(token, entry.sourcePath, fingerprint)
                }.getOrElse { error -> throw error }
                if (fileInfo.isDirectory) throw ParameterErrorException("不支持归档读取目录")
                if (fileInfo.size != entry.size) throw ParameterErrorException("归档读取文件大小已变化")
                if (fileInfo.size > FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) {
                    throw ParameterErrorException("归档读取文件超过小文件阈值")
                }
                writeArchiveHeader(
                    FolderSpanArchiveEntryHeader(
                        relativePath = normalizedRelativePath,
                        kind = FolderSpanArchiveEntryKind.File,
                        size = fileInfo.size,
                        modifiedTimeMillis = entry.modifiedTimeMillis,
                        hidden = entry.hidden,
                        mimeType = entry.mimeType,
                    )
                )
                val revalidatedFileInfo = runCatching {
                    revalidateSharedFileInfo(
                        token,
                        entry.sourcePath,
                        fingerprint,
                        fileInfo,
                    )
                }.getOrElse { error -> throw error }
                writeFileRangeToArchive(revalidatedFileInfo.path, 0L, revalidatedFileInfo.size)
            }
            write(FolderSpanArchiveCodec.headerLengthBytes(0))
            flush()
        }
    }
}

internal suspend fun RawHttpApiDispatcher.handleDeviceArchiveUpload(
    request: RawHttpRequest,
    token: String,
): RawHttpResponse {
    return withTransferStatus {
        val uploadRequest = request.archiveUploadRequestHeader()
            ?: return@withTransferStatus fileFailure(
                Result.failure<Boolean>(IllegalArgumentException("缺少归档上传元数据")),
                extraHeaders = deviceTransferStatusHeaders(),
            )
        val reader = request.bodyReader
            ?: return@withTransferStatus fileFailure(
                Result.failure<Boolean>(IllegalArgumentException("归档上传必须使用流式请求体")),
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
    if (destinationRootPath.isBlank()) throw IllegalArgumentException("归档上传目标路径不能为空")
    val magic = reader.readExactBytes(FolderSpanArchiveCodec.MAGIC.size)
    if (!magic.contentEquals(FolderSpanArchiveCodec.MAGIC)) throw IllegalArgumentException("归档流魔数无效")
    var entries = 0
    var totalPayloadBytes = 0L
    val filePaths = mutableSetOf<String>()
    while (true) {
        val headerSize = FolderSpanArchiveCodec.readHeaderLength(reader.readExactBytes(4))
        if (headerSize == 0) return
        if (headerSize !in 0..FOLDER_SPAN_ARCHIVE_BUFFER_BYTES) {
            throw IllegalArgumentException("归档头长度无效")
        }
        entries++
        if (entries > FOLDER_SPAN_ARCHIVE_MAX_ENTRIES) throw IllegalArgumentException("归档条目数量超过限制")
        val header = FolderSpanArchiveCodec.decodeHeader(reader.readExactBytes(headerSize))
        val targetPath = buildArchiveTargetPath(destinationRootPath, header.relativePath)
        when (header.kind) {
            FolderSpanArchiveEntryKind.Directory -> {
                val result = fileService.createFolders(token, com.folderspan.service.data.CreateFolderRequest(listOf(targetPath)))
                val created = result.getOrElse { error -> throw error }.firstOrNull()
                if (created == null || created.isFailure || !created.getOrDefault(false)) {
                    throw created?.exceptionOrNull() ?: IllegalStateException("文件夹创建失败")
                }
            }

            FolderSpanArchiveEntryKind.File -> {
                if (!filePaths.add(targetPath)) throw IllegalArgumentException("归档文件路径重复: ${header.relativePath}")
                if (header.size > FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) {
                    throw IllegalArgumentException("归档文件超过小文件阈值")
                }
                totalPayloadBytes += header.size
                if (totalPayloadBytes > FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES) {
                    throw IllegalArgumentException("归档总长度超过限制")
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
                val writePath = fileService.revalidatePreparedWrite(token, prepared)
                    .getOrElse { error -> throw error }
                val writeResult = reader.writeArchivePayloadToFile(
                    path = writePath,
                    fileSize = prepared.fileSize,
                    startOffset = prepared.blockOffset,
                    expectedBytes = prepared.blockLength,
                    bufferSize = rawRequestBodyBufferBytes(prepared.blockLength),
                )
                if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                    throw writeResult.exceptionOrNull() ?: IllegalStateException("归档文件写入失败")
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
    FileUtils.writeByteStream(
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
    FileUtils.readFileRangeChunks(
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
    if (length < 0) throw IllegalArgumentException("读取长度无效")
    val bytes = ByteArray(length)
    var offset = 0
    while (offset < length) {
        val read = read(bytes, offset, length - offset)
        if (read < 0) throw IllegalArgumentException("归档流提前结束")
        if (read == 0) continue
        offset += read
    }
    return bytes
}

private fun buildArchiveTargetPath(rootPath: String, relativePath: String): String {
    if (rootPath.isBlank()) throw IllegalArgumentException("归档上传目标路径不能为空")
    return FolderSpanArchiveCodec.buildTargetPath(rootPath, relativePath, PathUtils.getPathSeparator().ifBlank { "/" })
}
