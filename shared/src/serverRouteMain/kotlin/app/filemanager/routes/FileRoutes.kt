package app.filemanager.routes

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.exception.AuthorityException
import app.filemanager.plugins.*
import app.filemanager.service.data.*
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.transfer.HttpFileTransferStatusProvider
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.utils.CryptoProtoBuf
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

private const val FILE_STREAM_RESPONSE_CHUNK_BYTES = 1024 * 1024

@OptIn(ExperimentalSerializationApi::class, ExperimentalEncodingApi::class)
fun Route.fileRoutes(): KoinComponent {
    return object : KoinComponent {
        private val deviceCertificateState by inject<DeviceCertificateState>()
        private val fileService by lazy {
            DeviceFileService(
                deviceCertificateState,
                maxByteRangeLength = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
            )
        }
        private val fileCopyService by lazy { DeviceFileCopyService(deviceCertificateState) }

        init {
            route("/api/files") {
                install(AuthRequired)
                install(ProtobufRequest)

                post("/rename") {
                    try {
                        val request = call.receiveProtobuf<RenameRequest>()
                        LogKit.i("重命名请求: count=${request.renameInfos.size}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileBatchResult(
                            result = fileService.renames(token, request),
                            successLog = "重命名完成",
                            forbiddenMessage = "没有权限",
                            badRequestMessage = "重命名信息不能为空",
                        )
                    } catch (e: Exception) {
                        LogKit.e("重命名异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/create-folder") {
                    try {
                        val request = call.receiveProtobuf<CreateFolderRequest>()
                        LogKit.i("创建文件夹请求: count=${request.paths.size}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileBatchResult(
                            result = fileService.createFolders(token, request),
                            successLog = "创建文件夹完成",
                            forbiddenMessage = "没有权限",
                            badRequestMessage = "文件夹名称不能为空",
                        )
                    } catch (e: Exception) {
                        LogKit.e("创建文件夹异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/copy") {
                    try {
                        val request = call.receiveProtobuf<CopyPathRequest>()
                        LogKit.i("设备内复制请求: src=${request.srcPath}, dest=${request.destPath}")
                        val token = call.getAuthToken().orEmpty()

                        call.response.headers.append(HttpHeaders.CacheControl, "no-cache")
                        call.response.headers.append(HttpHeaders.Connection, "keep-alive")
                        call.response.headers.append("Access-Control-Allow-Origin", "*")

                        call.respondBytesWriter(contentType = ContentType.Application.OctetStream) {
                            suspend fun emitProgress(progress: CopyPathProgress) {
                                val bytes = CryptoProtoBuf.encode(progress)
                                writeInt(bytes.size)
                                writeFully(bytes)
                                flush()
                            }
                            val copyResult = fileCopyService.copyPath(token, request, ::emitProgress)
                            if (copyResult.isFailure) {
                                val error = copyResult.exceptionOrNull()
                                when (error) {
                                    is AuthorityException -> throw IllegalStateException(error.message ?: "没有权限")
                                    is IllegalArgumentException -> throw IllegalArgumentException(error.message ?: "复制路径不能为空")
                                    else -> throw (error ?: IllegalStateException("复制失败"))
                                }
                            }
                        }
                    } catch (e: Exception) {
                        LogKit.e("设备内复制异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/copy-control") {
                    try {
                        val request = call.receiveProtobuf<CopyPathControlRequest>()
                        val token = call.getAuthToken().orEmpty()
                        val result = fileCopyService.controlCopy(token, request)
                        if (result.isSuccess) {
                            call.respondProtobuf(result.getOrDefault(false))
                        } else {
                            call.respondFileFailure(
                                result = result,
                                forbiddenMessage = "没有权限控制复制任务",
                                badRequestMessage = "请求标识不能为空",
                                genericFailure = "复制控制失败",
                            )
                        }
                    } catch (e: Exception) {
                        LogKit.e("设备复制控制异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/delete") {
                    try {
                        val request = call.receiveProtobuf<DeleteRequest>()
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileBatchResult(
                            result = fileService.deletes(token, request),
                            successLog = "删除完成",
                            forbiddenMessage = "没有权限",
                            badRequestMessage = "删除路径不能为空",
                        )
                    } catch (e: Exception) {
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/write-bytes") {
                    HttpFileTransferStatusProvider.trackRequest {
                        try {
                            val metadata = call.request.headers[WRITE_BYTES_STREAM_REQUEST_HEADER]
                            if (metadata.isNullOrBlank()) {
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondFileFailure(
                                    result = Result.failure<Boolean>(IllegalArgumentException("缺少写入元数据")),
                                    forbiddenMessage = "没有权限写入该路径",
                                    badRequestMessage = "写入参数无效",
                                    genericFailure = "写入文件失败",
                                )
                                return@trackRequest
                            }
                            val request = runCatching {
                                CryptoProtoBuf.decode<WriteBytesStreamRequest>(Base64.decode(metadata))
                            }.getOrElse { error ->
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondFileFailure(
                                    result = Result.failure<Boolean>(
                                        IllegalArgumentException("写入元数据无效", error)
                                    ),
                                    forbiddenMessage = "没有权限写入该路径",
                                    badRequestMessage = "写入参数无效",
                                    genericFailure = "写入文件失败",
                                )
                                return@trackRequest
                            }
                            val token = call.getAuthToken().orEmpty()
                            val preparedResult = fileService.prepareWriteBytes(token, request)
                            if (preparedResult.isFailure) {
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondFileFailure(
                                    result = preparedResult,
                                    forbiddenMessage = "没有权限写入该路径",
                                    badRequestMessage = "写入参数无效",
                                    genericFailure = "写入文件失败",
                                )
                                return@trackRequest
                            }
                            val prepared = preparedResult.getOrThrow()
                            val data = call.receive<ByteArray>()
                            if (data.size.toLong() != prepared.blockLength) {
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondFileFailure(
                                    result = Result.failure<Boolean>(IllegalArgumentException("数据大小与声明的块长度不匹配")),
                                    forbiddenMessage = "没有权限写入该路径",
                                    badRequestMessage = "写入参数无效",
                                    genericFailure = "写入文件失败",
                                )
                                return@trackRequest
                            }

                            val ranges = flowOf(prepared.blockOffset to data)

                            val writeResult = FileUtils.writeByteRanges(
                                path = prepared.path,
                                fileSize = prepared.fileSize,
                                ranges = ranges,
                            ) { _, _ -> }
                            if (writeResult.isSuccess && writeResult.getOrDefault(false)) {
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondProtobuf(true)
                            } else {
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondFileFailure(
                                    result = writeResult,
                                    forbiddenMessage = "没有权限写入该路径",
                                    badRequestMessage = "写入参数无效",
                                    genericFailure = "写入文件失败",
                                )
                            }
                        } catch (e: Exception) {
                            LogKit.e("写入块异常: ${e.message}", e)
                            call.appendDeviceFileTransferStatusHeaders()
                            call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                        }
                    }
                }

                post("/read-bytes") {
                    HttpFileTransferStatusProvider.trackRequest {
                        try {
                            val request = call.receiveProtobuf<ReadBytesRequest>()
                            val token = call.getAuthToken().orEmpty()
                            val preparedResult = fileService.prepareReadBytes(token, request)
                            if (preparedResult.isFailure) {
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondFileFailure(
                                    result = preparedResult,
                                    forbiddenMessage = "没有权限读取该路径",
                                    badRequestMessage = "读取参数无效",
                                    genericFailure = "读取文件失败",
                                )
                                return@trackRequest
                            }

                            val prepared = preparedResult.getOrThrow()
                            if (prepared.requestSize == 0L) {
                                call.response.header(HttpHeaders.CacheControl, "no-cache")
                                call.response.header(HttpHeaders.ContentLength, "0")
                                call.appendDeviceFileTransferStatusHeaders()
                                call.respondBytes(byteArrayOf(), ContentType.Application.OctetStream)
                                return@trackRequest
                            }

                            call.response.header(HttpHeaders.CacheControl, "no-cache")
                            call.response.header(HttpHeaders.ContentLength, prepared.requestSize.toString())
                            call.appendDeviceFileTransferStatusHeaders()
                            call.respondBytesWriter(
                                contentType = ContentType.Application.OctetStream,
                                contentLength = prepared.requestSize,
                            ) {
                                var bytesWritten = 0L
                                FileUtils.readFileRangeChunks(
                                    path = prepared.path,
                                    start = prepared.startOffset,
                                    end = prepared.endOffset,
                                    chunkSize = FILE_STREAM_RESPONSE_CHUNK_BYTES.toLong(),
                                ).collect { chunkResult ->
                                    val (offset, data) = chunkResult.getOrElse { error -> throw error }
                                    if (offset != prepared.startOffset + bytesWritten) {
                                        throw Exception("读取范围偏移不连续")
                                    }
                                    writeFully(data)
                                    bytesWritten += data.size
                                }
                                if (bytesWritten != prepared.requestSize) {
                                    throw Exception("读取的数据长度与请求范围不匹配")
                                }
                            }
                        } catch (e: Exception) {
                            LogKit.e("读取范围异常: ${e.message}", e)
                            call.appendDeviceFileTransferStatusHeaders()
                            call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                        }
                    }
                }

                post("/stream-file") {
                    HttpFileTransferStatusProvider.trackRequest {
                        try {
                            val request = call.receiveProtobuf<DeviceStreamFileRequest>()
                            val token = call.getAuthToken().orEmpty()
                            val preparedResult = fileService.prepareStreamFile(
                                authToken = token,
                                request = request,
                                maxRangeLength = HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong(),
                            )
                            if (preparedResult.isFailure) {
                                call.appendDeviceFileTransferStatusHeaders(
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES
                                )
                                call.respondFileFailure(
                                    result = preparedResult,
                                    forbiddenMessage = "没有权限读取该路径",
                                    badRequestMessage = "读取参数无效",
                                    genericFailure = "读取文件失败",
                                )
                                return@trackRequest
                            }

                            val prepared = preparedResult.getOrThrow()
                            if (prepared.requestSize == 0L) {
                                call.response.header(HttpHeaders.CacheControl, "no-cache")
                                call.response.header(HttpHeaders.ContentLength, "0")
                                call.appendDeviceFileTransferStatusHeaders(
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES
                                )
                                call.respondBytes(byteArrayOf(), ContentType.Application.OctetStream)
                                return@trackRequest
                            }

                            call.response.header(HttpHeaders.CacheControl, "no-cache")
                            call.response.header(HttpHeaders.ContentLength, prepared.requestSize.toString())
                            call.appendDeviceFileTransferStatusHeaders(
                                HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES
                            )
                            call.respondBytesWriter(
                                contentType = ContentType.Application.OctetStream,
                                contentLength = prepared.requestSize,
                            ) {
                                var bytesWritten = 0L
                                FileUtils.readFileRangeChunks(
                                    path = prepared.path,
                                    start = prepared.startOffset,
                                    end = prepared.endOffset,
                                    chunkSize = HttpRouteClientManager.DEVICE_DIRECT_STREAM_BUFFER_BYTES.toLong(),
                                ).collect { chunkResult ->
                                    val (offset, data) = chunkResult.getOrElse { error -> throw error }
                                    if (offset != prepared.startOffset + bytesWritten) {
                                        throw Exception("读取范围偏移不连续")
                                    }
                                    writeFully(data)
                                    bytesWritten += data.size
                                }
                                if (bytesWritten != prepared.requestSize) {
                                    throw Exception("读取的数据长度与请求范围不匹配")
                                }
                            }
                        } catch (e: Exception) {
                            LogKit.e("长流读取范围异常: ${e.message}", e)
                            call.appendDeviceFileTransferStatusHeaders(
                                HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES
                            )
                            call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                        }
                    }
                }

                post("/get-file-by-path") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathRequest>()
                        LogKit.i("按路径获取文件请求: ${request.path}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileSimpleInfoLookup(
                            result = fileService.getFileByPath(token, request),
                            successLog = "按路径获取文件成功",
                            notFoundMessage = "文件不存在",
                        )
                    } catch (e: Exception) {
                        LogKit.e("按路径获取文件异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                // 返回完整 FileInfo（含权限/用户/组）——通过路径
                post("/get-file-info-by-path") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathRequest>()
                        LogKit.i("按路径获取文件详情请求: ${request.path}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileInfoLookup(
                            result = fileService.getFileInfoByPath(token, request),
                            successLog = "按路径获取文件详情成功",
                            notFoundMessage = "文件不存在",
                        )
                    } catch (e: Exception) {
                        LogKit.e("按路径获取文件详情异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/get-file-by-path-and-name") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathAndNameRequest>()
                        LogKit.i("按路径+名称获取文件请求: ${request.path}/${request.name}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileSimpleInfoLookup(
                            result = fileService.getFileByPathAndName(token, request),
                            successLog = "按路径+名称获取文件成功",
                            notFoundMessage = "文件不存在",
                        )
                    } catch (e: Exception) {
                        LogKit.e("按路径+名称获取文件异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                // 返回完整 FileInfo（含权限/用户/组）——通过路径与文件名
                post("/get-file-info-by-path-and-name") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathAndNameRequest>()
                        LogKit.i("按路径+名称获取文件详情请求: ${request.path}/${request.name}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileInfoLookup(
                            result = fileService.getFileInfoByPathAndName(token, request),
                            successLog = "按路径+名称获取文件详情成功",
                            notFoundMessage = "文件不存在",
                        )
                    } catch (e: Exception) {
                        LogKit.e("按路径+名称获取文件详情异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/create-file") {
                    try {
                        val request = call.receiveProtobuf<CreateFileRequest>()
                        LogKit.i("创建文件请求: count=${request.paths.size}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondFileBatchResult(
                            result = fileService.createFiles(token, request),
                            successLog = "创建文件完成",
                            forbiddenMessage = "没有权限",
                            badRequestMessage = "文件名称不能为空",
                        )
                    } catch (e: Exception) {
                        LogKit.e("创建文件异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/read-lines") {
                    try {
                        val request = call.receiveProtobuf<ReadFileLinesRequest>()
                        LogKit.i("读取文件行请求: path=${request.path}")
                        val token = call.getAuthToken().orEmpty()
                        val result = fileService.readFileLines(token, request)
                        if (result.isSuccess) {
                            val lines = result.getOrDefault(emptyList())
                            LogKit.d("读取文件行成功: path=${request.path}, lines=${lines.size}")
                            call.respondProtobuf(lines)
                        } else {
                            call.respondFileFailure(
                                result = result,
                                forbiddenMessage = "没有权限读取该文件",
                                badRequestMessage = "路径不能为空",
                                genericFailure = "读取文件行失败",
                            )
                        }
                    } catch (e: Exception) {
                        LogKit.e("读取文件行失败: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/append-content") {
                    HttpFileTransferStatusProvider.trackRequest {
                        try {
                            val request = call.receiveProtobuf<AppendToFileRequest>()
                            LogKit.i("追加文件内容请求: path=${request.path}, contentLength=${request.content.length}")
                            val token = call.getAuthToken().orEmpty()
                            call.respondBooleanResult(
                                result = fileService.appendToFile(token, request),
                                successLog = "追加文件内容成功: path=${request.path}",
                                forbiddenMessage = "没有权限写入该文件",
                                badRequestMessage = "路径不能为空",
                                genericFailure = "追加文件内容失败",
                            )
                        } catch (e: Exception) {
                            LogKit.e("追加文件内容失败: ${e.message}", e)
                            call.appendDeviceFileTransferStatusHeaders()
                            call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                        }
                    }
                }
            }
        }

        private suspend fun ApplicationCall.respondFileBatchResult(
            result: Result<List<Result<Boolean>>>,
            successLog: String,
            forbiddenMessage: String,
            badRequestMessage: String,
        ) {
            if (result.isSuccess) {
                val items = result.getOrDefault(emptyList()).map { item -> item.toSerializableResult() }
                LogKit.d("$successLog: count=${items.size}")
                respondProtobuf(items)
                return
            }
            respondFileFailure(result, forbiddenMessage, badRequestMessage, successLog)
        }

        private suspend fun ApplicationCall.respondBooleanResult(
            result: Result<Boolean>,
            successLog: String,
            forbiddenMessage: String,
            badRequestMessage: String,
            genericFailure: String,
        ) {
            if (result.isSuccess) {
                LogKit.d(successLog)
                appendDeviceFileTransferStatusHeaders()
                respondProtobuf(result.getOrDefault(false))
                return
            }
            appendDeviceFileTransferStatusHeaders()
            respondFileFailure(result, forbiddenMessage, badRequestMessage, genericFailure)
        }

        private suspend fun ApplicationCall.respondFileSimpleInfoLookup(
            result: Result<FileSimpleInfo>,
            successLog: String,
            notFoundMessage: String,
        ) {
            if (result.isSuccess) {
                LogKit.d(successLog)
                respondProtobuf(result.getOrThrow())
                return
            }

            when (val error = result.exceptionOrNull()) {
                is AuthorityException -> respondProtobufFailure(HttpStatusCode.Forbidden, error)
                is IllegalArgumentException -> respondProtobufFailure(HttpStatusCode.BadRequest, error)
                else -> respondProtobufFailure(
                    HttpStatusCode.NotFound,
                    error ?: Exception(notFoundMessage)
                )
            }
        }

        private suspend fun ApplicationCall.respondFileInfoLookup(
            result: Result<FileInfo>,
            successLog: String,
            notFoundMessage: String,
        ) {
            if (result.isSuccess) {
                LogKit.d(successLog)
                respondProtobuf(result.getOrThrow())
                return
            }

            when (val error = result.exceptionOrNull()) {
                is AuthorityException -> respondProtobufFailure(HttpStatusCode.Forbidden, error)
                is IllegalArgumentException -> respondProtobufFailure(HttpStatusCode.BadRequest, error)
                else -> respondProtobufFailure(
                    HttpStatusCode.NotFound,
                    error ?: Exception(notFoundMessage)
                )
            }
        }

        private suspend fun ApplicationCall.respondFileFailure(
            result: Result<*>,
            forbiddenMessage: String,
            badRequestMessage: String,
            genericFailure: String,
        ) {
            when (val error = result.exceptionOrNull()) {
                is AuthorityException -> respondProtobufFailure(HttpStatusCode.Forbidden, error)
                is IllegalArgumentException -> respondProtobufFailure(HttpStatusCode.BadRequest, error)
                else -> respondProtobufFailure(
                    HttpStatusCode.InternalServerError,
                    error ?: Exception(genericFailure)
                )
            }
        }

        private suspend fun ApplicationCall.appendDeviceFileTransferStatusHeaders(
            maxChunkBytes: Int = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
        ) {
            appendHttpFileTransferStatusHeaders(maxChunkBytes)
        }
    }
}
