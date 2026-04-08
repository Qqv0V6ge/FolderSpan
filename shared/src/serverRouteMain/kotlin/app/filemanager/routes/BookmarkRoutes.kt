package app.filemanager.routes

import app.filemanager.exception.AuthorityException
import app.filemanager.plugins.AuthRequired
import app.filemanager.plugins.ProtobufRequest
import app.filemanager.plugins.getAuthToken
import app.filemanager.plugins.receiveProtobuf
import app.filemanager.plugins.respondProtobuf
import app.filemanager.plugins.respondProtobufFailure
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.CreateBookmarkRequest
import app.filemanager.service.data.DeleteBookmarkRequest
import app.filemanager.service.data.UpdateBookmarkRequest
import app.filemanager.service.data.toSerializableResult
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.FileBookmarkState
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

fun Route.bookmarkRoutes(): KoinComponent {
    return object : KoinComponent {
        private val fileBookmarkState by inject<FileBookmarkState>()
        private val deviceCertificateState by inject<DeviceCertificateState>()
        private val bookmarkService by lazy {
            DeviceBookmarkService(deviceCertificateState) {
                fileBookmarkState.load()
            }
        }

        init {
            route("/api/bookmarks") {
                install(AuthRequired)
                install(ProtobufRequest)

                get {
                    LogKit.d("GET /api/bookmarks")
                    try {
                        val token = call.getAuthToken().orEmpty()
                        val result = bookmarkService.getBookmarks(token)
                        if (result.isFailure) {
                            val error = result.exceptionOrNull()
                            when (error) {
                                is AuthorityException -> {
                                    LogKit.w("访问书签被拒绝: ${error.message}")
                                    call.respondProtobufFailure(HttpStatusCode.Forbidden, error)
                                }

                                else -> {
                                    call.respondProtobufFailure(
                                        HttpStatusCode.Unauthorized,
                                        error ?: Exception("无效的认证令牌")
                                    )
                                }
                            }
                            return@get
                        }
                        val bookmarks = result.getOrDefault(emptyList())
                        LogKit.d("获取书签成功: count=${bookmarks.size}")
                        call.respondProtobuf(bookmarks)
                    } catch (e: Exception) {
                        LogKit.e("获取书签失败: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post {
                    LogKit.d("POST /api/bookmarks")
                    try {
                        val token = call.getAuthToken().orEmpty()
                        val request = call.receiveProtobuf<CreateBookmarkRequest>()
                        LogKit.d("解析请求成功: name=${request.name}, path=${request.path}, type=${request.iconType}")
                        call.respondBookmarkMutationResult(
                            result = bookmarkService.createBookmark(token, request),
                            forbiddenMessage = "没有权限创建书签",
                            successLog = "创建书签成功",
                            failureLog = "创建书签失败",
                        )
                    } catch (e: Exception) {
                        LogKit.e("创建书签异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                put("/{id}") {
                    LogKit.d("PUT /api/bookmarks/{id}")
                    try {
                        val bookmarkId = call.parameters["id"]?.toLong()
                            ?: throw IllegalArgumentException("缺少书签ID")
                        val token = call.getAuthToken().orEmpty()
                        val request = call.receiveProtobuf<UpdateBookmarkRequest>().copy(id = bookmarkId)

                        call.respondBookmarkMutationResult(
                            result = bookmarkService.updateBookmark(token, request),
                            forbiddenMessage = "没有权限更新书签",
                            successLog = "更新书签成功: id=$bookmarkId",
                            failureLog = "更新书签失败",
                        )
                    } catch (e: Exception) {
                        LogKit.e("更新书签异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                delete("/{id}") {
                    LogKit.d("DELETE /api/bookmarks/{id}")
                    try {
                        val bookmarkId = call.parameters["id"]?.toLong()
                            ?: throw IllegalArgumentException("缺少书签ID")
                        val token = call.getAuthToken().orEmpty()
                        call.respondBookmarkMutationResult(
                            result = bookmarkService.deleteBookmark(token, DeleteBookmarkRequest(bookmarkId)),
                            forbiddenMessage = "没有权限删除书签",
                            successLog = "删除书签成功: id=$bookmarkId",
                            failureLog = "删除书签失败",
                        )
                    } catch (e: Exception) {
                        LogKit.e("删除书签异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }
            }
        }

        private suspend fun ApplicationCall.respondBookmarkMutationResult(
            result: Result<Boolean>,
            forbiddenMessage: String,
            successLog: String,
            failureLog: String,
        ) {
            if (result.isSuccess) {
                LogKit.d(successLog)
                respondProtobuf(result.toSerializableResult())
                return
            }

            when (val error = result.exceptionOrNull()) {
                is AuthorityException -> {
                    LogKit.w("$failureLog: ${error.message}")
                    respondProtobufFailure(HttpStatusCode.Forbidden, error)
                }

                else -> {
                    val failure = error ?: Exception(forbiddenMessage)
                    LogKit.w("$failureLog: ${failure.message}")
                    respondProtobufFailure(HttpStatusCode.InternalServerError, failure)
                }
            }
        }
    }
}
