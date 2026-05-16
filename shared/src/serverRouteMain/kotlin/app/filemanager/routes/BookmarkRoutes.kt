package app.filemanager.routes

import app.filemanager.exception.AuthorityException
import app.filemanager.plugins.*
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.*
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.FileBookmarkState
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.application.*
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

                post("/list") {
                    LogKit.d("POST /api/bookmarks/list")
                    try {
                        call.receiveProtobuf<EmptyRequest>()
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
                            return@post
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

                post("/update") {
                    LogKit.d("POST /api/bookmarks/update")
                    try {
                        val token = call.getAuthToken().orEmpty()
                        val request = call.receiveProtobuf<UpdateBookmarkRequest>()

                        call.respondBookmarkMutationResult(
                            result = bookmarkService.updateBookmark(token, request),
                            forbiddenMessage = "没有权限更新书签",
                            successLog = "更新书签成功: id=${request.id}",
                            failureLog = "更新书签失败",
                        )
                    } catch (e: Exception) {
                        LogKit.e("更新书签异常: ${e.message}", e)
                        call.respondProtobufFailure(HttpStatusCode.InternalServerError, e)
                    }
                }

                post("/delete") {
                    LogKit.d("POST /api/bookmarks/delete")
                    try {
                        val token = call.getAuthToken().orEmpty()
                        val request = call.receiveProtobuf<DeleteBookmarkRequest>()
                        call.respondBookmarkMutationResult(
                            result = bookmarkService.deleteBookmark(token, request),
                            forbiddenMessage = "没有权限删除书签",
                            successLog = "删除书签成功: id=${request.id}",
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
