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
import app.filemanager.db.*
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.absolutePathString
import kotlin.test.*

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
    fun listLimitsConcurrentDirectoryEnumeration() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val activeListings = AtomicInteger(0)
        val maxActiveListings = AtomicInteger(0)
        val service = DevicePathService(
            deviceCertificateState = certificateState,
            localDeviceIdProvider = { "local-device" },
            listDirectory = {
                val active = activeListings.incrementAndGet()
                maxActiveListings.updateAndGet { current -> maxOf(current, active) }
                delay(100)
                activeListings.decrementAndGet()
                Result.success(emptyList())
            },
            listLimiter = FixedDirectoryListLimiter(2),
        )
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)
        val directory = Files.createTempDirectory("device-path-service-concurrency")

        val results = List(6) {
            async { service.list(token, ListRequest(directory.absolutePathString())) }
        }.awaitAll()

        assertTrue(results.all { result -> result.isSuccess })
        assertEquals(2, maxActiveListings.get())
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

    @Test
    fun listReturnsIgnoredChildrenWhenNormalPermissionsAllow() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState) { "local-device" }
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)

        val parent = Files.createTempDirectory("device-path-ignore-parent")
        val child = parent.resolve("child")
        Files.createDirectories(child)
        Files.writeString(parent.resolve(".gitignore"), "parent-only\n")
        Files.writeString(child.resolve(".gitignore"), "child-only\n")
        Files.writeString(child.resolve("parent-only"), "parent")
        Files.writeString(child.resolve("child-only"), "child")
        Files.writeString(child.resolve("visible.txt"), "visible")

        upsertPathPreference(database, parent.absolutePathString(), listOf(".gitignore"), timestamp = 1L)
        upsertPathPreference(database, child.absolutePathString(), listOf(".gitignore"), timestamp = 2L)

        val result = service.list(token, ListRequest(child.absolutePathString()))

        assertTrue(result.isSuccess)
        val restored = restoreDevicePathEntries(child.absolutePathString(), result.getOrThrow())
        val names = restored.map { item -> item.name }.toSet()
        assertTrue("child-only" in names)
        assertTrue("parent-only" in names)
        assertTrue("visible.txt" in names)
    }

    @Test
    fun listAllowsIgnoredDirectoryDirectAccessWhenNormalPermissionsAllow() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState) { "local-device" }
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)

        val directory = Files.createTempDirectory("device-path-ignore-deny")
        val ignoredDirectory = directory.resolve("ignored-dir")
        Files.createDirectories(ignoredDirectory)
        Files.writeString(ignoredDirectory.resolve("inside.txt"), "inside")
        Files.writeString(directory.resolve(".gitignore"), "ignored-dir/\n")
        upsertPathPreference(database, directory.absolutePathString(), listOf(".gitignore"), timestamp = 1L)

        val result = service.list(token, ListRequest(ignoredDirectory.absolutePathString()))

        assertTrue(result.isSuccess)
        val restored = restoreDevicePathEntries(ignoredDirectory.absolutePathString(), result.getOrThrow())
        assertTrue(restored.any { item -> item.name == "inside.txt" })
    }

    @Test
    fun pathPreferencePersistsIgnoreFilesWithSortAndHiddenValues() {
        val database = createInMemoryDatabase()
        val path = "/tmp/preference"
        database.filePathPreferenceQueries.upsert(
            protocol = FileProtocol.Local,
            protocolId = "",
            path = path,
            sort = FileFilterSort.SizeDesc,
            isHideFile = true,
            ignoreFiles = listOf(".gitignore", ".dockerignore"),
            createdAt = 1L,
            updatedAt = 2L,
            lastAccessed = 3L,
        )

        val preference = database.filePathPreferenceQueries.queryByPath(
            protocol = FileProtocol.Local,
            protocolId = "",
            path = path,
        ).executeAsOne()

        assertEquals(FileFilterSort.SizeDesc, preference.sort)
        assertTrue(preference.isHideFile)
        assertEquals(listOf(".gitignore", ".dockerignore"), preference.ignoreFiles)
    }
}

private fun upsertPathPreference(
    database: FileManagerDatabase,
    path: String,
    ignoreFiles: List<String>,
    timestamp: Long,
) {
    database.filePathPreferenceQueries.upsert(
        protocol = FileProtocol.Local,
        protocolId = "",
        path = path,
        sort = FileFilterSort.NameAsc,
        isHideFile = false,
        ignoreFiles = ignoreFiles,
        createdAt = timestamp,
        updatedAt = timestamp,
        lastAccessed = timestamp,
    )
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
