package app.filemanager.pro.domain.usecase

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
import app.filemanager.pro.domain.model.SyncBookmarkSnapshotItem
import app.filemanager.pro.domain.model.SyncFavoriteSnapshotItem
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.SyncConflictPolicy
import app.filemanager.ui.state.main.SyncRunStatus
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.utils.DatabaseReady
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class DefaultSyncSnapshotsTest {
    @Test
    fun replaceBookmarksRewritesLocalBookmarkSnapshot() = runTest {
        val database = createInMemoryDatabase()
        withTestKoin(database) {
            val snapshots = DefaultSyncSnapshots()

            snapshots.replaceBookmarks(
                listOf(
                    SyncBookmarkSnapshotItem(
                        name = "图片",
                        type = DrawerBookmarkType.Image,
                        path = "/pictures",
                        icon = null,
                        sort = 1L,
                    ),
                    SyncBookmarkSnapshotItem(
                        name = "下载",
                        type = DrawerBookmarkType.Download,
                        path = "/downloads",
                        icon = null,
                        sort = 2L,
                    ),
                ),
            )

            assertEquals(
                listOf("/pictures", "/downloads"),
                snapshots.readBookmarks().map { item -> item.path },
            )
        }
    }

    @Test
    fun replaceFavoritesRewritesLocalFavoriteSnapshotAndSkipsShareProtocol() = runTest {
        val database = createInMemoryDatabase()
        withTestKoin(database) {
            database.fileFavoriteQueries.insert(
                name = "已有分享",
                isDirectory = false,
                isFixed = false,
                path = "/share/existing.txt",
                mineType = "text/plain",
                size = 2L,
                createdDate = 1L,
                updatedDate = 2L,
                protocol = FileProtocol.Share,
                protocolId = "share-existing",
            )
            val snapshots = DefaultSyncSnapshots()

            snapshots.replaceFavorites(
                listOf(
                    SyncFavoriteSnapshotItem(
                        name = "文档",
                        isDirectory = false,
                        isFixed = false,
                        path = "/docs/a.txt",
                        mineType = "text/plain",
                        size = 12L,
                        createdDate = 1L,
                        updatedDate = 2L,
                        protocol = FileProtocol.Local,
                        protocolId = null,
                    ),
                    SyncFavoriteSnapshotItem(
                        name = "分享文件",
                        isDirectory = false,
                        isFixed = false,
                        path = "/share/a.txt",
                        mineType = "text/plain",
                        size = 1L,
                        createdDate = 1L,
                        updatedDate = 2L,
                        protocol = FileProtocol.Share,
                        protocolId = "share-1",
                    ),
                ),
            )

            assertEquals(
                listOf("/docs/a.txt"),
                snapshots.readFavorites().map { item -> item.path },
            )
            assertEquals(
                listOf("/docs/a.txt", "/share/existing.txt"),
                database.fileFavoriteQueries.selectAll().executeAsList().map { item -> item.path }.sorted(),
            )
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
            },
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
        DeviceAdapter = Device.Adapter(typeAdapter = deviceTypeAdapter),
        DeviceConnectAdapter = DeviceConnect.Adapter(
            connectionTypeAdapter = deviceConnectTypeAdapter,
            categoryAdapter = deviceCategoryAdapter,
        ),
        FileBookmarkAdapter = FileBookmark.Adapter(typeAdapter = drawerBookmarkTypeAdapter),
        FileFavoriteAdapter = FileFavorite.Adapter(protocolAdapter = fileProtocolAdapter),
        FileRecentAdapter = FileRecent.Adapter(protocolAdapter = fileProtocolAdapter),
        FileFilterAdapter = FileFilter.Adapter(
            typeAdapter = fileFilterTypeAdapter,
            extensionsAdapter = listOfStringsAdapter,
        ),
        DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(connectionTypeAdapter = deviceConnectTypeAdapter),
        FilePathPreferenceAdapter = FilePathPreference.Adapter(
            protocolAdapter = fileProtocolAdapter,
            sortAdapter = fileFilterSortAdapter,
            ignoreFilesAdapter = listOfStringsAdapter,
        ),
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
