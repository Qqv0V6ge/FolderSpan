package com.folderspan.utils

object SyncSnapshotChangeNotifier {
    private val pluginEventHandlers = mutableListOf<(String) -> Unit>()
    private val pluginNotificationHandlers = mutableListOf<(String, String, String) -> Unit>()

    /** Registers a non-persistent observer used by host integrations such as the plugin event bridge. */
    fun addPluginEventHandler(handler: (String) -> Unit): () -> Unit {
        pluginEventHandlers += handler
        return { pluginEventHandlers.remove(handler) }
    }

    private fun notifyPluginEvent(type: String) {
        pluginEventHandlers.toList().forEach { handler -> runCatching { handler(type) } }
    }

    fun addPluginNotificationHandler(handler: (pluginId: String, progressId: String, actionId: String) -> Unit): () -> Unit {
        pluginNotificationHandlers += handler
        return { pluginNotificationHandlers.remove(handler) }
    }

    fun onPluginNotificationAction(pluginId: String, progressId: String, actionId: String) {
        pluginNotificationHandlers.toList().forEach { handler -> runCatching { handler(pluginId, progressId, actionId) } }
    }

    private var pluginHandler: (() -> Unit)? = null
    fun setPluginHandler(handler: (() -> Unit)?) { pluginHandler = handler }
    fun onPluginsChanged() { pluginHandler?.invoke(); notifyPluginEvent("plugins.changed") }
    private var bookmarkHandler: (() -> Unit)? = null
    private var favoriteHandler: (() -> Unit)? = null
    private var editorSearchHistoryHandler: (() -> Unit)? = null
    private var deviceConfigurationHandler: (() -> Unit)? = null
    private var roleConfigurationHandler: (() -> Unit)? = null
    private var networkConfigurationHandler: (() -> Unit)? = null
    private var syncTasksConfigurationHandler: (() -> Unit)? = null

    fun setBookmarkHandler(handler: (() -> Unit)?) {
        bookmarkHandler = handler
    }

    fun setFavoriteHandler(handler: (() -> Unit)?) {
        favoriteHandler = handler
    }

    fun setEditorSearchHistoryHandler(handler: (() -> Unit)?) {
        editorSearchHistoryHandler = handler
    }

    fun setDeviceConfigurationHandler(handler: (() -> Unit)?) {
        deviceConfigurationHandler = handler
    }

    fun setRoleConfigurationHandler(handler: (() -> Unit)?) {
        roleConfigurationHandler = handler
    }

    fun setNetworkConfigurationHandler(handler: (() -> Unit)?) {
        networkConfigurationHandler = handler
    }

    fun setSyncTasksConfigurationHandler(handler: (() -> Unit)?) {
        syncTasksConfigurationHandler = handler
    }

    fun onBookmarksChanged() {
        bookmarkHandler?.invoke()
        notifyPluginEvent("bookmarks.changed")
    }

    fun onFavoritesChanged() {
        favoriteHandler?.invoke()
        notifyPluginEvent("favorites.changed")
    }

    fun onEditorSearchHistoryChanged() {
        editorSearchHistoryHandler?.invoke()
        notifyPluginEvent("search.history.changed")
    }

    fun onDeviceConfigurationChanged() {
        deviceConfigurationHandler?.invoke()
        notifyPluginEvent("device.changed")
    }

    fun onRoleConfigurationChanged() {
        roleConfigurationHandler?.invoke()
        notifyPluginEvent("device.role.changed")
    }

    fun onNetworkConfigurationChanged() {
        networkConfigurationHandler?.invoke()
        notifyPluginEvent("network.changed")
    }

    fun onSyncTasksConfigurationChanged() {
        syncTasksConfigurationHandler?.invoke()
        notifyPluginEvent("sync.changed")
    }
}
