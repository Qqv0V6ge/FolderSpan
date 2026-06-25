package app.filemanager.service.bookmark

import app.filemanager.exception.AuthorityException
import app.filemanager.service.data.CreateBookmarkRequest
import app.filemanager.service.data.DeleteBookmarkRequest
import app.filemanager.service.data.UpdateBookmarkRequest
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.utils.BookmarkManager
import app.filemanager.utils.LogKit

class DeviceBookmarkService(
    private val deviceCertificateState: DeviceCertificateState,
    private val onBookmarksChanged: (suspend () -> Unit)? = null,
) {
    suspend fun getBookmarks(authToken: String): Result<List<DrawerBookmark>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) {
            return Result.failure(authResult.exceptionOrNull() ?: AuthorityException("无效的认证令牌"))
        }
        val denied = deviceCertificateState.checkPermission(authToken, "bookmark", "read")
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
        val denied = deviceCertificateState.checkPermission(authToken, "bookmark", permission)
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
