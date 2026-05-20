package app.filemanager.routes

import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.ignore.LocalIgnoreFileFilter
import app.filemanager.plugins.*
import app.filemanager.service.data.*
import app.filemanager.service.path.DevicePathService
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.routing.*
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@OptIn(ExperimentalSerializationApi::class)
fun Route.pathRoutes(): KoinComponent {
    return object : KoinComponent {
        private val deviceCertificateState by inject<DeviceCertificateState>()
        private val database by inject<FileManagerDatabase>()
        private val ignoreFileFilter by lazy { LocalIgnoreFileFilter(database) }
        private val pathService by lazy { DevicePathService(deviceCertificateState, ignoreFileFilter) }

        init {
            route("/api/paths") {
                install(AuthRequired)
                install(ProtobufRequest)

                // POST端点需要ProtobufRequest插件
                post("/list") {
                    try {
                        val request = call.receiveProtobuf<ListRequest>()
                        LogKit.i("列出路径请求: path=${request.path}")
                        val token = call.getAuthToken().orEmpty()
                        val result = pathService.list(token, request)
                        if (result.isFailure) {
                            val error = result.exceptionOrNull()
                            when (error) {
                                is AuthorityException -> {
                                    LogKit.w("列出路径被拒绝：path=${request.path}, msg=${error.message}")
                                    call.respondProtobufFailure(HttpStatusCode.Forbidden, error)
                                }

                                is IllegalArgumentException -> {
                                    LogKit.w("列出路径失败：路径参数无效 path=${request.path}")
                                    call.respondProtobufFailure(HttpStatusCode.BadRequest, error)
                                }

                                else -> {
                                    call.respondProtobufFailure(
                                        HttpStatusCode.InternalServerError,
                                        error ?: Exception("获取文件列表失败")
                                    )
                                }
                            }
                            return@post
                        }
                        LogKit.d("列出路径成功: path=${request.path}")
                        call.respondProtobuf(result.toSerializableResult())
                    } catch (e: Exception) {
                        LogKit.e("获取文件列表失败: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/rootPaths") {
                    try {
                        call.receiveProtobuf<EmptyRequest>()
                        LogKit.d("获取根路径请求")
                        val token = call.getAuthToken().orEmpty()
                        val result = pathService.rootPaths(token)
                        if (result.isFailure) {
                            val error = result.exceptionOrNull()
                            LogKit.w("获取根路径被拒绝: ${error?.message}")
                            call.respondProtobufFailure(
                                HttpStatusCode.Unauthorized,
                                error ?: Exception("无效的认证令牌")
                            )
                            return@post
                        }

                        LogKit.d("获取根路径成功: count=${result.getOrDefault(emptyList()).size}")
                        call.respondProtobuf(result.toSerializableResult())
                    } catch (e: Exception) {
                        LogKit.e("获取根路径失败: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/exists") {
                    try {
                        val request = call.receiveProtobuf<PathExistsRequest>()
                        LogKit.i("检查路径存在请求: path=${request.path}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondBooleanPathResult(
                            result = pathService.exists(token, request),
                            path = request.path,
                            forbiddenMessage = "没有权限访问该路径",
                            badRequestMessage = "路径不能为空",
                            successLogPrefix = "检查路径存在完成"
                        )
                    } catch (e: Exception) {
                        LogKit.e("检查路径存在失败: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/create-directory") {
                    try {
                        val request = call.receiveProtobuf<CreateDirectoryRequest>()
                        LogKit.i("创建目录请求: path=${request.path}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondBooleanPathResult(
                            result = pathService.createDirectory(token, request),
                            path = request.path,
                            forbiddenMessage = "没有权限创建该目录",
                            badRequestMessage = "路径不能为空",
                            successLogPrefix = "创建目录成功"
                        )
                    } catch (e: Exception) {
                        LogKit.e("创建目录失败: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/delete-directory") {
                    try {
                        val request = call.receiveProtobuf<DeleteDirectoryRequest>()
                        LogKit.i("删除目录请求: path=${request.path}")
                        val token = call.getAuthToken().orEmpty()
                        call.respondBooleanPathResult(
                            result = pathService.deleteDirectory(token, request),
                            path = request.path,
                            forbiddenMessage = "没有权限删除该目录",
                            badRequestMessage = "路径不能为空",
                            successLogPrefix = "删除目录成功"
                        )
                    } catch (e: Exception) {
                        LogKit.e("删除目录失败: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }
            }
        }

        private suspend fun ApplicationCall.respondBooleanPathResult(
            result: Result<Boolean>,
            path: String,
            forbiddenMessage: String,
            badRequestMessage: String,
            successLogPrefix: String,
        ) {
            if (result.isSuccess) {
                LogKit.d("$successLogPrefix: path=$path")
                respondProtobuf(result.toSerializableResult())
                return
            }

            when (val error = result.exceptionOrNull()) {
                is AuthorityException -> {
                    LogKit.w("$successLogPrefix 被拒绝: path=$path, msg=${error.message}")
                    respondProtobufFailure(HttpStatusCode.Forbidden, error)
                }

                is IllegalArgumentException -> {
                    LogKit.w("$successLogPrefix 失败: path=$path, msg=${error.message}")
                    respondProtobufFailure(HttpStatusCode.BadRequest, error)
                }

                else -> {
                    val failureMessage = error?.message ?: "未知错误"
                    LogKit.e("$successLogPrefix 失败: $failureMessage", error)
                    respondProtobufFailure(
                        HttpStatusCode.InternalServerError,
                        error ?: Exception(failureMessage)
                    )
                }
            }
        }
    }
}
