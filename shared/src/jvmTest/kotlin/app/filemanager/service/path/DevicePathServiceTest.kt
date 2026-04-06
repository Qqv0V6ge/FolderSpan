package app.filemanager.service.path

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.filemanager.createSettings
import app.filemanager.data.file.FileFilterSort
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.db.Device
import app.filemanager.db.DeviceConnect
import app.filemanager.db.DeviceReceiveShare
import app.filemanager.db.FileBookmark
import app.filemanager.db.FileFavorite
import app.filemanager.db.FileFilter
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.FilePathPreference
import app.filemanager.db.FileRecent
import app.filemanager.db.ShareHistory
import app.filemanager.db.SyncTask
import app.filemanager.exception.AuthorityException
import app.filemanager.service.data.CreateDirectoryRequest
import app.filemanager.service.data.ListRequest
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.SyncConflictPolicy
import app.filemanager.ui.state.main.SyncRunStatus
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.utils.DatabaseReady
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DevicePathServiceTest {
    @Test
    fun listBuildsDeviceScopedEntriesForLocalFiles() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState) { "local-device" }
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)

        val directory = Files.createTempDirectory("device-path-service-list")
        Files.createDirectories(directory.resolve("docs"))
        Files.writeString(directory.resolve("hello.txt"), "hello")

        val result = service.list(token, ListRequest(directory.absolutePathString()))

        assertTrue(result.isSuccess)
        val entries = result.getOrThrow()
        val restored = restoreDevicePathEntries(directory.absolutePathString(), entries)
        assertTrue(restored.any { it.protocol == FileProtocol.Device && it.protocolId == "local-device" })
        assertTrue(restored.any { it.name == "hello.txt" && it.path.endsWith("hello.txt") })
        assertTrue(restored.any { it.name == "docs" && it.isDirectory })
    }

    @Test
    fun listReturnsEmptyEntriesForEmptyDirectory() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState) { "local-device" }
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)

        val directory = Files.createTempDirectory("device-path-service-empty")

        val result = service.list(token, ListRequest(directory.absolutePathString()))

        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun createDirectoryRejectsGuestWriteAccess() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState)
        val token = "token-guest"
        certificateState.setTokenPermission(token, 2L)

        val directory = Files.createTempDirectory("device-path-service-deny")
        val child = directory.resolve("new-folder").absolutePathString()

        val result = service.createDirectory(token, CreateDirectoryRequest(child))

        assertTrue(result.isFailure)
        assertIs<AuthorityException>(result.exceptionOrNull())
        assertTrue(Files.notExists(directory.resolve("new-folder")))
    }
}

private fun createInMemoryDatabase(): FileManagerDatabase {
    SettingsUtils.init(createSettings())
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
        ),
        SyncTaskAdapter = SyncTask.Adapter(
            sourceProtocolAdapter = fileProtocolAdapter,
            targetProtocolAdapter = fileProtocolAdapter,
            conflictPolicyAdapter = syncConflictPolicyAdapter,
            scheduleTypeAdapter = syncScheduleTypeAdapter,
            lastStatusAdapter = syncRunStatusAdapter,
        ),
        FilePathPreferenceAdapter = FilePathPreference.Adapter(
            protocolAdapter = fileProtocolAdapter,
            sortAdapter = fileFilterSortAdapter,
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
    override fun decode(databaseValue: String): List<String> =
        databaseValue.split(",").map { item -> item.trim() }.filter { item -> item.isNotEmpty() }

    override fun encode(value: List<String>): String = value.joinToString(",")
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
