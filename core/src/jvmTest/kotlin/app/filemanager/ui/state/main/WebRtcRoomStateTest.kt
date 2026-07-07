package app.filemanager.ui.state.main

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.filemanager.data.file.FileFilterSort
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.webrtc.WebRtcRoomInput
import app.filemanager.data.main.webrtc.WebRtcRoomSource
import app.filemanager.db.*
import app.filemanager.service.webrtc.signaling.generateRoomId
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.utils.*
import com.russhwolf.settings.PreferencesSettings
import kotlinx.coroutines.runBlocking
import java.util.*
import java.util.prefs.Preferences
import kotlin.test.*

class WebRtcRoomStateTest {
    @Test
    fun addUpdateDeleteRoomPersistsRecords() = runBlocking {
        val settings = createIsolatedSettings()
        val database = createInMemoryDatabase(settings)
        val state = WebRtcRoomState(database)
        val changes = mutableListOf<String>()
        SyncSnapshotChangeNotifier.setWebRtcConfigurationHandler { changes += "webrtc" }

        val initialRoom = WebRtcRoomInput(
            name = "测试房间",
            wssUrl = "wss://example.com/ws",
            roomId = generateRoomId(),
            stunUrl = "stun:example.com:3478",
            turnUrl = "turn:example.com:3478",
            turnUsername = "user-a",
            turnPassword = "secret-a",
            source = WebRtcRoomSource.Other,
        )

        val roomId = assertNotNull(state.addRoom(initialRoom))
        assertEquals(1, state.rooms.size)

        val savedRoom = database.webRtcRoomQueries.selectAll().executeAsListAwait().single()
        assertEquals("测试房间", savedRoom.name)
        assertEquals(WebRtcRoomSource.Other.name, savedRoom.source)
        assertEquals(0L, savedRoom.pinned)
        assertNotEquals("secret-a", savedRoom.turnPassword)

        val updatedRoom = initialRoom.copy(
            name = "更新后房间",
            roomId = generateRoomId(),
            turnPassword = "secret-b",
            source = WebRtcRoomSource.Official,
        )
        assertTrue(state.updateRoom(roomId, updatedRoom))

        val updatedRow = database.webRtcRoomQueries.selectById(roomId).executeAsOneAwait()
        assertEquals("更新后房间", updatedRow.name)
        assertEquals(WebRtcRoomSource.Official.name, updatedRow.source)
        assertEquals(WebRtcRoomSource.Official, state.rooms.single().source)
        assertTrue(state.rooms.single().roomIdValid)
        assertEquals("secret-b", state.rooms.single().turnPassword)

        assertTrue(state.deleteRoom(roomId))
        assertEquals(0, state.rooms.size)
        assertEquals(0, database.webRtcRoomQueries.countAll().executeAsOneAwait())
        assertEquals(listOf("webrtc", "webrtc", "webrtc"), changes)
        SyncSnapshotChangeNotifier.setWebRtcConfigurationHandler(null)
    }

    @Test
    fun loadPersistedReadsSavedRooms() = runBlocking {
        val settings = createIsolatedSettings()
        val database = createInMemoryDatabase(settings)
        val existingPassword = SymmetricCrypto.encrypt("persisted-secret")
        database.webRtcRoomQueries.insert(
            name = "已存在房间",
            wssUrl = "wss://persisted.example/ws",
            roomId = generateRoomId(),
            stunUrl = "stun:persisted.example:3478",
            turnUrl = "turn:persisted.example:3478",
            turnUsername = "persisted-user",
            turnPassword = existingPassword,
            source = WebRtcRoomSource.Official.name,
            pinned = 0L,
            sortOrder = 0L,
            createdAt = 1L,
            updatedAt = 1L
        ).awaitDatabaseReady()

        val state = WebRtcRoomState(database)
        state.loadPersisted()

        assertEquals(1, state.rooms.size)
        assertEquals("已存在房间", state.rooms.single().name)
        assertEquals(WebRtcRoomSource.Official, state.rooms.single().source)
        assertEquals("persisted-secret", state.rooms.single().turnPassword)
        assertEquals(false, state.rooms.single().pinned)
    }

    @Test
    fun invalidRoomInputIsRejected() = runBlocking {
        val settings = createIsolatedSettings()
        val database = createInMemoryDatabase(settings)
        val state = WebRtcRoomState(database)

        val result = state.addRoom(
            WebRtcRoomInput(
                name = "无效房间",
                wssUrl = "wss://example.com/ws",
                roomId = "invalid-room-id",
                stunUrl = "",
                turnUrl = "",
                turnUsername = "",
                turnPassword = "",
                source = WebRtcRoomSource.Other,
            )
        )

        assertNull(result)
        assertEquals(0, database.webRtcRoomQueries.countAll().executeAsOneAwait())
    }

    @Test
    fun httpSignalingRoomCannotOmitRoomId() = runBlocking {
        val settings = createIsolatedSettings()
        val database = createInMemoryDatabase(settings)
        val state = WebRtcRoomState(database)

        val result = state.addRoom(
            WebRtcRoomInput(
                name = "HTTP 信令",
                wssUrl = "http://127.0.0.1:12040",
                roomId = "",
                stunUrl = "",
                turnUrl = "",
                turnUsername = "",
                turnPassword = "",
                source = WebRtcRoomSource.Other,
            )
        )

        assertNull(result)
        assertEquals(0, database.webRtcRoomQueries.countAll().executeAsOneAwait())
    }

    @Test
    fun togglePinnedPersistsAndSortsPinnedRoomsFirst() = runBlocking {
        val settings = createIsolatedSettings()
        val database = createInMemoryDatabase(settings)
        val state = WebRtcRoomState(database)

        val firstId = assertNotNull(
            state.addRoom(
                WebRtcRoomInput(
                    name = "普通房间",
                    wssUrl = "wss://a.example/ws",
                    roomId = generateRoomId(),
                    stunUrl = "",
                    turnUrl = "",
                    turnUsername = "",
                    turnPassword = "",
                    source = WebRtcRoomSource.Other,
                )
            )
        )
        val secondId = assertNotNull(
            state.addRoom(
                WebRtcRoomInput(
                    name = "待置顶房间",
                    wssUrl = "wss://b.example/ws",
                    roomId = generateRoomId(),
                    stunUrl = "",
                    turnUrl = "",
                    turnUsername = "",
                    turnPassword = "",
                    source = WebRtcRoomSource.Other,
                )
            )
        )

        assertTrue(state.togglePinned(secondId))

        assertEquals(listOf(secondId, firstId), state.rooms.map { item -> item.id })
        assertTrue(state.rooms.first().pinned)
        assertEquals(1L, database.webRtcRoomQueries.selectById(secondId).executeAsOneAwait().pinned)

        assertTrue(state.togglePinned(secondId))
        assertEquals(listOf(firstId, secondId), state.rooms.map { item -> item.id })
        assertEquals(0L, database.webRtcRoomQueries.selectById(secondId).executeAsOneAwait().pinned)
    }

    @Test
    fun batchPinAndDeleteOnlyAffectSelectedRooms() = runBlocking {
        val settings = createIsolatedSettings()
        val database = createInMemoryDatabase(settings)
        val state = WebRtcRoomState(database)

        val firstId = assertNotNull(
            state.addRoom(
                WebRtcRoomInput(
                    name = "房间 A",
                    wssUrl = "wss://a.example/ws",
                    roomId = generateRoomId(),
                    stunUrl = "",
                    turnUrl = "",
                    turnUsername = "",
                    turnPassword = "",
                    source = WebRtcRoomSource.Other,
                )
            )
        )
        val secondId = assertNotNull(
            state.addRoom(
                WebRtcRoomInput(
                    name = "房间 B",
                    wssUrl = "wss://b.example/ws",
                    roomId = generateRoomId(),
                    stunUrl = "",
                    turnUrl = "",
                    turnUsername = "",
                    turnPassword = "",
                    source = WebRtcRoomSource.Other,
                )
            )
        )
        val thirdId = assertNotNull(
            state.addRoom(
                WebRtcRoomInput(
                    name = "房间 C",
                    wssUrl = "wss://c.example/ws",
                    roomId = generateRoomId(),
                    stunUrl = "",
                    turnUrl = "",
                    turnUsername = "",
                    turnPassword = "",
                    source = WebRtcRoomSource.Other,
                )
            )
        )

        assertEquals(2, state.setPinned(listOf(firstId, thirdId), pinned = true))
        assertEquals(
            listOf(firstId, thirdId),
            state.rooms.filter { item -> item.pinned }.map { item -> item.id }
        )
        assertEquals(1L, database.webRtcRoomQueries.selectById(firstId).executeAsOneAwait().pinned)
        assertEquals(0L, database.webRtcRoomQueries.selectById(secondId).executeAsOneAwait().pinned)
        assertEquals(1L, database.webRtcRoomQueries.selectById(thirdId).executeAsOneAwait().pinned)

        assertEquals(1, state.setPinned(listOf(firstId, secondId), pinned = false))
        assertEquals(listOf(thirdId), state.rooms.filter { item -> item.pinned }.map { item -> item.id })

        assertEquals(2, state.deleteRooms(listOf(firstId, thirdId)))
        assertEquals(listOf(secondId), state.rooms.map { item -> item.id })
        assertEquals(1, database.webRtcRoomQueries.countAll().executeAsOneAwait())
    }
}

private fun createIsolatedSettings(): PreferencesSettings {
    val node = Preferences.userRoot().node("filemanager-test-${UUID.randomUUID()}")
    return PreferencesSettings(node)
}

private fun createInMemoryDatabase(settings: PreferencesSettings): FileManagerDatabase {
    SettingsUtils.init(settings)
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    FileManagerDatabase.Schema.create(driver)
    DatabaseReady.markReady()

    return FileManagerDatabase(
        driver = driver,
        DeviceAdapter = Device.Adapter(
            typeAdapter = deviceTypeAdapter,
        ),
        DeviceConnectAdapter = DeviceConnect.Adapter(
            connectionTypeAdapter = deviceConnectTypeAdapter,
            categoryAdapter = deviceCategoryAdapter,
        ),
        FileBookmarkAdapter = FileBookmark.Adapter(
            typeAdapter = drawerBookmarkTypeAdapter,
        ),
        FileFavoriteAdapter = FileFavorite.Adapter(
            protocolAdapter = fileProtocolAdapter,
        ),
        FileRecentAdapter = FileRecent.Adapter(
            protocolAdapter = fileProtocolAdapter,
        ),
        FileFilterAdapter = FileFilter.Adapter(
            typeAdapter = fileFilterTypeAdapter,
            extensionsAdapter = listOfStringsAdapter
        ),
        DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(
            connectionTypeAdapter = deviceConnectTypeAdapter,
        ),
        FilePathPreferenceAdapter = FilePathPreference.Adapter(
            protocolAdapter = fileProtocolAdapter,
            sortAdapter = fileFilterSortAdapter,
            ignoreFilesAdapter = listOfStringsAdapter,
        )
    )
}

private val deviceTypeAdapter = object : ColumnAdapter<DeviceType, String> {
    override fun decode(databaseValue: String): DeviceType = DeviceType.valueOf(databaseValue)
    override fun encode(value: DeviceType): String = value.name
}

private val deviceConnectTypeAdapter = object : ColumnAdapter<DeviceConnectType, String> {
    override fun decode(databaseValue: String): DeviceConnectType = DeviceConnectType.valueOf(databaseValue)
    override fun encode(value: DeviceConnectType): String = value.name
}

private val deviceCategoryAdapter = object : ColumnAdapter<DeviceCategory, String> {
    override fun decode(databaseValue: String): DeviceCategory = DeviceCategory.valueOf(databaseValue)
    override fun encode(value: DeviceCategory): String = value.name
}

private val drawerBookmarkTypeAdapter = object : ColumnAdapter<DrawerBookmarkType, String> {
    override fun decode(databaseValue: String): DrawerBookmarkType = DrawerBookmarkType.valueOf(databaseValue)
    override fun encode(value: DrawerBookmarkType): String = value.name
}

private val fileProtocolAdapter = object : ColumnAdapter<FileProtocol, String> {
    override fun decode(databaseValue: String): FileProtocol = FileProtocol.valueOf(databaseValue)
    override fun encode(value: FileProtocol): String = value.name
}

private val fileFilterTypeAdapter = object : ColumnAdapter<FileFilterType, String> {
    override fun decode(databaseValue: String): FileFilterType = FileFilterType.valueOf(databaseValue)
    override fun encode(value: FileFilterType): String = value.name
}

private val listOfStringsAdapter = object : ColumnAdapter<List<String>, String> {
    override fun decode(databaseValue: String): List<String> {
        return if (databaseValue.isEmpty()) {
            listOf()
        } else {
            databaseValue.split(",")
        }
    }

    override fun encode(value: List<String>): String = value.joinToString(separator = ",")
}

private val fileShareStatusAdapter = object : ColumnAdapter<FileShareStatus, String> {
    override fun decode(databaseValue: String): FileShareStatus = FileShareStatus.valueOf(databaseValue)
    override fun encode(value: FileShareStatus): String = value.name
}

private val syncConflictPolicyAdapter = object : ColumnAdapter<SyncConflictPolicy, String> {
    override fun decode(databaseValue: String): SyncConflictPolicy = SyncConflictPolicy.valueOf(databaseValue)
    override fun encode(value: SyncConflictPolicy): String = value.name
}

private val syncScheduleTypeAdapter = object : ColumnAdapter<SyncScheduleType, String> {
    override fun decode(databaseValue: String): SyncScheduleType = SyncScheduleType.valueOf(databaseValue)
    override fun encode(value: SyncScheduleType): String = value.name
}

private val syncRunStatusAdapter = object : ColumnAdapter<SyncRunStatus, String> {
    override fun decode(databaseValue: String): SyncRunStatus = SyncRunStatus.valueOf(databaseValue)
    override fun encode(value: SyncRunStatus): String = value.name
}

private val fileFilterSortAdapter = object : ColumnAdapter<FileFilterSort, String> {
    override fun decode(databaseValue: String): FileFilterSort = FileFilterSort.valueOf(databaseValue)
    override fun encode(value: FileFilterSort): String = value.name
}
