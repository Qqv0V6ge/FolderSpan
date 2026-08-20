package com.folderspan.service.http.client

import com.folderspan.service.bookmark.DeviceBookmarkClient
import com.folderspan.service.data.*
import com.folderspan.ui.state.file.DrawerBookmark
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.utils.LogKit
import com.folderspan.utils.ProtoBufCodec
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
                setFolderSpanRequestBody(ProtoBufCodec.encode(EmptyRequest()), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("获取书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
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
                setFolderSpanRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("创建书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val result = ProtoBufCodec.decode<SerializableResult>(bytes).toResult<Boolean>()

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
                setFolderSpanRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("更新书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val result = ProtoBufCodec.decode<SerializableResult>(bytes).toResult<Boolean>()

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
                setFolderSpanRequestBody(ProtoBufCodec.encode(DeleteBookmarkRequest(id)), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("删除书签失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val result = ProtoBufCodec.decode<SerializableResult>(bytes).toResult<Boolean>()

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

    override suspend fun reorderBookmarks(orderedIds: List<Long>): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId = null, batchId = null) {
            try {
                LogKit.i("请求调整书签顺序: count=${orderedIds.size}")
                val response = httpClient.post("/api/bookmarks/reorder") {
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(ReorderBookmarksRequest(orderedIds)),
                        manager.encryptedHttpTransport,
                    )
                }

                if (!response.status.isSuccess()) {
                    val error = readHttpResponseException(response)
                    LogKit.w("调整书签顺序失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                val result = ProtoBufCodec.decode<SerializableResult>(
                    response.folderSpanBodyBytes(),
                ).toResult<Boolean>()
                if (result.isSuccess) {
                    Result.success(result.getOrThrow())
                } else {
                    Result.failure(result.exceptionOrNull()!!)
                }
            } catch (e: Exception) {
                LogKit.e("调整书签顺序异常: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

}
