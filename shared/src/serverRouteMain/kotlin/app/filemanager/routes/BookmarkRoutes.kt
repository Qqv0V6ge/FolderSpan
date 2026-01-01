package app.filemanager.routes

import app.filemanager.service.data.CreateBookmarkRequest
import app.filemanager.service.data.SerializableResult
import app.filemanager.service.data.UpdateBookmarkRequest
import app.filemanager.plugins.AuthRequired
import app.filemanager.plugins.ProtobufRequest
import app.filemanager.plugins.getAuthToken
import app.filemanager.plugins.respondProtobuf
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.FileBookmarkState
import app.filemanager.utils.BookmarkManager
import app.filemanager.utils.CryptoProtoBuf
import app.filemanager.utils.LogKit
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

fun Route.bookmarkRoutes(): KoinComponent {
    return object : KoinComponent {
        private val fileBookmarkState by inject<FileBookmarkState>()
        private val deviceCertificateState by inject<DeviceCertificateState>()

        init {
            route("/api/bookmarks") {
                install(AuthRequired)
                install(ProtobufRequest)

                get {
                    LogKit.d("GET /api/bookmarks")
                    val token = call.getAuthToken()
                    if (token != null && deviceCertificateState.checkPermission(
                            token,
                            "bookmark",
                            "read"
                        )
                    ) {
                        LogKit.w("访问书签被拒绝：无权限")
                        call.respond(HttpStatusCode.Forbidden, "没有权限访问")
                        return@get
                    }

                    try {
                        val bookmarks = BookmarkManager.getBookmarks()
                        LogKit.d("获取书签成功")
                        call.respondProtobuf(bookmarks)
                    } catch (e: Exception) {
                        LogKit.e("获取书签失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取书签失败: ${e.message}")
                    }
                }

                post {
                    LogKit.d("POST /api/bookmarks")

                    val token = call.getAuthToken()

                    if (token != null && deviceCertificateState.checkPermission(
                            token,
                            "bookmark",
                            "write"
                        )
                    ) {
                        LogKit.w("创建书签被拒绝：无权限")
                        call.respond(HttpStatusCode.Forbidden, "没有权限创建书签")
                        return@post
                    }

                    try {
                        LogKit.d("开始解析请求体")
                        val body = call.receive<ByteArray>()
                        LogKit.d("收到请求体，长度: ${body.size}")

                        val request = CryptoProtoBuf.decode<CreateBookmarkRequest>(body)
                        LogKit.d("解析请求成功: name=${request.name}, path=${request.path}, type=${request.iconType}")

                        val result = BookmarkManager.createBookmark(
                            request.name,
                            request.path,
                            request.iconType,
                            request.iconPath
                        )

                        if (result.isSuccess) {
                            LogKit.d("创建书签成功")
                            fileBookmarkState.load()
                            call.respondProtobuf(SerializableResult.success(true))
                        } else {
                            LogKit.w("创建书签失败: ${result.exceptionOrNull()?.message}")
                            call.respondProtobuf(SerializableResult.failure<Boolean>(result.exceptionOrNull()!!))
                        }
                    } catch (e: Exception) {
                        LogKit.e("创建书签异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "创建书签失败: ${e.message}")
                    }
                }

                put("/{id}") {
                    LogKit.d("PUT /api/bookmarks/{id}")

                    val token = call.getAuthToken()
                    if (token != null && deviceCertificateState.checkPermission(
                            token,
                            "bookmark",
                            "rename"
                        )
                    ) {
                        LogKit.w("更新书签被拒绝：无权限")
                        call.respond(HttpStatusCode.Forbidden, "没有权限更新书签")
                        return@put
                    }

                    try {
                        val bookmarkId = call.parameters["id"]?.toLong() ?: throw IllegalArgumentException("缺少书签ID")
                        val body = call.receive<ByteArray>()
                        val request = CryptoProtoBuf.decode<UpdateBookmarkRequest>(body)

                        val result = BookmarkManager.updateBookmark(
                            bookmarkId,
                            request.name,
                            request.path,
                            request.iconType,
                            request.iconPath
                        )

                        if (result.isSuccess) {
                            LogKit.d("更新书签成功: id=$bookmarkId")
                            fileBookmarkState.load()
                            call.respondProtobuf(SerializableResult.success(true))
                        } else {
                            LogKit.w("更新书签失败: ${result.exceptionOrNull()?.message}")
                            call.respondProtobuf(SerializableResult.failure<Boolean>(result.exceptionOrNull()!!))
                        }
                    } catch (e: Exception) {
                        LogKit.e("更新书签异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "更新书签失败: ${e.message}")
                    }
                }

                delete("/{id}") {
                    LogKit.d("DELETE /api/bookmarks/{id}")

                    val token = call.getAuthToken()
                    if (token != null && deviceCertificateState.checkPermission(
                            token,
                            "bookmark",
                            "write"
                        )
                    ) {
                        LogKit.w("删除书签被拒绝：无权限")
                        call.respond(HttpStatusCode.Forbidden, "没有权限删除书签")
                        return@delete
                    }

                    try {
                        val bookmarkId = call.parameters["id"]?.toLong() ?: throw IllegalArgumentException("缺少书签ID")

                        val result = BookmarkManager.deleteBookmark(bookmarkId)

                        if (result.isSuccess) {
                            LogKit.d("删除书签成功: id=$bookmarkId")
                            fileBookmarkState.load()
                            call.respondProtobuf(SerializableResult.success(true))
                        } else {
                            LogKit.w("删除书签失败: ${result.exceptionOrNull()?.message}")
                            call.respondProtobuf(SerializableResult.failure<Boolean>(result.exceptionOrNull()!!))
                        }
                    } catch (e: Exception) {
                        LogKit.e("删除书签异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "删除书签失败: ${e.message}")
                    }
                }
            }
        }
    }
}
