@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package app.filemanager.routes

import app.filemanager.exception.AuthorityException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.service.data.ReadBytesRequest
import app.filemanager.service.data.WriteBytesStreamRequest
import app.filemanager.service.data.toSerializableResult
import app.filemanager.service.http.archive.*
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import app.filemanager.utils.ProtoBufCodec
import kotlin.io.encoding.Base64

internal suspend fun RawHttpApiDispatcher.handleDeviceArchiveDownload(
    request: RawHttpRequest,
    token: String,
): RawHttpResponse {
    val body = request.decodeProtobuf<FileManagerArchiveDownloadRequest>()
    FileManagerArchiveCodec.validateDownloadRequest(body)
    return withTransferStatus {
        RawHttpResponse.stream(
            statusCode = 200,
            headers = commonHeaders() + deviceStreamTransferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache",
            ),
        ) {
            write(FileManagerArchiveCodec.MAGIC)
            body.entries.forEach { entry ->
                val normalizedRelativePath = FileManagerArchiveCodec.normalizeRelativePath(entry.relativePath)
                if (entry.directory) {
                    writeArchiveHeader(
                        FileManagerArchiveEntryHeader(
                            relativePath = normalizedRelativePath,
                            kind = FileManagerArchiveEntryKind.Directory,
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
                    maxRangeLength = FILE_MANAGER_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES,
                ).getOrElse { error -> throw error }
                writeArchiveHeader(
                    FileManagerArchiveEntryHeader(
                        relativePath = normalizedRelativePath,
                        kind = FileManagerArchiveEntryKind.File,
                        size = prepared.requestSize,
                        modifiedTimeMillis = entry.modifiedTimeMillis,
                        hidden = entry.hidden,
                        mimeType = entry.mimeType,
                    )
                )
                writeFileRangeToArchive(prepared.path, prepared.startOffset, prepared.endOffset)
            }
            write(FileManagerArchiveCodec.headerLengthBytes(0))
            flush()
        }
    }
}

internal suspend fun RawHttpApiDispatcher.handleShareArchiveDownload(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<FileManagerArchiveDownloadRequest>()
    FileManagerArchiveCodec.validateDownloadRequest(body)
    return withTransferStatus {
        val token = request.authToken()
            ?: return@withTransferStatus shareFailure(AuthorityException("没有权限访问该路径"), transferStatusHeaders())
        RawHttpResponse.stream(
            statusCode = 200,
            headers = commonHeaders() + transferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache",
            ),
        ) {
            write(FileManagerArchiveCodec.MAGIC)
            body.entries.forEach { entry ->
                val normalizedRelativePath = FileManagerArchiveCodec.normalizeRelativePath(entry.relativePath)
                if (entry.directory) {
                    writeArchiveHeader(
                        FileManagerArchiveEntryHeader(
                            relativePath = normalizedRelativePath,
                            kind = FileManagerArchiveEntryKind.Directory,
                            size = 0L,
                            modifiedTimeMillis = entry.modifiedTimeMillis,
                            hidden = entry.hidden,
                            mimeType = entry.mimeType,
                        )
                    )
                    return@forEach
                }
                val fileInfo = runCatching {
                    resolveSharedFileInfo(token, entry.sourcePath, request.buildShareTokenFingerprint())
                }.getOrElse { error -> throw error }
                if (fileInfo.isDirectory) throw ParameterErrorException("不支持归档读取目录")
                if (fileInfo.size != entry.size) throw ParameterErrorException("归档读取文件大小已变化")
                if (fileInfo.size > FILE_MANAGER_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) {
                    throw ParameterErrorException("归档读取文件超过小文件阈值")
                }
                writeArchiveHeader(
                    FileManagerArchiveEntryHeader(
                        relativePath = normalizedRelativePath,
                        kind = FileManagerArchiveEntryKind.File,
                        size = fileInfo.size,
                        modifiedTimeMillis = entry.modifiedTimeMillis,
                        hidden = entry.hidden,
                        mimeType = entry.mimeType,
                    )
                )
                writeFileRangeToArchive(fileInfo.path, 0L, fileInfo.size)
            }
            write(FileManagerArchiveCodec.headerLengthBytes(0))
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
    val magic = reader.readExactBytes(FileManagerArchiveCodec.MAGIC.size)
    if (!magic.contentEquals(FileManagerArchiveCodec.MAGIC)) throw IllegalArgumentException("归档流魔数无效")
    var entries = 0
    var totalPayloadBytes = 0L
    val filePaths = mutableSetOf<String>()
    while (true) {
        val headerSize = FileManagerArchiveCodec.readHeaderLength(reader.readExactBytes(4))
        if (headerSize == 0) return
        if (headerSize < 0 || headerSize > FILE_MANAGER_ARCHIVE_BUFFER_BYTES) {
            throw IllegalArgumentException("归档头长度无效")
        }
        entries++
        if (entries > FILE_MANAGER_ARCHIVE_MAX_ENTRIES) throw IllegalArgumentException("归档条目数量超过限制")
        val header = FileManagerArchiveCodec.decodeHeader(reader.readExactBytes(headerSize))
        val targetPath = buildArchiveTargetPath(destinationRootPath, header.relativePath)
        when (header.kind) {
            FileManagerArchiveEntryKind.Directory -> {
                val result = fileService.createFolders(token, app.filemanager.service.data.CreateFolderRequest(listOf(targetPath)))
                val created = result.getOrElse { error -> throw error }.firstOrNull()
                if (created == null || created.isFailure || !created.getOrDefault(false)) {
                    throw created?.exceptionOrNull() ?: IllegalStateException("文件夹创建失败")
                }
            }

            FileManagerArchiveEntryKind.File -> {
                if (!filePaths.add(targetPath)) throw IllegalArgumentException("归档文件路径重复: ${header.relativePath}")
                if (header.size > FILE_MANAGER_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES) {
                    throw IllegalArgumentException("归档文件超过小文件阈值")
                }
                totalPayloadBytes += header.size
                if (totalPayloadBytes > FILE_MANAGER_ARCHIVE_MAX_PAYLOAD_BYTES) {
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
                val writeResult = reader.writeArchivePayloadToFile(
                    path = prepared.path,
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

private suspend fun RawHttpResponseBodyWriter.writeArchiveHeader(header: FileManagerArchiveEntryHeader) {
    val headerBytes = FileManagerArchiveCodec.encodeHeader(header)
    write(FileManagerArchiveCodec.headerLengthBytes(headerBytes.size))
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
        chunkSize = FILE_MANAGER_ARCHIVE_BUFFER_BYTES.toLong(),
    ).collect { chunkResult ->
        val (_, data) = chunkResult.getOrElse { error -> throw error }
        write(data)
    }
}

private fun RawHttpRequest.archiveUploadRequestHeader(): FileManagerArchiveUploadRequest? {
    val encoded = header(FILE_MANAGER_ARCHIVE_UPLOAD_REQUEST_HEADER) ?: return null
    return runCatching {
        ProtoBufCodec.decode<FileManagerArchiveUploadRequest>(Base64.decode(encoded))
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
    return FileManagerArchiveCodec.buildTargetPath(rootPath, relativePath, PathUtils.getPathSeparator().ifBlank { "/" })
}
