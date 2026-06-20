package app.filemanager.ui.state.file

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.vector.ImageVector
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.db.FileBookmark
import app.filemanager.utils.BookmarkManager
import app.filemanager.utils.SyncSnapshotChangeNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class FileBookmarkState : KoinComponent {
    private val fileState by inject<FileState>()

    val bookmarks = mutableStateListOf<DrawerBookmark>()

    suspend fun load() {
        val deskType = fileState.deskType.value
        if (deskType is Local) {
            // 直接从数据库加载所有书签
            val localBookmarks = withContext(Dispatchers.Default) {
                BookmarkManager.getBookmarks()
            }
            replaceBookmarks(localBookmarks)
        }

        if (deskType is Device) {
            val remoteBookmarks = deskType.bookmarks.get()
            if (remoteBookmarks.isSuccess) {
                replaceBookmarks(remoteBookmarks.getOrDefault(listOf()))
            }
        }
    }

    private suspend fun replaceBookmarks(nextBookmarks: List<DrawerBookmark>) {
        withContext(Dispatchers.Main) {
            bookmarks.clear()
            bookmarks.addAll(nextBookmarks)
        }
    }

    suspend fun add(name: String, type: DrawerBookmarkType, path: String, icon: String? = null): Result<Boolean> {
        val deskType = fileState.deskType.value
        if (deskType is Local) {
            return withContext(Dispatchers.Default) {
                BookmarkManager.createBookmark(name, path, type, icon ?: "")
                    .onSuccess { SyncSnapshotChangeNotifier.onBookmarksChanged() }
            }
        }

        if (deskType is Device) {
            return deskType.bookmarks.create(
                name = name,
                iconType = type,
                path = path,
                iconPath = icon ?: "",
            )
        }

        return Result.failure(Exception("添加书签失败"))
    }

    suspend fun update(
        id: Long,
        name: String,
        type: DrawerBookmarkType,
        path: String,
        icon: String? = null
    ): Result<Boolean> {
        val deskType = fileState.deskType.value
        if (deskType is Local) {
            return withContext(Dispatchers.Default) {
                BookmarkManager.updateBookmark(id, name, path, type, icon ?: "")
                    .onSuccess { SyncSnapshotChangeNotifier.onBookmarksChanged() }
            }
        }

        if (deskType is Device) {
            return deskType.bookmarks.update(id, name, path, type, icon ?: "")
        }

        return Result.failure(Exception("更新书签失败"))
    }

    suspend fun delete(id: Long): Result<Boolean> {
        val deskType = fileState.deskType.value
        if (deskType is Local) {
            return withContext(Dispatchers.Default) {
                BookmarkManager.deleteBookmark(id)
                    .onSuccess { SyncSnapshotChangeNotifier.onBookmarksChanged() }
            }
        }

        if (deskType is Device) {
            return deskType.bookmarks.delete(id)
        }

        return Result.failure(Exception("删除书签失败"))
    }

    suspend fun updateSort(bookmarks: List<DrawerBookmark>): Result<Boolean> {
        val deskType = fileState.deskType.value
        if (deskType is Local) {
            return withContext(Dispatchers.Default) {
                BookmarkManager.updateSort(bookmarks)
                    .onSuccess { SyncSnapshotChangeNotifier.onBookmarksChanged() }
            }
        }

        // 远程设备暂不支持排序
        if (deskType is Device) {
            return Result.failure(Exception("远程设备暂不支持排序"))
        }

        return Result.failure(Exception("更新排序失败"))
    }

}


enum class DrawerBookmarkType {
    Home,
    Image,
    Audio,
    Video,
    Document,
    Download,
    Custom
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DrawerBookmark(
    @ProtoNumber(1) val id: Long = 0L,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val type: DrawerBookmarkType,
    @ProtoNumber(4) val path: String,
    @ProtoNumber(5) val icon: String? = null,
    @ProtoNumber(6) val sort: Long = 0L,
) {
    /**
     * 将书签类型映射到对应的图标。
     *
     * 使用示例：`Icon(bookmark.icon(), null)`
     */
    fun icon(): ImageVector = when (type) {
        DrawerBookmarkType.Home -> Icons.Default.Home
        DrawerBookmarkType.Image -> Icons.Default.Image
        DrawerBookmarkType.Audio -> Icons.Default.Headphones
        DrawerBookmarkType.Video -> Icons.Default.Videocam
        DrawerBookmarkType.Document -> Icons.Default.Description
        DrawerBookmarkType.Download -> Icons.Default.Download
        DrawerBookmarkType.Custom -> Icons.Default.Bookmark
    }
}

// FileBookmark 和 DrawerBookmark 之间的转换扩展函数
fun FileBookmark.toDrawerBookmark(): DrawerBookmark {
    return DrawerBookmark(
        id = this.id,
        name = this.name,
        type = this.type,
        path = this.path,
        icon = this.icon,
        sort = this.sort
    )
}

fun DrawerBookmark.toFileBookmark(id: Long = 0L, sort: Long = 0L): FileBookmark {
    return FileBookmark(
        id = if (this.id != 0L) this.id else id,
        name = this.name,
        type = this.type,
        path = this.path,
        icon = this.icon,
        sort = if (this.sort != 0L) this.sort else sort
    )
}


fun DrawerBookmarkType.displayName(): String = when (this) {
    DrawerBookmarkType.Home -> "主目录"
    DrawerBookmarkType.Image -> "图片"
    DrawerBookmarkType.Audio -> "音乐"
    DrawerBookmarkType.Video -> "视频"
    DrawerBookmarkType.Document -> "文档"
    DrawerBookmarkType.Download -> "下载"
    DrawerBookmarkType.Custom -> "其他"
}
