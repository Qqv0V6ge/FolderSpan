package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileProtocol
import app.filemanager.extensions.parentPath
import app.filemanager.plugins.*
import app.filemanager.service.data.*
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@OptIn(ExperimentalSerializationApi::class)
fun Route.fileRoutes(): KoinComponent {
    val settings = createSettings()

    return object : KoinComponent {
        private val deviceCertificateState by inject<DeviceCertificateState>()

        init {
            route("/api/files") {
                install(AuthRequired)
                install(ProtobufRequest)

                post("/rename") {
                    try {
                        val request = call.receiveProtobuf<RenameRequest>()
                        LogKit.i("重命名请求: count=${request.renameInfos.size}")

                        if (request.renameInfos.isEmpty()) {
                            LogKit.w("重命名失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "重命名信息不能为空")
                            return@post
                        }

                        val results = request.renameInfos.map { renameInfo ->
                            val token = call.getAuthToken()
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    "${renameInfo.path}${PathUtils.getPathSeparator()}${renameInfo.oldName}",
                                    "rename"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }

                            if (renameInfo.hasEmptyField()) {
                                return@map SerializableResult.failure("重命名参数无效")
                            }

                            FileUtils.rename(renameInfo.path, renameInfo.oldName, renameInfo.newName)
                                .toSerializableResult()
                        }
                        LogKit.d("重命名完成: count=${results.size}")
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        LogKit.e("重命名异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "重命名失败: ${e.message}")
                    }
                }

                post("/create-folder") {
                    try {
                        val request = call.receiveProtobuf<CreateFolderRequest>()
                        LogKit.i("创建文件夹请求: count=${request.paths.size}")

                        if (request.paths.isEmpty()) {
                            LogKit.w("创建文件夹失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "文件夹名称不能为空")
                            return@post
                        }

                        val separator = PathUtils.getPathSeparator()
                        val results = request.paths.map { path ->
                            val token = call.getAuthToken()
                            val parentPath = path.parentPath(separator)
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    parentPath,
                                    "write"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }
                            FileUtils.createFolder(path).toSerializableResult()
                        }

                        LogKit.d("创建文件夹完成: count=${results.size}")
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        LogKit.e("创建文件夹异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "创建文件夹失败: ${e.message}")
                    }
                }

                post("/delete") {
                    try {
                        val request = call.receiveProtobuf<DeleteRequest>()

                        if (request.paths.isEmpty()) {
                            call.respond(HttpStatusCode.BadRequest, "删除路径不能为空")
                            return@post
                        }

                        val results = request.paths.map { path ->
                            val token = call.getAuthToken()
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    path,
                                    "remove"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }

                            FileUtils.deleteFile(path).toSerializableResult()
                        }
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.InternalServerError, "删除失败: ${e.message}")
                    }
                }

                post("/write-bytes") {
                    try {
                        val request = call.receiveProtobuf<WriteBytesRequest>()
                        LogKit.d("写入块请求: path=${request.path}, idx=${request.blockIndex}, len=${request.blockLength}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "write"
                            )
                        ) {
                            LogKit.w("写入块被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限写入该路径")
                            return@post
                        }

                        if (request.fileSize < 0L || request.blockIndex < 0L || request.blockLength < 0L || request.path.isEmpty()) {
                            LogKit.w("写入块失败：参数无效")
                            call.respond(HttpStatusCode.BadRequest, "写入参数无效")
                            return@post
                        }

                        // 限制单次写入的数据大小，防止内存溢出
                        val maxBlockSize = MAX_LENGTH.toLong()
                        if (request.blockLength > maxBlockSize) {
                            LogKit.w("写入块失败：单次写入过大")
                            call.respond(
                                HttpStatusCode.BadRequest,
                                "单次写入数据过大，最大支持 ${maxBlockSize / 1024}KB"
                            )
                            return@post
                        }

                        // 检查实际数据大小是否与声明的大小匹配
                        if (request.byteArray.size.toLong() != request.blockLength) {
                            LogKit.w("写入块失败：长度不匹配")
                            call.respond(HttpStatusCode.BadRequest, "数据大小与声明的块长度不匹配")
                            return@post
                        }

                        val writeResult = FileUtils.writeBytes(
                            request.path,
                            request.fileSize,
                            request.byteArray,
                            request.blockIndex * MAX_LENGTH
                        )
                        val success = writeResult.isSuccess && writeResult.getOrDefault(false)
                        if (!success) {
                            val message = writeResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                ?: "写入文件失败"
                            LogKit.w("写入块失败: idx=${request.blockIndex}, message=$message")
                            call.respond(HttpStatusCode.InternalServerError, message)
                            return@post
                        } else {
                            LogKit.d("写入块成功: idx=${request.blockIndex}")
                        }
                        call.respondProtobuf(true)
                    } catch (e: Exception) {
                        LogKit.e("写入块异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "写入文件失败: ${e.message}")
                    }
                }

                post("/read-bytes") {
                    try {
                        val request = call.receiveProtobuf<ReadBytesRequest>()
                        LogKit.d("读取范围请求: path=${request.path}, start=${request.startOffset}, end=${request.endOffset}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            call.respond(HttpStatusCode.Forbidden, "没有权限读取该路径")
                            return@post
                        }

                        if (request.startOffset < 0L || request.endOffset < 0L || request.path.isEmpty() || request.startOffset > request.endOffset) {
                            LogKit.w("读取范围失败：参数无效")
                            call.respond(HttpStatusCode.BadRequest, "读取参数无效")
                            return@post
                        }

                        // 限制单次读取的数据大小，防止内存溢出
                        val maxBlockSize = MAX_LENGTH.toLong()
                        val requestSize = request.endOffset - request.startOffset
                        if (requestSize > maxBlockSize) {
                            LogKit.w("读取范围失败：单次读取过大")
                            call.respond(
                                HttpStatusCode.BadRequest,
                                "单次读取数据过大，最大支持 ${maxBlockSize / 1024}KB"
                            )
                            return@post
                        }

                        val readResult = FileUtils.readFileRange(
                            request.path,
                            request.startOffset,
                            request.endOffset
                        )

                        if (readResult.isSuccess) {
                            val data = readResult.getOrNull() ?: byteArrayOf()
                            if (data.size.toLong() != requestSize) {
                                LogKit.w("读取范围失败：响应长度不匹配，expect=$requestSize, actual=${data.size}")
                                call.respond(HttpStatusCode.InternalServerError, "读取的数据长度与请求范围不匹配")
                                return@post
                            }
                            // 加密后的 Protobuf 字节数组响应
                            call.respondProtobuf(data)
                        } else {
                            LogKit.w("读取范围失败: ${readResult.exceptionOrNull()?.message}")
                            call.respond(
                                HttpStatusCode.InternalServerError,
                                "读取文件失败: ${readResult.exceptionOrNull()?.message}"
                            )
                        }
                    } catch (e: Exception) {
                        LogKit.e("读取范围异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "读取文件失败: ${e.message}")
                    }
                }

                post("/get-file-by-path") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathRequest>()
                        LogKit.i("按路径获取文件请求: ${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("按路径获取文件被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("按路径获取文件失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val result = FileUtils.getFile(request.path)
                        if (result.isSuccess) {
                            val fileInfo = result.getOrThrow().apply {
                                protocol = FileProtocol.Device
                                protocolId = settings.getString("deviceId", "")
                            }
                            LogKit.d("按路径获取文件成功: ${fileInfo.name}")
                            call.respondProtobuf(fileInfo)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径获取文件异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件信息失败: ${e.message}")
                    }
                }

                // 返回完整 FileInfo（含权限/用户/组）——通过路径
                post("/get-file-info-by-path") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathRequest>()
                        LogKit.i("按路径获取文件详情请求: ${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("按路径获取文件详情被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("按路径获取文件详情失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val result = FileUtils.getFileInfo(request.path)
                        if (result.isSuccess) {
                            val info = result.getOrThrow().copy(
                                protocol = FileProtocol.Device,
                                protocolId = settings.getString("deviceId", "")
                            )
                            LogKit.d("按路径获取文件详情成功: ${info.name}")
                            call.respondProtobuf(info)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径获取文件详情异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件详情失败: ${e.message}")
                    }
                }

                post("/get-file-by-path-and-name") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathAndNameRequest>()
                        LogKit.i("按路径+名称获取文件请求: ${request.path}/${request.name}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                "${request.path}${PathUtils.getPathSeparator()}${request.name}",
                                "read"
                            )
                        ) {
                            LogKit.w("按路径+名称获取文件被拒绝：无权限 path=${request.path}/${request.name}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty() || request.name.isEmpty()) {
                            LogKit.w("按路径+名称获取文件失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "路径和文件名不能为空")
                            return@post
                        }

                        val result = FileUtils.getFile(request.path, request.name)
                        if (result.isSuccess) {
                            val fileInfo = result.getOrThrow().apply {
                                protocol = FileProtocol.Device
                                protocolId = settings.getString("deviceId", "")
                            }
                            LogKit.d("按路径+名称获取文件成功: ${fileInfo.name}")
                            call.respondProtobuf(fileInfo)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径+名称获取文件异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件信息失败: ${e.message}")
                    }
                }

                // 返回完整 FileInfo（含权限/用户/组）——通过路径与文件名
                post("/get-file-info-by-path-and-name") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathAndNameRequest>()
                        LogKit.i("按路径+名称获取文件详情请求: ${request.path}/${request.name}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                "${request.path}${PathUtils.getPathSeparator()}${request.name}",
                                "read"
                            )
                        ) {
                            LogKit.w("按路径+名称获取文件详情被拒绝：无权限 path=${request.path}/${request.name}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty() || request.name.isEmpty()) {
                            LogKit.w("按路径+名称获取文件详情失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "路径和文件名不能为空")
                            return@post
                        }

                        val result =
                            FileUtils.getFileInfo("${request.path}${PathUtils.getPathSeparator()}${request.name}")
                        if (result.isSuccess) {
                            val info = result.getOrThrow().copy(
                                protocol = FileProtocol.Device,
                                protocolId = settings.getString("deviceId", "")
                            )
                            LogKit.d("按路径+名称获取文件详情成功: ${info.name}")
                            call.respondProtobuf(info)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径+名称获取文件详情异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件详情失败: ${e.message}")
                    }
                }

                post("/create-file") {
                    try {
                        val request = call.receiveProtobuf<CreateFileRequest>()
                        LogKit.i("创建文件请求: count=${request.paths.size}")

                        if (request.paths.isEmpty()) {
                            LogKit.w("创建文件失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "文件名称不能为空")
                            return@post
                        }

                        val separator = PathUtils.getPathSeparator()
                        val results = request.paths.map { path ->
                            val token = call.getAuthToken()
                            val parentPath = path.parentPath(separator)
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    parentPath,
                                    "write"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }

                            FileUtils.createFile(path).toSerializableResult()
                        }
                        LogKit.d("创建文件完成: count=${results.size}")
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        LogKit.e("创建文件异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "创建文件失败: ${e.message}")
                    }
                }

                post("/read-lines") {
                    try {
                        val request = call.receiveProtobuf<ReadFileLinesRequest>()
                        LogKit.i("读取文件行请求: path=${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("读取文件行被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限读取该文件")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("读取文件行失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val lines = FileUtils.readFileLines(request.path)
                        LogKit.d("读取文件行成功: path=${request.path}, lines=${lines.size}")
                        call.respondProtobuf(lines)
                    } catch (e: Exception) {
                        LogKit.e("读取文件行失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "读取文件行失败: ${e.message}")
                    }
                }

                post("/append-content") {
                    try {
                        val request = call.receiveProtobuf<AppendToFileRequest>()
                        LogKit.i("追加文件内容请求: path=${request.path}, contentLength=${request.content.length}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "write"
                            )
                        ) {
                            LogKit.w("追加文件内容被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限写入该文件")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("追加文件内容失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        FileUtils.appendToFile(request.path, request.content)
                        LogKit.d("追加文件内容成功: path=${request.path}")
                        call.respondProtobuf(true)
                    } catch (e: Exception) {
                        LogKit.e("追加文件内容失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "追加文件内容失败: ${e.message}")
                    }
                }
            }
        }
    }
}
