package app.filemanager.utils

object SyncSnapshotChangeNotifier {
    private var bookmarkHandler: (() -> Unit)? = null
    private var favoriteHandler: (() -> Unit)? = null

    fun setBookmarkHandler(handler: (() -> Unit)?) {
        bookmarkHandler = handler
    }

    fun setFavoriteHandler(handler: (() -> Unit)?) {
        favoriteHandler = handler
    }

    fun onBookmarksChanged() {
        bookmarkHandler?.invoke()
    }

    fun onFavoritesChanged() {
        favoriteHandler?.invoke()
    }
}
