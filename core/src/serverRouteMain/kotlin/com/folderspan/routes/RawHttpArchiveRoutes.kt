package com.folderspan.routes

import com.folderspan.exception.AuthorityException
import com.folderspan.exception.ParameterErrorException
import com.folderspan.service.http.archive.ArchiveStreamEncoder
import com.folderspan.service.http.archive.FOLDER_SPAN_ARCHIVE_BUFFER_BYTES
import com.folderspan.service.http.archive.FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES
import com.folderspan.service.http.archive.FolderSpanArchiveCodec
import com.folderspan.service.http.archive.FolderSpanArchiveCompressionCodec
import com.folderspan.service.http.archive.FolderSpanArchiveDownloadRequest
import com.folderspan.service.http.archive.FolderSpanArchivePlatformCompression
import com.folderspan.service.http.archive.FolderSpanArchiveStreamOptions
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import strings.AppStrings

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
                    flow {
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
    require(request.acceptedCodecs.isNotEmpty()) { "archive codecs must be declared" }
    val localCodecs = FolderSpanArchivePlatformCompression.supportedCodecs
    val codec = when {
        FolderSpanArchiveCompressionCodec.ZSTD in request.acceptedCodecs &&
            FolderSpanArchiveCompressionCodec.ZSTD in localCodecs -> FolderSpanArchiveCompressionCodec.ZSTD
        FolderSpanArchiveCompressionCodec.NONE in request.acceptedCodecs &&
            FolderSpanArchiveCompressionCodec.NONE in localCodecs -> FolderSpanArchiveCompressionCodec.NONE
        else -> throw ParameterErrorException("no mutually supported archive codec")
    }
    return FolderSpanArchiveStreamOptions(codec)
}
