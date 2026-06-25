package app.filemanager.pro.domain.usecase

import app.filemanager.data.file.FileProtocol
import app.filemanager.db.FileFavorite
import app.filemanager.db.FileManagerDatabase
import app.filemanager.pro.domain.model.SyncBookmarkSnapshotItem
import app.filemanager.pro.domain.model.SyncFavoriteSnapshotItem
import app.filemanager.pro.domain.model.SyncSnapshots
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.ui.state.file.toDrawerBookmark
import app.filemanager.utils.BookmarkManager
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class DefaultSyncSnapshots : SyncSnapshots, KoinComponent {
    private val database by inject<FileManagerDatabase>()

    override suspend fun readBookmarks(): List<SyncBookmarkSnapshotItem> =
        withContext(Dispatchers.Default) {
            BookmarkManager.getBookmarks()
                .sortedWith(compareBy<DrawerBookmark> { item -> item.sort }.thenBy { item -> item.id })
                .map { item -> item.toSyncSnapshotItem() }
        }

    override suspend fun replaceBookmarks(items: List<SyncBookmarkSnapshotItem>) {
        withContext(Dispatchers.Default) {
            BookmarkManager.replaceBookmarks(items.mapIndexed { index, item -> item.toDrawerBookmark(index + 1L) })
        }
    }

    override suspend fun readFavorites(): List<SyncFavoriteSnapshotItem> =
        withContext(Dispatchers.Default) {
            database.fileFavoriteQueries.selectAll()
                .executeAsListAwait()
                .filter { item -> item.protocol != FileProtocol.Share }
                .map { item -> item.toSyncSnapshotItem() }
        }

    override suspend fun replaceFavorites(items: List<SyncFavoriteSnapshotItem>) {
        withContext(Dispatchers.Default) {
            database.fileFavoriteQueries.deleteAllExceptProtocol(FileProtocol.Share).awaitDatabaseReady()
            items
                .filter { item -> item.protocol != FileProtocol.Share }
                .forEach { item ->
                    database.fileFavoriteQueries.insert(
                        name = item.name,
                        isDirectory = item.isDirectory,
                        isFixed = item.isFixed,
                        path = item.path,
                        mineType = item.mineType,
                        size = item.size,
                        createdDate = item.createdDate,
                        updatedDate = item.updatedDate,
                        protocol = item.protocol,
                        protocolId = item.protocolId,
                    ).awaitDatabaseReady()
                }
        }
    }
}

private fun DrawerBookmark.toSyncSnapshotItem(): SyncBookmarkSnapshotItem =
    SyncBookmarkSnapshotItem(
        name = name,
        type = type,
        path = path,
        icon = icon,
        sort = sort,
    )

private fun SyncBookmarkSnapshotItem.toDrawerBookmark(sortFallback: Long): DrawerBookmark =
    DrawerBookmark(
        name = name,
        type = type,
        path = path,
        icon = icon,
        sort = sort.takeIf { it > 0L } ?: sortFallback,
    )

private fun FileFavorite.toSyncSnapshotItem(): SyncFavoriteSnapshotItem =
    SyncFavoriteSnapshotItem(
        name = name,
        isDirectory = isDirectory,
        isFixed = isFixed,
        path = path,
        mineType = mineType,
        size = size,
        createdDate = createdDate,
        updatedDate = updatedDate,
        protocol = protocol,
        protocolId = protocolId,
    )
