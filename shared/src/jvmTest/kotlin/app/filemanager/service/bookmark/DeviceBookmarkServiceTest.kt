package app.filemanager.service.bookmark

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
import app.filemanager.service.data.CreateBookmarkRequest
import app.filemanager.service.data.DeleteBookmarkRequest
import app.filemanager.service.data.UpdateBookmarkRequest
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.SyncConflictPolicy
import app.filemanager.ui.state.main.SyncRunStatus
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.utils.DatabaseReady
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

class DeviceBookmarkServiceTest {
    @Test
    fun bookmarkCrudWorksForAuthorizedToken() = runBlocking {
        val database = createInMemoryDatabase()
        withTestKoin(database) {
            val certificateState = DeviceCertificateState(database)
            val service = DeviceBookmarkService(certificateState)
            val token = "bookmark-admin"
            certificateState.setTokenPermission(token, 1L)

            val createResult = service.createBookmark(
                token,
                CreateBookmarkRequest(
                    name = "测试书签",
                    path = "/tmp/demo",
                    iconType = DrawerBookmarkType.Custom,
                    iconPath = "demo"
                )
            )
            assertTrue(createResult.isSuccess)

            val bookmarksAfterCreate = service.getBookmarks(token).getOrThrow()
            val created = bookmarksAfterCreate.first { it.name == "测试书签" }
            assertEquals("/tmp/demo", created.path)

            val updateResult = service.updateBookmark(
                token,
                UpdateBookmarkRequest(
                    id = created.id,
                    name = "已更新书签",
                    path = "/tmp/updated",
                    iconType = DrawerBookmarkType.Home,
                    iconPath = ""
                )
            )
            assertTrue(updateResult.isSuccess)

            val bookmarksAfterUpdate = service.getBookmarks(token).getOrThrow()
            val updated = bookmarksAfterUpdate.first { it.id == created.id }
            assertEquals("已更新书签", updated.name)
            assertEquals("/tmp/updated", updated.path)

            val deleteResult = service.deleteBookmark(token, DeleteBookmarkRequest(created.id))
            assertTrue(deleteResult.isSuccess)
            assertTrue(service.getBookmarks(token).getOrThrow().none { it.id == created.id })
        }
    }

    @Test
    fun bookmarkDeleteRejectsGuestToken() = runBlocking {
        val database = createInMemoryDatabase()
        withTestKoin(database) {
            val certificateState = DeviceCertificateState(database)
            val service = DeviceBookmarkService(certificateState)
            val adminToken = "bookmark-admin"
            val guestToken = "bookmark-guest"
            certificateState.setTokenPermission(adminToken, 1L)
            certificateState.setTokenPermission(guestToken, 999L)

            val createResult = service.createBookmark(
                adminToken,
                CreateBookmarkRequest("测试", "/tmp/guest", DrawerBookmarkType.Custom, "")
            )
            assertTrue(createResult.isSuccess)
            val created = service.getBookmarks(adminToken).getOrThrow().first { it.name == "测试" }

            val result = service.deleteBookmark(guestToken, DeleteBookmarkRequest(created.id))

            assertTrue(result.isFailure)
            assertIs<AuthorityException>(result.exceptionOrNull())
            assertTrue(service.getBookmarks(adminToken).getOrThrow().any { it.id == created.id })
        }
    }

    @Test
    fun fingerprintedTokenStaysValidDuringServiceAuthorizationCheck() = runBlocking {
        val database = createInMemoryDatabase()
        withTestKoin(database) {
            val certificateState = DeviceCertificateState(database)
            val service = DeviceBookmarkService(certificateState)
            val token = "bookmark-fingerprint"
            val fingerprint = DeviceTokenFingerprint(
                deviceId = "device-a",
                clientIp = "10.0.0.8",
                userAgent = "ktor-test"
            )

            certificateState.setDeviceTokenAndPermission(
                deviceId = "device-a",
                token = token,
                roleId = 1L,
                fingerprint = fingerprint
            )

            assertTrue(certificateState.isTokenValid(token, fingerprint))
            assertTrue(certificateState.isTokenValid(token))

            val result = service.getBookmarks(token)

            assertTrue(result.isSuccess)
            assertTrue(certificateState.isTokenValid(token, fingerprint))
            assertTrue(certificateState.isTokenValid(token))
        }
    }
}

private suspend fun withTestKoin(
    database: FileManagerDatabase,
    block: suspend () -> Unit,
) {
    stopKoin()
    startKoin {
        modules(
            module {
                single { database }
            }
        )
    }
    try {
        block()
    } finally {
        stopKoin()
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
