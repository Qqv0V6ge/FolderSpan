package com.folderspan.service.path

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.createSettings
import com.folderspan.data.file.FileFilterSort
import com.folderspan.data.file.FileFilterType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.db.*
import com.folderspan.exception.AuthorityException
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.data.CreateDirectoryRequest
import com.folderspan.service.data.DeleteDirectoryRequest
import com.folderspan.service.data.ListRequest
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.deleteDeviceRoleAuthorizationState
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class DevicePathServiceTest {
    @Test
    fun listBuildsDeviceScopedEntriesForLocalFiles() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState) { "local-device" }
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)

        val directory = Files.createTempDirectory("device-path-service-list").toRealPath()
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

        val directory = Files.createTempDirectory("device-path-service-empty").toRealPath()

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
                delay(100.milliseconds)
                activeListings.decrementAndGet()
                Result.success(emptyList())
            },
            listLimiter = FixedDirectoryListLimiter(2),
        )
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)
        val directory = Files.createTempDirectory("device-path-service-concurrency").toRealPath()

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
    fun listRejectsSymlinkThatEscapesAuthorizedRoot() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState) { "local-device" }
        val allowedRoot = Files.createTempDirectory("device-path-list-allowed")
        val outsideRoot = Files.createTempDirectory("device-path-list-outside")
        Files.writeString(outsideRoot.resolve("secret.txt"), "secret")
        val link = allowedRoot.resolve("outside-link")
        Files.createSymbolicLink(link, outsideRoot)
        grantRestrictedRoot(database, certificateState, allowedRoot.absolutePathString())

        val result = service.list(RESTRICTED_TOKEN, ListRequest(link.absolutePathString()))

        assertTrue(result.isFailure)
        assertIs<SecurityBoundaryException>(result.exceptionOrNull())
        Unit
    }

    @Test
    fun createDirectoryRejectsSymlinkAncestorOutsideAuthorizedRoot() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState)
        val allowedRoot = Files.createTempDirectory("device-path-create-allowed")
        val outsideRoot = Files.createTempDirectory("device-path-create-outside")
        val link = allowedRoot.resolve("outside-link")
        Files.createSymbolicLink(link, outsideRoot)
        grantRestrictedRoot(database, certificateState, allowedRoot.absolutePathString())

        val result = service.createDirectory(
            RESTRICTED_TOKEN,
            CreateDirectoryRequest(link.resolve("created-outside").absolutePathString()),
        )

        assertTrue(result.isFailure)
        assertIs<SecurityBoundaryException>(result.exceptionOrNull())
        assertTrue(Files.notExists(outsideRoot.resolve("created-outside")))
    }

    @Test
    fun deleteDirectoryRejectsSymlinkAncestorOutsideAuthorizedRoot() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState)
        val allowedRoot = Files.createTempDirectory("device-path-delete-allowed")
        val outsideRoot = Files.createTempDirectory("device-path-delete-outside")
        val victim = Files.createDirectories(outsideRoot.resolve("victim"))
        Files.writeString(victim.resolve("keep.txt"), "keep")
        val link = allowedRoot.resolve("outside-link")
        Files.createSymbolicLink(link, outsideRoot)
        grantRestrictedRoot(database, certificateState, allowedRoot.absolutePathString())

        val result = service.deleteDirectory(
            RESTRICTED_TOKEN,
            DeleteDirectoryRequest(link.resolve("victim").absolutePathString()),
        )

        assertTrue(result.isFailure)
        assertIs<SecurityBoundaryException>(result.exceptionOrNull())
        assertTrue(Files.exists(victim.resolve("keep.txt")))
    }

    @Test
    fun deletingRoleRemovesMappingsAndRevokesOnlyAffectedLiveTokens() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        grantRestrictedRoot(database, certificateState, "/restricted")
        certificateState.setDeviceTokenAndPermission("restricted-device", "restricted-token", RESTRICTED_ROLE_ID)
        certificateState.setDeviceTokenAndPermission("guest-device", "guest-token", 2L)

        deleteDeviceRoleAuthorizationState(database, certificateState, RESTRICTED_ROLE_ID)

        assertEquals(
            0L,
            database.deviceRoleDevicePermissionQueries
                .queryCountByDeviceRoleId(RESTRICTED_ROLE_ID)
                .executeAsOne(),
        )
        assertEquals(null, database.deviceRoleQueries.selectById(RESTRICTED_ROLE_ID).executeAsOneOrNull())
        assertFalse(certificateState.isTokenValid("restricted-token"))
        assertEquals(null, certificateState.getDeviceIdByToken("restricted-token"))
        assertTrue(certificateState.isTokenValid("guest-token"))
    }

    @Test
    fun listReturnsIgnoredChildrenWhenNormalPermissionsAllow() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val service = DevicePathService(certificateState) { "local-device" }
        val token = "token-admin"
        certificateState.setTokenPermission(token, 1L)

        val parent = Files.createTempDirectory("device-path-ignore-parent").toRealPath()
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

        val directory = Files.createTempDirectory("device-path-ignore-deny").toRealPath()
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

private const val RESTRICTED_ROLE_ID = 99L
private const val RESTRICTED_TOKEN = "token-restricted-root"

private suspend fun grantRestrictedRoot(
    database: FolderSpanDatabase,
    certificateState: DeviceCertificateState,
    root: String,
) {
    database.deviceRoleQueries.insertWithId(
        id = RESTRICTED_ROLE_ID,
        name = "Restricted",
        comment = null,
        sortOrder = 1L,
    )
    database.devicePermissionQueries.insertWithId(
        id = 99L,
        path = root,
        useAll = true,
        read = true,
        write = true,
        remove = true,
        rename = true,
        sortOrder = 1L,
        comment = null,
    )
    database.deviceRoleDevicePermissionQueries.insert(
        deviceRoleId = RESTRICTED_ROLE_ID,
        devicePermissionId = 99L,
    )
    certificateState.setTokenPermission(RESTRICTED_TOKEN, RESTRICTED_ROLE_ID)
}

private fun upsertPathPreference(
    database: FolderSpanDatabase,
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

private fun createInMemoryDatabase(): FolderSpanDatabase {
    SettingsUtils.init(createSettings())
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    FolderSpanDatabase.Schema.create(driver)
    DatabaseReady.markReady()

    return FolderSpanDatabase(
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
    override fun decode(databaseValue: String): List<String> =
        databaseValue.split(",").map { item -> item.trim() }.filter { item -> item.isNotEmpty() }

    override fun encode(value: List<String>): String = value.joinToString(",")
}

private val fileFilterSortAdapter = object : ColumnAdapter<FileFilterSort, String> {
    override fun decode(databaseValue: String): FileFilterSort = FileFilterSort.valueOf(databaseValue)
    override fun encode(value: FileFilterSort): String = value.name
}
