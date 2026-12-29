package com.folderspan.service.mcp.auth

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.db.SqlDriver
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.db.McpToken
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.awaitDatabaseReady
import com.folderspan.utils.executeAsListAwait
import com.folderspan.utils.executeAsOneOrNullAwait
import korlibs.crypto.SecureRandom
import korlibs.crypto.sha256
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val TOKEN_PREFIX = "fmcp"
private const val LOOKUP_ID_BYTES = 8
private const val TOKEN_SECRET_BYTES = 32

enum class McpTokenScope(val value: String) {
    BookmarksRead("bookmarks.read"),
    BookmarksWrite("bookmarks.write"),
    FavoritesRead("favorites.read"),
    FavoritesWrite("favorites.write"),
    RecentsRead("recents.read"),
    RecentsWrite("recents.write"),
    TasksRead("tasks.read"),
    TasksControl("tasks.control"),
    DevicesRead("devices.read"),
    DevicesConnect("devices.connect"),
    NetworksRead("networks.read"),
    NetworksConnect("networks.connect"),
    SyncRead("sync.read"),
    SyncRun("sync.run"),
    FilesRead("files.read"),
    FilesWrite("files.write"),
    FilesShare("files.share"),
    CapabilitiesRead("capabilities.read"),
    OperationsRead("operations.read"),
    FilesSearch("files.search"),
    FilesAnalyze("files.analyze"),
    SettingsRead("settings.read"),
    SettingsWrite("settings.write"),
    FilesBatch("files.batch"),
    TasksFailures("tasks.failures"),
    TasksRetry("tasks.retry"),
    ServicesRead("services.read"),
    ServicesControl("services.control"),
    FilesArchive("files.archive"),
    SyncDetails("sync.details"),
    SyncManage("sync.manage"),
    SyncPreview("sync.preview"),
    SyncHistory("sync.history"),
    SyncRetry("sync.retry"),
    DevicesDetails("devices.details"),
    DevicesDisconnect("devices.disconnect"),
    DevicesRoles("devices.roles"),
    DevicesPermissions("devices.permissions"),
    DevicesMessage("devices.message"),
    NetworksDetails("networks.details"),
    NetworksManage("networks.manage"),
    NetworksTest("networks.test"),
    DownloadsRead("downloads.read"),
    DownloadsCreate("downloads.create"),
    DownloadsControl("downloads.control"),
    SharesRead("shares.read"),
    SharesManage("shares.manage"),
    SharesHistory("shares.history"),
    PluginsRead("plugins.read"),
    PluginsLogs("plugins.logs"),
    PluginsManage("plugins.manage"),
    PluginsPermissions("plugins.permissions"),
    PluginsInvoke("plugins.invoke"),
    AccountRead("account.read"),
    AccountDevicesRead("account.devices.read"),
    AccountDevicesManage("account.devices.manage"),
    MaintenanceInspect("maintenance.inspect"),
    MaintenanceCleanup("maintenance.cleanup");

    companion object {
        fun fromValue(value: String): McpTokenScope? = entries.firstOrNull { scope -> scope.value == value }
    }
}

data class McpTokenRecord(
    val lookupId: String,
    val name: String,
    val enabled: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val lastUsedAt: Long?,
    val scopes: Set<McpTokenScope>,
    val policy: McpAccessPolicy = McpAccessPolicy(legacy = true),
    val generation: Long = 0L,
)

/** Full token is deliberately returned only from create/rotate operations. */
data class McpOneTimeTokenSecret(
    val token: String,
    val record: McpTokenRecord,
)

data class McpTokenPrincipal(
    val lookupId: String,
    val name: String,
    val scopes: Set<McpTokenScope>,
    val policy: McpAccessPolicy = McpAccessPolicy(legacy = true),
    val generation: Long = 0L,
)

class ParsedMcpToken internal constructor(
    val lookupId: String,
    internal val secretBytes: ByteArray,
)

fun parseMcpToken(token: String): ParsedMcpToken? {
    val parts = token.split('_')
    if (parts.size != 3 || parts[0] != TOKEN_PREFIX) return null
    if (parts[1].length != LOOKUP_ID_BYTES * 2 || parts[2].length != TOKEN_SECRET_BYTES * 2) return null
    val lookupId = parts[1].lowercase()
    val secret = parts[2].hexToByteArrayOrNull() ?: return null
    if (lookupId.hexToByteArrayOrNull()?.size != LOOKUP_ID_BYTES) return null
    return ParsedMcpToken(lookupId = lookupId, secretBytes = secret)
}

internal fun hashMcpTokenSecret(secret: ByteArray): String = secret.sha256().hexLower

internal fun constantTimeTokenHashEquals(expected: String, actual: String): Boolean {
    val expectedBytes = expected.encodeToByteArray()
    val actualBytes = actual.encodeToByteArray()
    var difference = expectedBytes.size xor actualBytes.size
    val length = maxOf(expectedBytes.size, actualBytes.size)
    for (index in 0 until length) {
        val expectedByte = expectedBytes.getOrElse(index) { 0 }
        val actualByte = actualBytes.getOrElse(index) { 0 }
        difference = difference or (expectedByte.toInt() xor actualByte.toInt())
    }
    return difference == 0
}

// Older clients compare the bare SHA-256 hex string and only recognize exact scope names.
// Mark both fields so neither an old authenticator nor an old scope reader can grant access.
private const val DELEGATED_TOKEN_PREFIX = "mcp1:"
private val McpAccessPolicy.needsDelegation: Boolean get() = !legacy || expiresAt != null
private fun McpAccessPolicy.encodeStoredValue(value: String): String =
    if (needsDelegation) DELEGATED_TOKEN_PREFIX + value else value

class McpTokenRepository(
    private val database: FolderSpanDatabase,
    driver: SqlDriver,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val randomBytes: (Int) -> ByteArray = { size -> ByteArray(size).also(SecureRandom::nextBytes) },
) {
    private val transactions = object : SuspendingTransacterImpl(driver) {}
    private val mutex = Mutex()
    private val revision = MutableStateFlow(0L)
    private var policyChanged = false
    private var checkedStorage = false
    val policyRevision: StateFlow<Long> = revision.asStateFlow()

    private suspend fun <T> atomic(block: suspend () -> T): T = mutex.withLock {
        DatabaseReady.await()
        policyChanged = false
        val result = transactions.transactionWithResult {
            if (!checkedStorage) protectPreviewTokens()
            block()
        }
        checkedStorage = true
        if (policyChanged) revision.value++
        result
    }

    // Early v2.1 preview databases may already have a policy but still contain v2.0 fields.
    private suspend fun protectPreviewTokens() {
        for (token in database.mcpTokenQueries.selectAll().executeAsListAwait()) {
            if (token.secretHash.startsWith(DELEGATED_TOKEN_PREFIX)) continue
            val row = database.mcpTokenPolicyQueries.selectByToken(token.lookupId).executeAsOneOrNullAwait() ?: continue
            val policy = try {
                Json.decodeFromString<McpAccessPolicy>(row.policyJson)
            } catch (_: IllegalArgumentException) {
                // Invalid policy metadata must remain unusable in older clients too.
                McpAccessPolicy()
            }
            if (policy.needsDelegation) changeEncoding(token, policy)
        }
    }

    private suspend fun changeEncoding(token: McpToken, policy: McpAccessPolicy) {
        val hash = token.secretHash.removePrefix(DELEGATED_TOKEN_PREFIX)
        database.mcpTokenQueries.updateHashEncoding(policy.encodeStoredValue(hash), token.lookupId).awaitDatabaseReady()
        val rawScopes = database.mcpTokenScopeQueries.selectByToken(token.lookupId).executeAsListAwait()
        database.mcpTokenScopeQueries.deleteByToken(token.lookupId).awaitDatabaseReady()
        for (scope in rawScopes) {
            val formatted = policy.encodeStoredValue(scope.removePrefix(DELEGATED_TOKEN_PREFIX))
            database.mcpTokenScopeQueries.insert(token.lookupId, formatted).awaitDatabaseReady()
        }
    }

    suspend fun create(
        name: String,
        scopes: Set<McpTokenScope>,
        policy: McpAccessPolicy = McpAccessPolicy(legacy = scopes.all { it in McpActions.legacyScopes }),
    ): McpOneTimeTokenSecret = atomic {
        require(name.isNotBlank()) { "Token name must not be blank" }
        require(scopes.isNotEmpty()) { "At least one scope is required" }
        require(policy.validFor(scopes)) { "Invalid delegation" }
        val generated = generateUniqueToken()
        val now = nowMillis()
        database.mcpTokenQueries.insert(
            lookupId = generated.lookupId,
            secretHash = policy.encodeStoredValue(hashMcpTokenSecret(generated.secretBytes)),
            name = name.trim(),
            enabled = true,
            createdAt = now,
            updatedAt = now,
            lastUsedAt = null,
        ).awaitDatabaseReady()
        replaceScopes(generated.lookupId, scopes, policy)
        savePolicy(generated.lookupId, 1L, policy)
        McpOneTimeTokenSecret(generated.fullToken, requireNotNull(record(generated.lookupId)))
    }

    suspend fun rotate(lookupId: String): McpOneTimeTokenSecret? = atomic {
        val current = record(lookupId) ?: return@atomic null
        val secret = randomBytes(TOKEN_SECRET_BYTES).requireSize(TOKEN_SECRET_BYTES)
        val now = nowMillis()
        database.mcpTokenQueries.updateSecret(
            secretHash = current.policy.encodeStoredValue(hashMcpTokenSecret(secret)),
            updatedAt = now,
            lookupId = lookupId,
        ).awaitDatabaseReady()
        savePolicy(lookupId, current.generation + 1L, current.policy)
        McpOneTimeTokenSecret(
            token = "${TOKEN_PREFIX}_${lookupId}_${secret.hexLowercase()}",
            record = current.copy(updatedAt = now, lastUsedAt = null, generation = current.generation + 1L),
        )
    }

    suspend fun authenticate(token: String): McpTokenPrincipal? {
        val parsed = parseMcpToken(token) ?: return null
        val actualHash = hashMcpTokenSecret(parsed.secretBytes)
        return atomic {
            val stored = database.mcpTokenQueries.selectByLookupId(parsed.lookupId).executeAsOneOrNullAwait()
                ?: return@atomic null
            if (!stored.enabled || !constantTimeTokenHashEquals(
                    stored.secretHash.removePrefix(DELEGATED_TOKEN_PREFIX), actualHash,
                )
            ) return@atomic null
            val now = nowMillis()
            val principal = stored.toRecord()?.principal(now) ?: return@atomic null
            database.mcpTokenQueries.updateLastUsed(now, parsed.lookupId).awaitDatabaseReady()
            principal
        }
    }

    // SSE can follow policy edits, but must stop if the credential itself changes.
    internal suspend fun streamCaller(caller: McpTokenPrincipal): suspend () -> McpTokenPrincipal? {
        val credential = atomic {
            val row = database.mcpTokenQueries.selectByLookupId(caller.lookupId).executeAsOneOrNullAwait()
            row?.takeIf { it.toRecord()?.generation == caller.generation }?.secretHash?.removePrefix(DELEGATED_TOKEN_PREFIX)
        }
        return {
            atomic {
                val row = database.mcpTokenQueries.selectByLookupId(caller.lookupId).executeAsOneOrNullAwait()
                if (credential == null || row == null ||
                    !constantTimeTokenHashEquals(credential, row.secretHash.removePrefix(DELEGATED_TOKEN_PREFIX))) null
                else row.toRecord()?.principal(nowMillis())
            }
        }
    }

    suspend fun current(lookupId: String, generation: Long): McpTokenPrincipal? = atomic {
        record(lookupId)?.takeIf { it.generation == generation }?.principal(nowMillis())
    }

    suspend fun list(): List<McpTokenRecord> = atomic {
        database.mcpTokenQueries.selectAll().executeAsListAwait().mapNotNull { it.toRecord() }
    }

    suspend fun get(lookupId: String): McpTokenRecord? = atomic { record(lookupId) }

    private suspend fun record(lookupId: String): McpTokenRecord? =
        database.mcpTokenQueries.selectByLookupId(lookupId).executeAsOneOrNullAwait()?.toRecord()

    suspend fun rename(lookupId: String, name: String): Boolean = atomic {
        if (record(lookupId) == null) return@atomic false
        require(name.isNotBlank()) { "Token name must not be blank" }
        database.mcpTokenQueries.updateName(name.trim(), nowMillis(), lookupId).awaitDatabaseReady()
        true
    }

    suspend fun setEnabled(lookupId: String, enabled: Boolean): Boolean = atomic {
        val current = record(lookupId) ?: return@atomic false
        if (current.enabled != enabled) {
            database.mcpTokenQueries.updateEnabled(enabled, nowMillis(), lookupId).awaitDatabaseReady()
            savePolicy(lookupId, current.generation + 1L, current.policy)
        }
        true
    }

    suspend fun setScopes(lookupId: String, scopes: Set<McpTokenScope>): Boolean = atomic {
        val current = record(lookupId) ?: return@atomic false
        updateRecord(current, current.name, scopes, current.policy)
        true
    }

    suspend fun update(
        lookupId: String,
        name: String,
        scopes: Set<McpTokenScope>,
        policy: McpAccessPolicy,
        expectedGeneration: Long,
    ): Boolean = atomic {
        val current = record(lookupId) ?: return@atomic false
        if (current.generation != expectedGeneration) return@atomic false
        updateRecord(current, name, scopes, policy)
        true
    }

    private suspend fun updateRecord(
        current: McpTokenRecord, name: String, scopes: Set<McpTokenScope>, policy: McpAccessPolicy,
    ) {
        require(name.isNotBlank()) { "Token name must not be blank" }
        require(scopes.isNotEmpty()) { "At least one scope is required" }
        require(policy.validFor(scopes) && (!policy.legacy || current.policy.legacy)) { "Invalid delegation" }
        database.mcpTokenQueries.updateName(name.trim(), nowMillis(), current.lookupId).awaitDatabaseReady()
        if (current.policy.needsDelegation != policy.needsDelegation) {
            val token = checkNotNull(database.mcpTokenQueries.selectByLookupId(current.lookupId).executeAsOneOrNullAwait())
            changeEncoding(token, policy)
        }
        if (current.scopes != scopes) replaceScopes(current.lookupId, scopes, policy)
        if (current.scopes != scopes || current.policy != policy) {
            savePolicy(current.lookupId, current.generation + 1L, policy)
        }
    }

    suspend fun delete(lookupId: String): Boolean = atomic {
        if (database.mcpTokenQueries.selectByLookupId(lookupId).executeAsOneOrNullAwait() == null) return@atomic false
        database.mcpTokenScopeQueries.deleteByToken(lookupId).awaitDatabaseReady()
        database.mcpTokenPolicyQueries.deleteByToken(lookupId).awaitDatabaseReady()
        database.mcpTokenQueries.deleteByLookupId(lookupId).awaitDatabaseReady()
        policyChanged = true
        true
    }

    private suspend fun savePolicy(lookupId: String, generation: Long, policy: McpAccessPolicy) {
        database.mcpTokenPolicyQueries.save(lookupId, generation, Json.encodeToString(policy)).awaitDatabaseReady()
        policyChanged = true
    }

    private suspend fun McpToken.toRecord(): McpTokenRecord? {
        val row = database.mcpTokenPolicyQueries.selectByToken(lookupId).executeAsOneOrNullAwait() ?: return null
        val policy = try {
            Json.decodeFromString<McpAccessPolicy>(row.policyJson)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (secretHash.startsWith(DELEGATED_TOKEN_PREFIX) != policy.needsDelegation) return null
        val values = database.mcpTokenScopeQueries.selectByToken(lookupId).executeAsListAwait()
        if (values.any { it.startsWith(DELEGATED_TOKEN_PREFIX) != policy.needsDelegation }) return null
        val scopes = values.mapNotNull { McpTokenScope.fromValue(it.removePrefix(DELEGATED_TOKEN_PREFIX)) }.toSet()
        if (scopes.isEmpty() || !policy.validFor(scopes)) return null
        return McpTokenRecord(lookupId, name, enabled, createdAt, updatedAt, lastUsedAt, scopes, policy, row.generation)
    }

    private fun McpTokenRecord.principal(now: Long): McpTokenPrincipal? =
        if (enabled && policy.active(now)) McpTokenPrincipal(lookupId, name, scopes, policy, generation) else null

    private fun McpAccessPolicy.validFor(scopes: Set<McpTokenScope>) =
        isValid() && (!legacy || scopes.all { it in McpActions.legacyScopes })

    private suspend fun replaceScopes(lookupId: String, scopes: Set<McpTokenScope>, policy: McpAccessPolicy) {
        database.mcpTokenScopeQueries.deleteByToken(lookupId).awaitDatabaseReady()
        scopes.sortedBy { scope -> scope.value }.forEach { scope ->
            database.mcpTokenScopeQueries.insert(lookupId, policy.encodeStoredValue(scope.value)).awaitDatabaseReady()
        }
    }

    private suspend fun generateUniqueToken(): GeneratedToken {
        repeat(8) {
            val lookupBytes = randomBytes(LOOKUP_ID_BYTES).requireSize(LOOKUP_ID_BYTES)
            val lookupId = lookupBytes.hexLowercase()
            if (database.mcpTokenQueries.selectByLookupId(lookupId).executeAsOneOrNullAwait() == null) {
                val secret = randomBytes(TOKEN_SECRET_BYTES).requireSize(TOKEN_SECRET_BYTES)
                return GeneratedToken(
                    lookupId = lookupId,
                    secretBytes = secret,
                    fullToken = "${TOKEN_PREFIX}_${lookupId}_${secret.hexLowercase()}",
                )
            }
        }
        error("Unable to allocate a unique token lookup ID")
    }

    private data class GeneratedToken(
        val lookupId: String,
        val secretBytes: ByteArray,
        val fullToken: String,
    )
}

private fun ByteArray.requireSize(expected: Int): ByteArray {
    require(size == expected) { "Random source returned $size bytes, expected $expected" }
    return this
}

private fun ByteArray.hexLowercase(): String = joinToString("") { byte ->
    byte.toUByte().toString(16).padStart(2, '0')
}

private fun String.hexToByteArrayOrNull(): ByteArray? {
    if (length % 2 != 0 || any { char -> char.digitToIntOrNull(16) == null }) return null
    return ByteArray(length / 2) { index ->
        substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}
