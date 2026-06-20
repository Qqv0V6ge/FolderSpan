package app.filemanager.utils

import app.filemanager.test.createInMemorySettings
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.settings.SettingsState
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsChangeSyncTest {
    @AfterTest
    fun tearDown() {
        SettingsChangeSync.setHandler(null)
        SyncSnapshotChangeNotifier.setBookmarkHandler(null)
        SyncSnapshotChangeNotifier.setFavoriteHandler(null)
    }

    @Test
    fun settingsStateNotifiesOnlySyncableUserSettingChanges() {
        val changedKeys = mutableListOf<String>()
        val state = SettingsState(createInMemorySettings())
        SettingsChangeSync.setHandler { key -> changedKeys.add(key) }

        state.setFileSharePort(13000)
        state.setDynamicColorEnabled(false, sync = false)
        state.setCryptoKey("secret")

        assertEquals(listOf(SettingsUtils.KEY_FILE_SHARE_PORT), changedKeys)
    }

    @Test
    fun drawerStateDoesNotNotifyWebRtcDrawerSettings() {
        val changedKeys = mutableListOf<String>()
        val drawerState = DrawerState(createInMemorySettings())
        SettingsChangeSync.setHandler { key -> changedKeys.add(key) }

        drawerState.updateShowWebRtc(true)
        drawerState.updateShowDevice(false)

        assertEquals(listOf(SettingsUtils.KEY_DRAWER_SHOW_DEVICE), changedKeys)
    }

    @Test
    fun syncSnapshotChangeNotifierEmitsBookmarkAndFavoriteChanges() {
        val changes = mutableListOf<String>()
        SyncSnapshotChangeNotifier.setBookmarkHandler { changes += "bookmarks" }
        SyncSnapshotChangeNotifier.setFavoriteHandler { changes += "favorites" }

        SyncSnapshotChangeNotifier.onBookmarksChanged()
        SyncSnapshotChangeNotifier.onFavoritesChanged()

        assertEquals(listOf("bookmarks", "favorites"), changes)
    }
}
