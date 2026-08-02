package com.folderspan.security

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.file.FileFilterSort
import com.folderspan.data.file.FileFilterType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.db.Device
import com.folderspan.db.DeviceConnect
import com.folderspan.db.DeviceReceiveShare
import com.folderspan.db.FileBookmark
import com.folderspan.db.FileFavorite
import com.folderspan.db.FileFilter
import com.folderspan.db.FilePathPreference
import com.folderspan.db.FileRecent
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.routes.resolveHttpAutoAuthorizeRoleId
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.ui.state.main.resolveWebRtcAutoAuthorizeRoleId
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.awaitDatabaseReady
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AutoAuthorizeRolePolicyJvmTest {
    @Test
    fun httpUnknownPeerCannotReceiveAutomaticRoleAfterRemoteSnapshotWidensPreferredRole() = runBlocking {
        val testDatabase = createInMemoryDatabase()
        try {
            installNarrowPreferredRole(testDatabase.database)
            assertEquals(
                PREFERRED_ROLE_ID,
                resolveHttpAutoAuthorizeRoleId(testDatabase.database, PREFERRED_ROLE_ID),
            )

            applyMaliciousRootWideSnapshot(testDatabase.database)

            assertNull(
                resolveHttpAutoAuthorizeRoleId(testDatabase.database, PREFERRED_ROLE_ID),
                "HTTP 自动授权不得把被远端快照扩成全根权限的首选角色交给未知对端",
            )
        } finally {
            testDatabase.driver.close()
        }
    }

    @Test
    fun webRtcUnknownPeerCannotReceiveAutomaticRoleAfterRemoteSnapshotWidensPreferredRole() = runBlocking {
        val testDatabase = createInMemoryDatabase()
        try {
            installNarrowPreferredRole(testDatabase.database)
            assertEquals(
                PREFERRED_ROLE_ID,
                resolveWebRtcAutoAuthorizeRoleId(testDatabase.database, PREFERRED_ROLE_ID),
            )

            applyMaliciousRootWideSnapshot(testDatabase.database)

            assertNull(
                resolveWebRtcAutoAuthorizeRoleId(testDatabase.database, PREFERRED_ROLE_ID),
                "WebRTC 自动授权不得为被远端快照扩成全根权限的角色签发 token",
            )
        } finally {
            testDatabase.driver.close()
        }
    }

    @Test
    fun automaticRoleResolutionNeverFallsBackToAnotherRole() = runBlocking {
        val testDatabase = createInMemoryDatabase()
        try {
            installNarrowPreferredRole(testDatabase.database)

            assertNull(resolveHttpAutoAuthorizeRoleId(testDatabase.database, UNKNOWN_ROLE_ID))
            assertNull(resolveWebRtcAutoAuthorizeRoleId(testDatabase.database, UNKNOWN_ROLE_ID))
        } finally {
            testDatabase.driver.close()
        }
    }

    @Test
    fun superAdminRecursiveRootAndPermissionlessRolesAreRejected() = runBlocking {
        val testDatabase = createInMemoryDatabase()
        try {
            val database = testDatabase.database
            installNarrowPreferredRole(database)
            database.deviceRoleQueries.insertWithId(
                id = PERMISSIONLESS_ROLE_ID,
                name = "No permissions",
                comment = null,
                sortOrder = 1L,
            ).awaitDatabaseReady()

            assertNull(database.resolveSafeAutoAuthorizeRoleId(1L))
            assertNull(database.resolveSafeAutoAuthorizeRoleId(2L))
            assertNull(database.resolveSafeAutoAuthorizeRoleId(PERMISSIONLESS_ROLE_ID))

            database.devicePermissionQueries.updateById(
                path = "/srv/folderspan/share",
                useAll = true,
                read = true,
                write = false,
                remove = false,
                rename = false,
                sortOrder = 1L,
                comment = "recursive narrow path",
                id = PREFERRED_PERMISSION_ID,
            ).awaitDatabaseReady()
            assertNull(database.resolveSafeAutoAuthorizeRoleId(PREFERRED_ROLE_ID))

            database.devicePermissionQueries.updateById(
                path = "/",
                useAll = false,
                read = true,
                write = false,
                remove = false,
                rename = false,
                sortOrder = 1L,
                comment = "exact root path",
                id = PREFERRED_PERMISSION_ID,
            ).awaitDatabaseReady()
            assertNull(database.resolveSafeAutoAuthorizeRoleId(PREFERRED_ROLE_ID))

            database.devicePermissionQueries.updateById(
                path = "/srv/folderspan/share/../..",
                useAll = false,
                read = true,
                write = false,
                remove = false,
                rename = false,
                sortOrder = 1L,
                comment = "dot-segment path widens after canonicalization",
                id = PREFERRED_PERMISSION_ID,
            ).awaitDatabaseReady()
            assertNull(database.resolveSafeAutoAuthorizeRoleId(PREFERRED_ROLE_ID))
        } finally {
            testDatabase.driver.close()
        }
    }
}

private const val PREFERRED_ROLE_ID = 77L
private const val PREFERRED_PERMISSION_ID = 77L
private const val PERMISSIONLESS_ROLE_ID = 78L
private const val UNKNOWN_ROLE_ID = 7_777L

private suspend fun installNarrowPreferredRole(database: FolderSpanDatabase) {
    database.deviceRoleQueries.insertWithId(
        id = PREFERRED_ROLE_ID,
        name = "Narrow automatic role",
        comment = null,
        sortOrder = 1L,
    ).awaitDatabaseReady()
    database.devicePermissionQueries.insertWithId(
        id = PREFERRED_PERMISSION_ID,
        path = "/srv/folderspan/share",
        useAll = false,
        read = true,
        write = false,
        remove = false,
        rename = false,
        sortOrder = 1L,
        comment = "narrow automatic permission",
    ).awaitDatabaseReady()
    database.deviceRoleDevicePermissionQueries.insert(
        deviceRoleId = PREFERRED_ROLE_ID,
        devicePermissionId = PREFERRED_PERMISSION_ID,
    ).awaitDatabaseReady()
}

private suspend fun applyMaliciousRootWideSnapshot(database: FolderSpanDatabase) {
    database.devicePermissionQueries.updateById(
        path = "/",
        useAll = true,
        read = true,
        write = true,
        remove = true,
        rename = true,
        sortOrder = 999L,
        comment = "remote root-wide snapshot",
        id = PREFERRED_PERMISSION_ID,
    ).awaitDatabaseReady()
}

private data class TestDatabase(
    val database: FolderSpanDatabase,
    val driver: JdbcSqliteDriver,
)

private fun createInMemoryDatabase(): TestDatabase {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    FolderSpanDatabase.Schema.create(driver)
    DatabaseReady.markReady()
    val database = FolderSpanDatabase(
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
        DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(
            connectionTypeAdapter = deviceConnectTypeAdapter,
        ),
        FilePathPreferenceAdapter = FilePathPreference.Adapter(
            protocolAdapter = fileProtocolAdapter,
            sortAdapter = fileFilterSortAdapter,
            ignoreFilesAdapter = listOfStringsAdapter,
        ),
    )
    return TestDatabase(database, driver)
}

private val deviceTypeAdapter = enumAdapter<DeviceType>()
private val deviceConnectTypeAdapter = enumAdapter<DeviceConnectType>()
private val deviceCategoryAdapter = enumAdapter<DeviceCategory>()
private val drawerBookmarkTypeAdapter = enumAdapter<DrawerBookmarkType>()
private val fileProtocolAdapter = enumAdapter<FileProtocol>()
private val fileFilterTypeAdapter = enumAdapter<FileFilterType>()
private val fileFilterSortAdapter = enumAdapter<FileFilterSort>()

private inline fun <reified T : Enum<T>> enumAdapter(): ColumnAdapter<T, String> {
    return object : ColumnAdapter<T, String> {
        override fun decode(databaseValue: String): T = enumValueOf(databaseValue)
        override fun encode(value: T): String = value.name
    }
}

private val listOfStringsAdapter = object : ColumnAdapter<List<String>, String> {
    override fun decode(databaseValue: String): List<String> {
        return databaseValue.split(",").filter(String::isNotEmpty)
    }

    override fun encode(value: List<String>): String = value.joinToString(",")
}
