package app.filemanager.service.bookmark

import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.ui.state.file.DrawerBookmarkType

interface DeviceBookmarkClient {
    suspend fun getBookmarks(): Result<List<DrawerBookmark>>

    suspend fun createBookmark(
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean>

    suspend fun updateBookmark(
        id: Long,
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean>

    suspend fun deleteBookmark(id: Long): Result<Boolean>
}
