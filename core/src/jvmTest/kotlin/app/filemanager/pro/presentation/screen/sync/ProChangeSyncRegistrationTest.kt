package app.filemanager.pro.presentation.screen.sync

import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.core.datastore.InMemoryAuthSessionStore
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.domain.usecase.ManualSyncCategory
import app.filemanager.pro.domain.usecase.SyncSnapshotKey
import app.filemanager.utils.SettingsChangeSync
import app.filemanager.utils.SettingsUtils
import app.filemanager.utils.SyncSnapshotChangeNotifier
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ProChangeSyncRegistrationTest {

    @AfterTest
    fun tearDown() {
        SettingsChangeSync.setHandler(null)
        SyncSnapshotChangeNotifier.setBookmarkHandler(null)
        SyncSnapshotChangeNotifier.setFavoriteHandler(null)
        SyncSnapshotChangeNotifier.setDeviceConfigurationHandler(null)
        SyncSnapshotChangeNotifier.setRoleConfigurationHandler(null)
        SyncSnapshotChangeNotifier.setNetworkConfigurationHandler(null)
        SyncSnapshotChangeNotifier.setWebRtcConfigurationHandler(null)
        SyncSnapshotChangeNotifier.setSyncTasksConfigurationHandler(null)
        SessionManager.initialize(InMemoryAuthSessionStore())
    }

    @Test
    fun settingChangeUsesSelectedManualSyncCategories() = runTest {
        val settings = MapSettings()
        settings.putInt(SettingsUtils.KEY_FILE_SHARE_PORT, 13000)
        settings.putString(
            SettingsUtils.KEY_MANUAL_DATA_SYNC_SELECTED_CATEGORIES,
            Json.encodeToString(
                listOf(
                    ManualSyncCategory.Bookmarks.name,
                    ManualSyncCategory.Roles.name,
                ),
            ),
        )
        SessionManager.initialize(InMemoryAuthSessionStore(AuthSession(accessToken = "token-value")))
        val calls = mutableListOf<Set<ManualSyncCategory>>()

        registerProDeviceSettingChangeSync(settings, this) { _, categories ->
            calls += categories
        }

        SettingsChangeSync.onSettingChanged(SettingsUtils.KEY_FILE_SHARE_PORT)
        testScheduler.advanceUntilIdle()

        assertEquals(
            listOf(setOf(ManualSyncCategory.Bookmarks, ManualSyncCategory.Roles)),
            calls,
        )
        assertEquals(
            listOf(SettingsUtils.KEY_FILE_SHARE_PORT),
            Json.decodeFromString<List<String>>(
                settings.getString(SettingsUtils.KEY_SETTINGS_SYNC_PENDING_SETTING_KEYS, "[]"),
            ),
        )
    }

    @Test
    fun snapshotChangesUseSelectedManualSyncCategories() = runTest {
        val settings = MapSettings()
        settings.putString(
            SettingsUtils.KEY_MANUAL_DATA_SYNC_SELECTED_CATEGORIES,
            Json.encodeToString(
                listOf(
                    ManualSyncCategory.Settings.name,
                    ManualSyncCategory.Networks.name,
                ),
            ),
        )
        SessionManager.initialize(InMemoryAuthSessionStore(AuthSession(accessToken = "token-value")))
        val calls = mutableListOf<Set<ManualSyncCategory>>()

        registerProSnapshotChangeSync(settings, this) { _, categories ->
            calls += categories
        }

        SyncSnapshotChangeNotifier.onBookmarksChanged()
        SyncSnapshotChangeNotifier.onRoleConfigurationChanged()
        SyncSnapshotChangeNotifier.onWebRtcConfigurationChanged()
        testScheduler.advanceTimeBy(TEST_SNAPSHOT_UPLOAD_DEBOUNCE_MS)
        testScheduler.advanceUntilIdle()

        assertEquals(
            listOf(
                setOf(ManualSyncCategory.Settings, ManualSyncCategory.Networks),
                setOf(ManualSyncCategory.Settings, ManualSyncCategory.Networks),
                setOf(ManualSyncCategory.Settings, ManualSyncCategory.Networks),
            ),
            calls,
        )
        assertEquals(
            listOf(
                SyncSnapshotKey.Bookmarks.remoteKey,
                SyncSnapshotKey.Roles.remoteKey,
                SyncSnapshotKey.WebRtc.remoteKey,
            ).sorted(),
            Json.decodeFromString<List<String>>(
                settings.getString(SettingsUtils.KEY_SETTINGS_SYNC_PENDING_SNAPSHOT_KEYS, "[]"),
            ),
        )
    }
}

private const val TEST_SNAPSHOT_UPLOAD_DEBOUNCE_MS = 300L
