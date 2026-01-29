package app.filemanager.ui.state.main

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.Network
import app.filemanager.db.Device
import app.filemanager.db.DeviceConnect
import app.filemanager.db.DeviceReceiveShare
import app.filemanager.db.FileBookmark
import app.filemanager.db.FileFavorite
import app.filemanager.db.FileFilter
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.FileRecent
import app.filemanager.db.ShareHistory
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.utils.DatabaseReady
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkStateTest {
    @Test
    fun loadPersistedAddsNetworks() = runBlocking {
        val database = createInMemoryDatabase()
        database.networkDriveQueries.insert(
            name = "Test",
            protocol = "FTP",
            host = "127.0.0.1",
            username = "user",
            password = "pass",
            pathSeparator = "/"
        ).awaitDatabaseReady()

        val state = NetworkState(database)
        state.loadPersisted()

        assertEquals(1, state.entries.size)
        val entry = state.entries.single()
        val network = entry.network
        assertEquals("FTP", network.protocol)
        assertEquals("127.0.0.1", network.host)
        assertEquals("/", network.pathSeparator)
        assertEquals(true, entry.isPersisted)
    }

    @Test
    fun addNetworkRespectsPersistenceToggle() = runBlocking {
        val database = createInMemoryDatabase()
        val state = NetworkState(database)
        val sessionOnly = Network(
            name = "Session",
            pathSeparator = "/",
            protocol = "FTP",
            host = "10.0.0.1",
            username = "user",
            password = "pass"
        )

        state.addNetwork(sessionOnly, persist = false)
        assertEquals(1, state.entries.size)
        assertEquals(0, database.networkDriveQueries.selectAll().executeAsListAwait().size)

        val persisted = Network(
            name = "Saved",
            pathSeparator = "/",
            protocol = "SFTP",
            host = "10.0.0.2",
            username = "user2",
            password = "pass2"
        )
        state.addNetwork(persisted, persist = true)

        val saved = database.networkDriveQueries.selectAll().executeAsListAwait()
        assertEquals(1, saved.size)
        assertEquals("SFTP", saved.single().protocol)
        assertEquals(2, state.entries.size)
    }

    @Test
    fun updatePersistedTogglesDatabaseState() = runBlocking {
        val database = createInMemoryDatabase()
        val state = NetworkState(database)
        val network = Network(
            name = "Toggle",
            pathSeparator = "/",
            protocol = "FTP",
            host = "10.0.0.3",
            username = "user3",
            password = "pass3"
        )

        state.addNetwork(network, persist = false)
        val entry = state.entries.single()
        state.updatePersisted(entry, persist = true)
        assertEquals(1, database.networkDriveQueries.selectAll().executeAsListAwait().size)
        assertEquals(true, state.entries.single().isPersisted)

        val persistedEntry = state.entries.single()
        state.updatePersisted(persistedEntry, persist = false)
        assertEquals(0, database.networkDriveQueries.selectAll().executeAsListAwait().size)
        assertEquals(false, state.entries.single().isPersisted)
    }

    @Test
    fun removeEntryDeletesDatabaseRow() = runBlocking {
        val database = createInMemoryDatabase()
        val state = NetworkState(database)
        val network = Network(
            name = "Delete",
            pathSeparator = "/",
            protocol = "FTP",
            host = "10.0.0.4",
            username = "user4",
            password = "pass4"
        )

        state.addNetwork(network, persist = true)
        assertEquals(1, database.networkDriveQueries.selectAll().executeAsListAwait().size)
        val entry = state.entries.single()
        state.removeEntry(entry)
        assertEquals(0, state.entries.size)
        assertEquals(0, database.networkDriveQueries.selectAll().executeAsListAwait().size)
    }

    @Test
    fun updateEntryUpdatesPersistedRow() = runBlocking {
        val database = createInMemoryDatabase()
        val state = NetworkState(database)
        val network = Network(
            name = "Old",
            pathSeparator = "/",
            protocol = "FTP",
            host = "10.0.0.5",
            username = "user5",
            password = "pass5"
        )
        state.addNetwork(network, persist = true)
        val entry = state.entries.single()

        val updated = Network(
            name = "New",
            pathSeparator = "/",
            protocol = "FTP",
            host = "10.0.0.6",
            username = "user6",
            password = "pass6"
        )
        state.updateEntry(entry, updated)

        val saved = database.networkDriveQueries.selectAll().executeAsListAwait()
        assertEquals(1, saved.size)
        assertEquals("New", saved.single().name)
        assertEquals("10.0.0.6", saved.single().host)
        assertEquals("user6", saved.single().username)
        assertEquals("pass6", saved.single().password)
        assertEquals("New", state.entries.single().network.name)
    }
}

private fun createInMemoryDatabase(): FileManagerDatabase {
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
        ShareHistoryAdapter = ShareHistory.Adapter(
            statusAdapter = fileShareStatusAdapter,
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
