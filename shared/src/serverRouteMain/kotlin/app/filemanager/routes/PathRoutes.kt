package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.service.data.*
import app.filemanager.plugins.*
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SymmetricCrypto
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
 
@OptIn(ExperimentalSerializationApi::class)
fun Route.pathRoutes(): KoinComponent {
    return object : KoinComponent {
        val settings = createSettings()

        private val deviceCertificateState by inject<DeviceCertificateState>()

        init {
            route("/api/paths") {
                install(AuthRequired)
                install(ProtobufRequest)

                post("/traverse") {
                    try {
                        val request = call.receiveProtobuf<TraversePathRequest>()
                        LogKit.i("遍历路径请求: path=${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("遍历路径被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        // 设置流式传输响应头
                        call.response.headers.append(HttpHeaders.CacheControl, "no-cache")
                        call.response.headers.append(HttpHeaders.Connection, "keep-alive")
                        call.response.headers.append("Access-Control-Allow-Origin", "*")

                        // 使用respondBytesWriter流式返回二进制数据
                        call.respondBytesWriter(contentType = ContentType.Application.OctetStream) {
                            var isFirst = false
                            PathUtils.traverse(request.path).collect { fileAndFolder ->
                                val result = if (fileAndFolder.isFailure) {
                                    emptyMap()
                                } else {
                                    mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
                                        val files: MutableList<FileSimpleInfo> = mutableListOf()
                                        files.addAll(fileAndFolder.getOrDefault(listOf()))
                                        if (!isFirst) {
                                            val fileResult = FileUtils.getFile(request.path)
                                            if (fileResult.isSuccess) {
                                                fileResult.getOrNull()?.let { files.add(it) }
                                            }
                                            isFirst = true
                                        }
                                        files.forEach { fileSimpleInfo ->
                                            val key = if (fileSimpleInfo.protocol == FileProtocol.Local)
                                                Pair(FileProtocol.Device, settings.getString("deviceId", ""))
                                            else
                                                Pair(fileSimpleInfo.protocol, fileSimpleInfo.protocolId)

                                            if (!containsKey(key)) {
                                                put(key, mutableListOf(fileSimpleInfo.apply {
                                                    this.path = this.path.replace(request.path, "")
                                                    this.protocol = FileProtocol.Local
                                                    this.protocolId = ""
                                                }))
                                            } else {
                                                get(key)?.add(fileSimpleInfo.apply {
                                                    this.path = this.path.replace(request.path, "")
                                                    this.protocol = FileProtocol.Local
                                                    this.protocolId = ""
                                                })
                                            }
                                        }
                                    }
                                }
                                val responseBytes = ProtoBuf.encodeToByteArray(result)
                                // 加密后直接写入长度前缀与字节数据
                                val encryptedBytes = SymmetricCrypto.encrypt(responseBytes)
                                writeInt(encryptedBytes.size)
                                writeFully(encryptedBytes)
                                flush()
                            }
                        }
                    } catch (e: Exception) {
                        LogKit.e("遍历路径失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "遍历路径失败: ${e.message}")
                    }
                }

                // POST端点需要ProtobufRequest插件
                post("/list") {
                    try {
                        val request = call.receiveProtobuf<ListRequest>()
                        LogKit.i("列出路径请求: path=${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("列出路径被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        // 直接实现list逻辑，返回文件映射
                        if (request.path.isEmpty()) {
                            LogKit.w("列出路径失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val fileAndFolder = request.path.getFileAndFolder()
                        if (fileAndFolder.isFailure) {
                            call.respondProtobuf(fileAndFolder.toSerializableResult())
                            return@post
                        }

                        LogKit.d("列出路径成功: path=${request.path}")
                        call.respondProtobuf(Result.success(mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
                            fileAndFolder.getOrNull()?.forEach { fileSimpleInfo ->
                                val key = if (fileSimpleInfo.protocol == FileProtocol.Local)
                                    Pair(FileProtocol.Device, settings.getString("deviceId", ""))
                                else
                                    Pair(fileSimpleInfo.protocol, fileSimpleInfo.protocolId)

                                if (!containsKey(key)) {
                                    put(key, mutableListOf(fileSimpleInfo.apply {
                                        this.path = this.path.replace(request.path, "")
                                        this.protocol = FileProtocol.Local
                                        this.protocolId = ""
                                    }))
                                } else {
                                    get(key)?.add(fileSimpleInfo.apply {
                                        this.path = this.path.replace(request.path, "")
                                        this.protocol = FileProtocol.Local
                                        this.protocolId = ""
                                    })
                                }
                            }
                        }).toSerializableResult())
                    } catch (e: Exception) {
                        LogKit.e("获取文件列表失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件列表失败: ${e.message}")
                    }
                }

                post("/rootPaths") {
                    try {
                        LogKit.d("获取根路径请求")
                        // 直接实现rootPaths逻辑，返回路径列表
                        val rootPaths = PathUtils.getRootPaths()
                        val result = if (rootPaths.isFailure) {
                            emptyList()
                        } else {
                            rootPaths.getOrNull() ?: emptyList()
                        }

                        LogKit.d("获取根路径成功: count=${result.size}")
                        call.respondProtobuf(result)
                    } catch (e: Exception) {
                        LogKit.e("获取根路径失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取根路径失败: ${e.message}")
                    }
                }

                post("/exists") {
                    try {
                        val request = call.receiveProtobuf<PathExistsRequest>()
                        LogKit.i("检查路径存在请求: path=${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("检查路径存在被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("检查路径存在失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val exists = PathUtils.exists(request.path)
                        LogKit.d("检查路径存在完成: path=${request.path}, exists=$exists")
                        call.respondProtobuf(exists)
                    } catch (e: Exception) {
                        LogKit.e("检查路径存在失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "检查路径存在失败: ${e.message}")
                    }
                }

                post("/create-directory") {
                    try {
                        val request = call.receiveProtobuf<CreateDirectoryRequest>()
                        LogKit.i("创建目录请求: path=${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "write"
                            )
                        ) {
                            LogKit.w("创建目录被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限创建该目录")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("创建目录失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        PathUtils.createDirectoryIfNotExists(request.path)
                        LogKit.d("创建目录成功: path=${request.path}")
                        call.respondProtobuf(true)
                    } catch (e: Exception) {
                        LogKit.e("创建目录失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "创建目录失败: ${e.message}")
                    }
                }

                post("/delete-directory") {
                    try {
                        val request = call.receiveProtobuf<DeleteDirectoryRequest>()
                        LogKit.i("删除目录请求: path=${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "remove"
                            )
                        ) {
                            LogKit.w("删除目录被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限删除该目录")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("删除目录失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        PathUtils.deleteDirectory(request.path)
                        LogKit.d("删除目录成功: path=${request.path}")
                        call.respondProtobuf(true)
                    } catch (e: Exception) {
                        LogKit.e("删除目录失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "删除目录失败: ${e.message}")
                    }
                }
            }
        }
    }
}
