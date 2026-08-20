package com.folderspan.service.bookmark

import com.folderspan.exception.AuthorityException
import com.folderspan.service.data.CreateBookmarkRequest
import com.folderspan.service.data.DeleteBookmarkRequest
import com.folderspan.service.data.ReorderBookmarksRequest
import com.folderspan.service.data.UpdateBookmarkRequest
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.file.DrawerBookmark
import com.folderspan.utils.BookmarkManager
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.LogKit

class DeviceBookmarkService(
    private val deviceCertificateState: DeviceCertificateState,
    private val onBookmarksChanged: (suspend () -> Unit)? = null,
) {
    suspend fun getBookmarks(authToken: String): Result<List<DrawerBookmark>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) {
            return Result.failure(authResult.exceptionOrNull() ?: AuthorityException("无效的认证令牌"))
        }
        val denied = deviceCertificateState.checkPermission(
            FileAccessPermission.Allowed,
            authToken,
            "bookmark",
            "read",
        )
        if (denied) {
            return Result.failure(AuthorityException("没有权限访问"))
        }
        return runCatching { BookmarkManager.getBookmarks() }.onFailure { error ->
            LogKit.e("获取书签失败: ${error.message}", error)
        }
    }

    suspend fun createBookmark(authToken: String, request: CreateBookmarkRequest): Result<Boolean> {
        return executeMutation(authToken, "write", "没有权限创建书签") {
            BookmarkManager.createBookmark(
                request.name,
                request.path,
                request.iconType,
                request.iconPath
            )
        }
    }

    suspend fun updateBookmark(authToken: String, request: UpdateBookmarkRequest): Result<Boolean> {
        return executeMutation(authToken, "rename", "没有权限更新书签") {
            BookmarkManager.updateBookmark(
                request.id,
                request.name,
                request.path,
                request.iconType,
                request.iconPath
            )
        }
    }

    suspend fun deleteBookmark(authToken: String, request: DeleteBookmarkRequest): Result<Boolean> {
        return executeMutation(authToken, "write", "没有权限删除书签") {
            BookmarkManager.deleteBookmark(request.id)
        }
    }

    suspend fun reorderBookmarks(authToken: String, request: ReorderBookmarksRequest): Result<Boolean> {
        return executeMutation(authToken, "write", "没有权限调整书签顺序") {
            val currentBookmarks = BookmarkManager.getBookmarks()
            val currentById = currentBookmarks.associateBy { bookmark -> bookmark.id }
            val orderedIds = request.orderedIds
            if (
                orderedIds.size != currentBookmarks.size ||
                orderedIds.distinct().size != orderedIds.size ||
                orderedIds.toSet() != currentById.keys
            ) {
                return@executeMutation Result.failure(
                    IllegalArgumentException("orderedIds must contain every bookmark id exactly once"),
                )
            }
            BookmarkManager.updateSort(orderedIds.map { id -> currentById.getValue(id) })
        }
    }

    private suspend fun executeMutation(
        authToken: String,
        permission: String,
        forbiddenMessage: String,
        block: () -> Result<Boolean>,
    ): Result<Boolean> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) {
            return Result.failure(authResult.exceptionOrNull() ?: AuthorityException("无效的认证令牌"))
        }
        val denied = deviceCertificateState.checkPermission(
            FileAccessPermission.Allowed,
            authToken,
            "bookmark",
            permission,
        )
        if (denied) {
            return Result.failure(AuthorityException(forbiddenMessage))
        }

        val result = runCatching { block() }.getOrElse { error ->
            LogKit.e("书签操作失败: permission=$permission, msg=${error.message}", error)
            return Result.failure(error)
        }
        if (result.isSuccess) {
            onBookmarksChanged?.invoke()
        }
        return result
    }

    private fun ensureAuthorized(authToken: String): Result<Unit> {
        if (authToken.isBlank()) {
            return Result.failure(AuthorityException("无效的认证令牌"))
        }
        if (!deviceCertificateState.isTokenValid(authToken)) {
            return Result.failure(AuthorityException("无效的认证令牌"))
        }
        return Result.success(Unit)
    }
}
