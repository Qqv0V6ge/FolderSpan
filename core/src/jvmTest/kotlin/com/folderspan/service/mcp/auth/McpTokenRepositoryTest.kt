package com.folderspan.service.mcp.auth

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.db.QueryResult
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
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.utils.DatabaseReady
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpTokenRepositoryTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val database = createDatabase(driver)
    private var now = 1_000L
    private var randomCounter = 1
    private val repository = McpTokenRepository(
        database = database,
        driver = driver,
        nowMillis = { now++ },
        randomBytes = { size -> ByteArray(size) { randomCounter++.toByte() } },
    )

    @AfterTest
    fun closeDriver() {
        driver.close()
    }

    @Test
    fun createAuthenticateAndRotateNeverPersistTheSecret() = runTest {
        val created = repository.create(
            name = "Automation",
            scopes = setOf(McpTokenScope.FilesRead, McpTokenScope.BookmarksRead),
        )
        val parsed = assertNotNull(parseMcpToken(created.token))
        val stored = assertNotNull(database.mcpTokenQueries.selectByLookupId(parsed.lookupId).executeAsOneOrNull())

        assertEquals("Automation", stored.name)
        assertEquals(64, stored.secretHash.length)
        assertFalse(created.token.contains(stored.secretHash))
        assertNotEquals(parsed.secretBytes.joinToString(), stored.secretHash)

        val principal = assertNotNull(repository.authenticate(created.token))
        assertEquals(setOf(McpTokenScope.BookmarksRead, McpTokenScope.FilesRead), principal.scopes)
        assertNotNull(repository.get(parsed.lookupId)?.lastUsedAt)
        assertNull(repository.authenticate(created.token.dropLast(1) + "0"))

        val rotated = assertNotNull(repository.rotate(parsed.lookupId))
        assertNotEquals(created.token, rotated.token)
        assertNull(repository.authenticate(created.token))
        assertNotNull(repository.authenticate(rotated.token))
    }

    @Test
    fun metadataScopesDisableAndDeleteFollowCrudContract() = runTest {
        val created = repository.create("Initial", setOf(McpTokenScope.FilesRead))
        val lookupId = created.record.lookupId

        assertTrue(repository.rename(lookupId, "Renamed"))
        assertTrue(repository.setScopes(lookupId, setOf(McpTokenScope.FilesWrite, McpTokenScope.FilesShare)))
        assertEquals("Renamed", repository.get(lookupId)?.name)
        assertEquals(
            setOf(McpTokenScope.FilesWrite, McpTokenScope.FilesShare),
            repository.get(lookupId)?.scopes,
        )

        assertTrue(repository.setEnabled(lookupId, false))
        assertNull(repository.authenticate(created.token))
        assertTrue(repository.setEnabled(lookupId, true))
        assertNotNull(repository.authenticate(created.token))

        assertTrue(repository.delete(lookupId))
        assertNull(repository.get(lookupId))
        assertFalse(repository.delete(lookupId))
    }

    @Test
    fun legacySchemaMigrationPreservesOnlyStoredGrantsAndCanBeRepeated() = runTest {
        val old = repository.create("Legacy", McpActions.legacyScopes)
        val id = old.record.lookupId
        driver.execute(null, "DROP TABLE McpTokenPolicy", 0)
        FolderSpanDatabase.Schema.migrate(driver, 3L, FolderSpanDatabase.Schema.version)
        val first = assertNotNull(repository.authenticate(old.token))
        assertTrue(first.policy.legacy)
        assertEquals(17, first.scopes.size)
        assertFalse(McpTokenScope.CapabilitiesRead in first.scopes)
        assertEquals(0L, first.generation)

        val next = McpAccessPolicy(listOf(McpAccessRule("devices.list", "phone-id", McpAccessDecision.Allow)))
        assertTrue(repository.update(id, "New", setOf(McpTokenScope.DevicesRead), next, first.generation))
        FolderSpanDatabase.Schema.migrate(driver, 3L, FolderSpanDatabase.Schema.version)
        assertEquals(next, assertNotNull(repository.get(id)).policy)
        assertNull(repository.current(id, first.generation))
        assertFalse(repository.update(id, "Old", first.scopes, first.policy, first.generation))
        assertEquals("New", assertNotNull(repository.get(id)).name)
    }

    @Test
    fun previewGenerationSurvivesThePolicyAndAttachmentMigration() = runTest {
        val old = repository.create("Preview", McpActions.legacyScopes)
        val id = old.record.lookupId
        driver.execute(null, "DROP TABLE McpTokenPolicy", 0)
        driver.execute(null, "DROP VIEW IF EXISTS DeviceTimeline", 0)
        driver.execute(null, "DROP TABLE DeviceConversationAttachment", 0)
        driver.execute(null, "DROP TABLE McpOperationLog", 0)
        driver.execute(null, "DROP TABLE McpOperation", 0)
        driver.execute(null, "CREATE TABLE IF NOT EXISTS McpTokenGeneration (tokenLookupId TEXT PRIMARY KEY, generation INTEGER, lastInvalidation INTEGER)", 0)
        driver.execute(null, "INSERT INTO McpTokenGeneration VALUES (?, 7, 7)", 1) { bindString(0, id) }

        repeat(2) { FolderSpanDatabase.Schema.migrate(driver, 5L, FolderSpanDatabase.Schema.version) }

        val principal = assertNotNull(repository.authenticate(old.token))
        assertEquals(7L, principal.generation)
        assertNull(repository.current(id, 6L))
        assertEquals(McpActions.legacyScopes, principal.scopes)
        for (table in listOf("DeviceConversationAttachment", "McpOperation", "McpOperationLog")) {
            assertEquals(0L, driver.executeQuery(null, "SELECT COUNT(*) FROM $table", { cursor ->
                cursor.next()
                QueryResult.Value(cursor.getLong(0))
            }, 0).value)
        }
    }

    @Test
    fun guardedStorageNeverGrantsLegacyToolsAcrossMigrationRotationOrEnablement() = runTest {
        val policy = McpAccessPolicy(listOf(McpAccessRule("devices.list", "phone", McpAccessDecision.Allow)))
        val scopes = setOf(McpTokenScope.DevicesRead)
        val limited = repository.create("Restricted", scopes, policy)
        val original = repository.create("Original", scopes)

        fun legacyAccess(token: String): Pair<Boolean, Set<McpTokenScope>> {
            val parsed = assertNotNull(parseMcpToken(token))
            val stored = assertNotNull(database.mcpTokenQueries.selectByLookupId(parsed.lookupId).executeAsOneOrNull())
            // Match the old authenticator and reader, without calling the upgraded repository.
            val valid = stored.enabled && constantTimeTokenHashEquals(stored.secretHash, hashMcpTokenSecret(parsed.secretBytes))
            val visible = database.mcpTokenScopeQueries.selectByToken(parsed.lookupId).executeAsList()
                .mapNotNull(McpTokenScope::fromValue).filter { it in McpActions.legacyScopes }.toSet()
            return valid to visible
        }

        assertEquals(true to scopes, legacyAccess(original.token))
        assertEquals(false to emptySet<McpTokenScope>(), legacyAccess(limited.token))
        assertEquals(policy, assertNotNull(repository.authenticate(limited.token)).policy)
        val id = original.record.lookupId
        // Migrating the policy alone must also protect the unchanged legacy scope.
        assertTrue(repository.update(id, "Converted", scopes, policy, original.record.generation))
        assertEquals(false to emptySet<McpTokenScope>(), legacyAccess(original.token))
        assertEquals(policy, assertNotNull(repository.authenticate(original.token)).policy)
        assertTrue(repository.setEnabled(id, false))
        assertNull(repository.authenticate(original.token))
        assertTrue(repository.setEnabled(id, true))
        val rotated = assertNotNull(repository.rotate(id))
        assertNull(repository.authenticate(original.token))
        assertEquals(false to emptySet<McpTokenScope>(), legacyAccess(rotated.token))
        assertTrue(repository.setScopes(id, scopes + McpTokenScope.FilesWrite))
        assertEquals(false to emptySet<McpTokenScope>(), legacyAccess(rotated.token))
        assertEquals(policy, assertNotNull(repository.authenticate(rotated.token)).policy)
    }

    @Test
    fun earlyPreviewStorageIsProtectedIdempotentlyWithoutResettingGenerationOrLastUse() = runTest {
        val token = repository.create("Preview", setOf(McpTokenScope.DevicesRead))
        val id = token.record.lookupId
        assertNotNull(repository.authenticate(token.token))
        val previous = assertNotNull(repository.get(id))
        val policy = McpAccessPolicy(listOf(McpAccessRule("devices.list", "phone", McpAccessDecision.Allow)))
        database.mcpTokenPolicyQueries.save(id, 8L, kotlinx.serialization.json.Json.encodeToString(McpAccessPolicy.serializer(), policy))
        repeat(2) {
            val reopened = McpTokenRepository(database, driver)
            val protected = assertNotNull(reopened.get(id))
            assertEquals(previous.lastUsedAt, protected.lastUsedAt)
            assertEquals(8L, protected.generation)
            assertEquals(previous.scopes, protected.scopes)
            val raw = assertNotNull(database.mcpTokenQueries.selectByLookupId(id).executeAsOneOrNull())
            assertTrue(raw.secretHash.startsWith("mcp1:"))
            assertEquals(listOf("mcp1:devices.read"), database.mcpTokenScopeQueries.selectByToken(id).executeAsList())
        }
        assertEquals(policy, assertNotNull(repository.authenticate(token.token)).policy)
        // Losing the side table and running the old-data migration must not undo a restriction.
        database.mcpTokenPolicyQueries.deleteByToken(id)
        FolderSpanDatabase.Schema.migrate(driver, 3L, FolderSpanDatabase.Schema.version)
        assertNull(McpTokenRepository(database, driver).authenticate(token.token))
    }

    @Test
    fun policyExpiryRotationAndRevocationInvalidatePriorGenerations() = runTest {
        val expiry = now + 1000L
        val policy = McpAccessPolicy(listOf(McpAccessRule("device.connect", "phone", McpAccessDecision.Ask)), expiry)
        val token = repository.create("Phone", setOf(McpTokenScope.DevicesConnect), policy)
        val id = token.record.lookupId
        val revision = repository.policyRevision.value
        val original = assertNotNull(repository.authenticate(token.token))
        assertEquals(revision, repository.policyRevision.value)
        val rotated = assertNotNull(repository.rotate(id))
        assertEquals(revision + 1, repository.policyRevision.value)
        assertEquals(policy, rotated.record.policy)
        assertNull(repository.authenticate(token.token))
        assertNull(repository.current(id, original.generation))
        assertNotNull(repository.current(id, rotated.record.generation))
        assertTrue(repository.setEnabled(id, false))
        assertNull(repository.authenticate(rotated.token))
        assertTrue(repository.setEnabled(id, true))
        assertNull(repository.current(id, rotated.record.generation))
        val active = assertNotNull(repository.authenticate(rotated.token))
        now = expiry
        assertNull(repository.authenticate(rotated.token))
        assertNull(repository.current(id, active.generation))
        assertTrue(repository.delete(id))
        assertNull(database.mcpTokenPolicyQueries.selectByToken(id).executeAsOneOrNull())
        assertEquals(revision + 4, repository.policyRevision.value)
    }

    @Test
    fun invalidPolicyCannotFallBackToUnrestrictedOrCommitPartialEdits() = runTest {
        val scopes = setOf(McpTokenScope.FilesRead)
        val token = repository.create("Limited", scopes, McpAccessPolicy())
        val id = token.record.lookupId
        assertFailsWith<IllegalArgumentException> {
            repository.update(id, "Escalated", McpActions.legacyScopes, McpAccessPolicy(legacy = true), token.record.generation)
        }
        assertEquals(token.record, repository.get(id))
        driver.execute(null, "CREATE TRIGGER failSave BEFORE INSERT ON McpTokenPolicy BEGIN SELECT RAISE(ABORT, 'test'); END", 0)
        assertFailsWith<java.sql.SQLException> {
            repository.update(id, "Changed", setOf(McpTokenScope.FilesWrite), McpAccessPolicy(), token.record.generation)
        }
        assertEquals(token.record, repository.get(id))
        driver.execute(null, "DROP TRIGGER failSave", 0)
        database.mcpTokenPolicyQueries.save(id, 2, "{broken")
        assertNull(repository.authenticate(token.token))
        assertNull(repository.current(id, 2))
        database.mcpTokenPolicyQueries.deleteByToken(id)
        assertNull(repository.authenticate(token.token))
        assertTrue(repository.delete(id))
    }
}

private fun createDatabase(driver: JdbcSqliteDriver): FolderSpanDatabase {
    FolderSpanDatabase.Schema.create(driver)
    DatabaseReady.markReady()
    val fileProtocolAdapter = enumAdapter<FileProtocol>()
    return FolderSpanDatabase(
        driver = driver,
        DeviceAdapter = Device.Adapter(typeAdapter = enumAdapter<DeviceType>()),
        DeviceConnectAdapter = DeviceConnect.Adapter(
            connectionTypeAdapter = enumAdapter<DeviceConnectType>(),
            categoryAdapter = enumAdapter<DeviceCategory>(),
        ),
        FileBookmarkAdapter = FileBookmark.Adapter(
            typeAdapter = enumAdapter<DrawerBookmarkType>(),
            protocolAdapter = fileProtocolAdapter,
        ),
        FileFavoriteAdapter = FileFavorite.Adapter(protocolAdapter = fileProtocolAdapter),
        FileRecentAdapter = FileRecent.Adapter(protocolAdapter = fileProtocolAdapter),
        FileFilterAdapter = FileFilter.Adapter(
            typeAdapter = enumAdapter<FileFilterType>(),
            extensionsAdapter = stringListAdapter,
        ),
        DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(
            connectionTypeAdapter = enumAdapter<DeviceConnectType>(),
        ),
        FilePathPreferenceAdapter = FilePathPreference.Adapter(
            protocolAdapter = fileProtocolAdapter,
            sortAdapter = enumAdapter<FileFilterSort>(),
            ignoreFilesAdapter = stringListAdapter,
        ),
    )
}

private inline fun <reified T : Enum<T>> enumAdapter() = object : ColumnAdapter<T, String> {
    override fun decode(databaseValue: String): T = enumValueOf(databaseValue)
    override fun encode(value: T): String = value.name
}

private val stringListAdapter = object : ColumnAdapter<List<String>, String> {
    override fun decode(databaseValue: String): List<String> =
        databaseValue.takeIf(String::isNotEmpty)?.split(',') ?: emptyList()

    override fun encode(value: List<String>): String = value.joinToString(",")
}
