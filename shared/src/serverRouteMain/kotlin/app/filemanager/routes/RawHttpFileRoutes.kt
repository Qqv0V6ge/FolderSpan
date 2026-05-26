@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class, kotlin.time.ExperimentalTime::class)

package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.getSocketDevice
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.*
import app.filemanager.service.http.client.normalizedTlsFingerprint
import app.filemanager.service.http.tls.TrustedDeviceCertificateStore
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_BUFFER_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_RANGE_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.http.transfer.HttpFileTransferStatusHeaders
import app.filemanager.service.http.transfer.HttpFileTransferStatusProvider
import app.filemanager.service.http.transfer.HttpTransferRuntimeTuning
import app.filemanager.service.path.DevicePathEntries
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.path.buildProtocolPathEntries
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.file.*
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.ui.theme.toSerializable
import app.filemanager.utils.*
import app.filemanager.utils.serializer.SocketDeviceSerializer
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime

internal suspend fun RawHttpApiDispatcher.handleFile(request: RawHttpRequest): RawHttpResponse {
    val isRawWrite = request.path == "/api/files/write-bytes"
    requireProtobuf(request, allowOctetStream = isRawWrite)?.let { return it }
    requireAuth(request)?.let { return it }
    val token = request.authToken().orEmpty()
    return when (request.path) {
        "/api/files/rename" -> fileBatch(fileService.renames(token, request.decodeProtobuf()))
        "/api/files/create-folder" -> fileBatch(fileService.createFolders(token, request.decodeProtobuf()))
        "/api/files/create-file" -> fileBatch(fileService.createFiles(token, request.decodeProtobuf()))
        "/api/files/delete" -> fileBatch(fileService.deletes(token, request.decodeProtobuf()))
        "/api/files/copy" -> handleCopyPath(request, token)
        "/api/files/copy-control" -> {
            val result = fileCopyService.controlCopy(token, request.decodeProtobuf<CopyPathControlRequest>())
            if (result.isSuccess) protobuf(result.toSerializableResult()) else fileFailure(result)
        }

        "/api/files/write-bytes" -> handleWriteBytes(request, token)
        "/api/files/read-bytes" -> handleReadBytes(request, token)
        "/api/files/stream-file" -> handleDeviceStreamFile(request, token)
        "/api/files/get-file-by-path" -> fileSimple(fileService.getFileByPath(token, request.decodeProtobuf()), "文件不存在")
        "/api/files/get-file-info-by-path" -> fileInfo(fileService.getFileInfoByPath(token, request.decodeProtobuf()), "文件不存在")
        "/api/files/get-file-by-path-and-name" -> fileSimple(fileService.getFileByPathAndName(token, request.decodeProtobuf()), "文件不存在")
        "/api/files/get-file-info-by-path-and-name" -> fileInfo(fileService.getFileInfoByPathAndName(token, request.decodeProtobuf()), "文件不存在")
        "/api/files/read-lines" -> {
            val result = fileService.readFileLines(token, request.decodeProtobuf<ReadFileLinesRequest>())
            if (result.isSuccess) protobuf(result.toSerializableResult()) else fileFailure(result)
        }

        "/api/files/append-content" -> withTransferStatus {
            val result = fileService.appendToFile(token, request.decodeProtobuf<AppendToFileRequest>())
            if (result.isSuccess) {
                protobuf(result.toSerializableResult(), extraHeaders = deviceTransferStatusHeaders())
            } else {
                fileFailure(result, extraHeaders = deviceTransferStatusHeaders())
            }
        }

        else -> protobufFailure(404, EmptyDataException())
    }
}

internal suspend fun RawHttpApiDispatcher.handleCopyPath(request: RawHttpRequest, token: String): RawHttpResponse {
    val body = request.decodeProtobuf<CopyPathRequest>()
    return RawHttpResponse.stream(
        statusCode = 200,
        headers = commonHeaders() + ("Content-Type" to OCTET_STREAM_CONTENT_TYPE),
    ) {
        suspend fun emit(progress: CopyPathProgress) {
            val bytes = ProtoBufCodec.encode(progress)
            write(bytes.size.toIntBytes())
            write(bytes)
            flush()
        }
        val result = fileCopyService.copyPath(token, body, ::emit)
        if (result.isFailure) {
            throw result.exceptionOrNull() ?: Exception("复制失败")
        }
    }
}

internal suspend fun RawHttpApiDispatcher.handleWriteBytes(request: RawHttpRequest, token: String): RawHttpResponse {
    return withTransferStatus {
        val metadata = request.header(WRITE_BYTES_STREAM_REQUEST_HEADER)
            ?: return@withTransferStatus fileFailure(
                Result.failure<Boolean>(IllegalArgumentException("缺少写入元数据")),
                extraHeaders = deviceTransferStatusHeaders()
            )
        val streamRequest = runCatching {
            ProtoBufCodec.decode<WriteBytesStreamRequest>(Base64.decode(metadata))
        }.getOrElse { error ->
            return@withTransferStatus fileFailure(
                Result.failure<Boolean>(IllegalArgumentException("写入元数据无效", error)),
                extraHeaders = deviceTransferStatusHeaders()
            )
        }
        val prepared = fileService.prepareWriteBytes(token, streamRequest).getOrElse { error ->
            return@withTransferStatus fileFailure(
                Result.failure<Boolean>(error),
                extraHeaders = deviceTransferStatusHeaders()
            )
        }
        val bodyReader = request.bodyReader
        val result = if (bodyReader != null) {
            if (bodyReader.contentLength != prepared.blockLength) {
                return@withTransferStatus fileFailure(
                    Result.failure<Boolean>(IllegalArgumentException("数据大小与声明的块长度不匹配")),
                    extraHeaders = deviceTransferStatusHeaders()
                )
            }
            FileUtils.writeByteStream(
                path = prepared.path,
                fileSize = prepared.fileSize,
                startOffset = prepared.blockOffset,
                expectedBytes = prepared.blockLength,
                bufferSize = rawRequestBodyBufferBytes(prepared.blockLength),
                readNext = { buffer, length ->
                    bodyReader.read(buffer, 0, length)
                },
                onBytesWritten = { _, _ -> },
            )
        } else {
            if (request.body.size.toLong() != prepared.blockLength) {
                return@withTransferStatus fileFailure(
                    Result.failure<Boolean>(IllegalArgumentException("数据大小与声明的块长度不匹配")),
                    extraHeaders = deviceTransferStatusHeaders()
                )
            }
            FileUtils.writeBytes(
                path = prepared.path,
                fileSize = prepared.fileSize,
                data = request.body,
                offset = prepared.blockOffset
            )
        }
        if (result.isSuccess) protobuf(result.toSerializableResult(), extraHeaders = deviceTransferStatusHeaders())
        else fileFailure(result, extraHeaders = deviceTransferStatusHeaders())
    }
}

internal suspend fun RawHttpApiDispatcher.handleReadBytes(request: RawHttpRequest, token: String): RawHttpResponse {
    return withTransferStatus {
        val body = request.decodeProtobuf<ReadBytesRequest>()
        val data = fileService.readBytes(token, body).getOrElse { error ->
            return@withTransferStatus fileFailure(
                Result.failure<ByteArray>(error),
                extraHeaders = deviceTransferStatusHeaders()
            )
        }
        val headers = commonHeaders() + deviceTransferStatusHeaders() + mapOf(
            "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
            "Cache-Control" to "no-cache"
        )
        rawBytes(data, OCTET_STREAM_CONTENT_TYPE, headers)
    }
}

internal suspend fun RawHttpApiDispatcher.handleDeviceStreamFile(request: RawHttpRequest, token: String): RawHttpResponse {
    return withTransferStatus {
        val body = request.decodeProtobuf<DeviceStreamFileRequest>()
        val prepared = fileService.prepareStreamFile(
            authToken = token,
            request = body,
            maxRangeLength = DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong(),
        ).getOrElse { error ->
            return@withTransferStatus fileFailure(
                Result.failure<ByteArray>(error),
                extraHeaders = deviceStreamTransferStatusHeaders()
            )
        }
        val headers = commonHeaders() + deviceStreamTransferStatusHeaders() + mapOf(
            "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
            "Cache-Control" to "no-cache"
        )
        if (prepared.requestSize == 0L) {
            return@withTransferStatus rawBytes(byteArrayOf(), OCTET_STREAM_CONTENT_TYPE, headers)
        }
        RawHttpResponse.stream(200, headers, contentLength = prepared.requestSize) {
            var bytesWritten = 0L
            FileUtils.readFileRangeChunks(
                path = prepared.path,
                start = prepared.startOffset,
                end = prepared.endOffset,
                chunkSize = DEVICE_DIRECT_STREAM_BUFFER_BYTES.toLong(),
            ).collect { chunkResult ->
                val (offset, data) = chunkResult.getOrElse { error -> throw error }
                if (offset != prepared.startOffset + bytesWritten) throw Exception("读取范围偏移不连续")
                write(data)
                bytesWritten += data.size
            }
            if (bytesWritten != prepared.requestSize) throw Exception("读取的数据长度与请求范围不匹配")
        }
    }
}

internal fun RawHttpApiDispatcher.fileBatch(result: Result<List<Result<Boolean>>>): RawHttpResponse {
    return if (result.isSuccess) {
        protobuf(
            Result.success(
                result.getOrDefault(emptyList()).map { item -> item.toSerializableResult() }
            ).toSerializableResult()
        )
    } else {
        fileFailure(result)
    }
}

internal fun RawHttpApiDispatcher.fileSimple(result: Result<FileSimpleInfo>, notFoundMessage: String): RawHttpResponse {
    return if (result.isSuccess) protobuf(result.toSerializableResult()) else when (val error = result.exceptionOrNull()) {
        is AuthorityException -> protobufFailure(403, error)
        is IllegalArgumentException -> protobufFailure(400, error)
        else -> protobufFailure(404, error ?: Exception(notFoundMessage))
    }
}

internal fun RawHttpApiDispatcher.fileInfo(result: Result<FileInfo>, notFoundMessage: String): RawHttpResponse {
    return if (result.isSuccess) protobuf(result.toSerializableResult()) else when (val error = result.exceptionOrNull()) {
        is AuthorityException -> protobufFailure(403, error)
        is IllegalArgumentException -> protobufFailure(400, error)
        else -> protobufFailure(404, error ?: Exception(notFoundMessage))
    }
}

internal fun RawHttpApiDispatcher.fileFailure(
    result: Result<*>,
    extraHeaders: Map<String, String> = emptyMap(),
): RawHttpResponse {
    return when (val error = result.exceptionOrNull()) {
        is AuthorityException -> protobufFailure(403, error, extraHeaders)
        is IllegalArgumentException -> protobufFailure(400, error, extraHeaders)
        else -> protobufFailure(500, error ?: Exception("文件操作失败"), extraHeaders)
    }
}
