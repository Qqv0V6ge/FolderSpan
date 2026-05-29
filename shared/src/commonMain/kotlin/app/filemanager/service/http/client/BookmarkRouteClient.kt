package app.filemanager.service.http.client

import app.filemanager.service.bookmark.DeviceBookmarkClient
import app.filemanager.service.data.*
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.utils.LogKit
import app.filemanager.utils.ProtoBufCodec
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.http.*

class BookmarkRouteClient(
    private val httpClient: HttpClient,
    private val manager: HttpRouteClientManager
) : DeviceBookmarkClient {

    override suspend fun getBookmarks(): Result<List<DrawerBookmark>> {
        return getBookmarks(requestId = null, batchId = null)
    }

    suspend fun getBookmarks(
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<DrawerBookmark>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("请求获取书签")
            val response = httpClient.post("/api/bookmarks/list") {
                setFileManagerRequestBody(ProtoBufCodec.encode(EmptyRequest()), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("获取书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val list = ProtoBufCodec.decode<List<DrawerBookmark>>(bytes)
            LogKit.d("获取书签成功: count=${list.size}")
            Result.success(list)
            } catch (e: Exception) {
            LogKit.e("获取书签异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun createBookmark(
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean> {
        return createBookmark(
            name = name,
            path = path,
            iconType = iconType,
            iconPath = iconPath,
            requestId = null,
            batchId = null,
        )
    }

    suspend fun createBookmark(
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String = "",
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("请求创建书签: name=$name, path=$path")
            val request = CreateBookmarkRequest(name, path, iconType, iconPath)
            val response = httpClient.post("/api/bookmarks") {
                setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("创建书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val result = ProtoBufCodec.decode<SerializableResult<Boolean>>(bytes).toResult()

            if (result.isSuccess) {
                LogKit.d("创建书签成功")
                Result.success(true)
            } else {
                LogKit.w("创建书签失败: ${result.exceptionOrNull()?.message}")
                Result.failure(result.exceptionOrNull()!!)
            }
            } catch (e: Exception) {
            LogKit.e("创建书签异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun updateBookmark(
        id: Long,
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean> {
        return updateBookmark(
            id = id,
            name = name,
            path = path,
            iconType = iconType,
            iconPath = iconPath,
            requestId = null,
            batchId = null,
        )
    }

    suspend fun updateBookmark(
        id: Long,
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String = "",
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("请求更新书签: id=$id, name=$name, path=$path")
            val request = UpdateBookmarkRequest(id, name, path, iconType, iconPath)
            val response = httpClient.post("/api/bookmarks/update") {
                setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("更新书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val result = ProtoBufCodec.decode<SerializableResult<Boolean>>(bytes).toResult()

            if (result.isSuccess) {
                LogKit.d("更新书签成功: id=$id")
                Result.success(result.getOrThrow())
            } else {
                LogKit.w("更新书签失败: ${result.exceptionOrNull()?.message}")
                Result.failure(result.exceptionOrNull()!!)
            }
            } catch (e: Exception) {
            LogKit.e("更新书签异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun deleteBookmark(id: Long): Result<Boolean> {
        return deleteBookmark(id = id, requestId = null, batchId = null)
    }

    suspend fun deleteBookmark(
        id: Long,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("请求删除书签: id=$id")
            val response = httpClient.post("/api/bookmarks/delete") {
                setFileManagerRequestBody(ProtoBufCodec.encode(DeleteBookmarkRequest(id)), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("删除书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val result = ProtoBufCodec.decode<SerializableResult<Boolean>>(bytes).toResult()

            if (result.isSuccess) {
                LogKit.d("删除书签成功: id=$id")
                Result.success(result.getOrThrow())
            } else {
                LogKit.w("删除书签失败: ${result.exceptionOrNull()?.message}")
                Result.failure(result.exceptionOrNull()!!)
            }
            } catch (e: Exception) {
            LogKit.e("删除书签异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

}
