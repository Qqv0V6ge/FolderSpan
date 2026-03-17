package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.ui.state.main.ToolboxPluginState
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private const val PLUGIN_PREFERENCES_DIR_NAME = "preferences"
private const val PLUGIN_PREFERENCES_FILE_NAME = "preferences.pb"
private const val PLUGIN_PREFERENCES_TEMP_FILE_NAME = "preferences.pb.tmp"
private const val PLUGIN_PREFERENCES_BACKUP_FILE_NAME = "preferences.pb.bak"
private const val MAX_PLUGIN_PREFERENCE_KEY_BYTES = 1024
private const val MAX_PLUGIN_PREFERENCES_PAGE_SIZE = 1000L
private const val PREFERENCES_COMPACT_OP_THRESHOLD = 128L
private const val PREFERENCES_COMPACT_BYTES_THRESHOLD = 128L * 1024L

internal fun resolvePluginPreferencesDirectory(pluginDataPath: String): String =
    buildPluginPath(pluginDataPath, PLUGIN_PREFERENCES_DIR_NAME)

internal fun resolvePluginPreferencesFilePath(pluginDataPath: String): String =
    buildPluginPath(resolvePluginPreferencesDirectory(pluginDataPath), PLUGIN_PREFERENCES_FILE_NAME)

private fun resolvePluginPreferencesTempPath(pluginDataPath: String): String =
    buildPluginPath(resolvePluginPreferencesDirectory(pluginDataPath), PLUGIN_PREFERENCES_TEMP_FILE_NAME)

private fun resolvePluginPreferencesBackupPath(pluginDataPath: String): String =
    buildPluginPath(resolvePluginPreferencesDirectory(pluginDataPath), PLUGIN_PREFERENCES_BACKUP_FILE_NAME)

private object PluginPreferencesState : KoinComponent {
    val pluginState: ToolboxPluginState by inject()
}

internal object PluginPreferencesStoreManager {
    private val storesMutex = Mutex()
    private val stores = mutableMapOf<String, PluginPreferencesStore>()

    suspend fun getString(
        sessionContext: PluginWebViewSessionContext,
        key: String,
    ): String? {
        return store(sessionContext).getString(key)
    }

    suspend fun putString(
        sessionContext: PluginWebViewSessionContext,
        key: String,
        value: String,
    ) {
        store(sessionContext).putString(key, value)
    }

    suspend fun getBoolean(
        sessionContext: PluginWebViewSessionContext,
        key: String,
    ): Boolean? {
        return store(sessionContext).getBoolean(key)
    }

    suspend fun putBoolean(
        sessionContext: PluginWebViewSessionContext,
        key: String,
        value: Boolean,
    ) {
        store(sessionContext).putBoolean(key, value)
    }

    suspend fun getLong(
        sessionContext: PluginWebViewSessionContext,
        key: String,
    ): Long? {
        return store(sessionContext).getLong(key)
    }

    suspend fun putLong(
        sessionContext: PluginWebViewSessionContext,
        key: String,
        value: Long,
    ) {
        store(sessionContext).putLong(key, value)
    }

    suspend fun getDouble(
        sessionContext: PluginWebViewSessionContext,
        key: String,
    ): Double? {
        return store(sessionContext).getDouble(key)
    }

    suspend fun putDouble(
        sessionContext: PluginWebViewSessionContext,
        key: String,
        value: Double,
    ) {
        store(sessionContext).putDouble(key, value)
    }

    suspend fun contains(
        sessionContext: PluginWebViewSessionContext,
        key: String,
    ): Boolean {
        return store(sessionContext).contains(key)
    }

    suspend fun remove(
        sessionContext: PluginWebViewSessionContext,
        key: String,
    ): Boolean {
        return store(sessionContext).remove(key)
    }

    suspend fun keys(
        sessionContext: PluginWebViewSessionContext,
        prefix: String,
        cursor: String?,
        limit: Long?,
    ): PluginPreferencesKeyPage {
        return store(sessionContext).keys(prefix, cursor, limit)
    }

    suspend fun removeByPrefix(
        sessionContext: PluginWebViewSessionContext,
        prefix: String,
    ): Int {
        return store(sessionContext).removeByPrefix(prefix)
    }

    suspend fun clear(sessionContext: PluginWebViewSessionContext): Int {
        return store(sessionContext).clear()
    }

    suspend fun discard(pluginId: String) {
        storesMutex.withLock {
            stores.remove(pluginId)
        }
    }

    private suspend fun store(sessionContext: PluginWebViewSessionContext): PluginPreferencesStore {
        return storesMutex.withLock {
            stores.getOrPut(sessionContext.pluginId) {
                PluginPreferencesStore(
                    sessionContext = sessionContext,
                    quotaGuard = { targetPath, targetFileSize ->
                        PluginPreferencesState.pluginState.ensureManagedStorageQuotaForWrite(
                            sessionContext = sessionContext,
                            targetPath = targetPath,
                            targetFileSize = targetFileSize,
                        )
                    },
                )
            }
        }
    }
}

internal data class PluginPreferencesKeyPage(
    val keys: List<String>,
    val nextCursor: String?,
)

internal class PluginPreferencesStore(
    private val sessionContext: PluginWebViewSessionContext,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val quotaGuard: suspend (targetPath: String, targetFileSize: Long) -> Unit = { _, _ -> },
) {
    private val loadMutex = Mutex()
    private val writeMutex = Mutex()
    private val preferencesDirectoryPathString = resolvePluginPreferencesDirectory(sessionContext.pluginDataPath)
    private val preferencesFilePathString = resolvePluginPreferencesFilePath(sessionContext.pluginDataPath)
    private val tempFilePathString = resolvePluginPreferencesTempPath(sessionContext.pluginDataPath)
    private val backupFilePathString = resolvePluginPreferencesBackupPath(sessionContext.pluginDataPath)
    private val preferencesDirectoryPath = preferencesDirectoryPathString.toPath()
    private val preferencesFilePath = preferencesFilePathString.toPath()
    private val tempFilePath = tempFilePathString.toPath()
    private val backupFilePath = backupFilePathString.toPath()

    @Volatile
    private var loaded = false

    @Volatile
    private var snapshot = PluginPreferencesSnapshot()

    suspend fun getString(key: String): String? {
        val normalizedKey = normalizeKey(key)
        ensureLoaded()
        val value = snapshot.entries[normalizedKey] ?: return null
        return when (value.type) {
            PluginPreferenceType.STRING -> value.stringValue.orEmpty()
            else -> throw IllegalStateException("键 `$normalizedKey` 的值类型不是 string")
        }
    }

    suspend fun putString(
        key: String,
        value: String,
    ) {
        val normalizedKey = normalizeKey(key)
        putValue(
            key = normalizedKey,
            value = PluginPreferenceValue(
                type = PluginPreferenceType.STRING,
                stringValue = value,
            ),
        )
    }

    suspend fun getBoolean(key: String): Boolean? {
        val normalizedKey = normalizeKey(key)
        ensureLoaded()
        val value = snapshot.entries[normalizedKey] ?: return null
        return when (value.type) {
            PluginPreferenceType.BOOLEAN -> value.boolValue
            else -> throw IllegalStateException("键 `$normalizedKey` 的值类型不是 boolean")
        }
    }

    suspend fun putBoolean(
        key: String,
        value: Boolean,
    ) {
        val normalizedKey = normalizeKey(key)
        putValue(
            key = normalizedKey,
            value = PluginPreferenceValue(
                type = PluginPreferenceType.BOOLEAN,
                boolValue = value,
            ),
        )
    }

    suspend fun getLong(key: String): Long? {
        val normalizedKey = normalizeKey(key)
        ensureLoaded()
        val value = snapshot.entries[normalizedKey] ?: return null
        return when (value.type) {
            PluginPreferenceType.LONG -> value.longValue
            else -> throw IllegalStateException("键 `$normalizedKey` 的值类型不是 long")
        }
    }

    suspend fun putLong(
        key: String,
        value: Long,
    ) {
        val normalizedKey = normalizeKey(key)
        putValue(
            key = normalizedKey,
            value = PluginPreferenceValue(
                type = PluginPreferenceType.LONG,
                longValue = value,
            ),
        )
    }

    suspend fun getDouble(key: String): Double? {
        val normalizedKey = normalizeKey(key)
        ensureLoaded()
        val value = snapshot.entries[normalizedKey] ?: return null
        return when (value.type) {
            PluginPreferenceType.DOUBLE -> value.doubleValue
            else -> throw IllegalStateException("键 `$normalizedKey` 的值类型不是 double")
        }
    }

    suspend fun putDouble(
        key: String,
        value: Double,
    ) {
        require(value.isFinite()) { "double 值必须是有限数字" }
        val normalizedKey = normalizeKey(key)
        putValue(
            key = normalizedKey,
            value = PluginPreferenceValue(
                type = PluginPreferenceType.DOUBLE,
                doubleValue = value,
            ),
        )
    }

    suspend fun contains(key: String): Boolean {
        val normalizedKey = normalizeKey(key)
        ensureLoaded()
        return normalizedKey in snapshot.entries
    }

    suspend fun remove(key: String): Boolean {
        val normalizedKey = normalizeKey(key)
        ensureLoaded()
        return writeMutex.withLock {
            val current = snapshot.entries
            if (normalizedKey !in current) {
                return@withLock false
            }
            val nextEntries = current.toMutableMap().apply { remove(normalizedKey) }.toMap()
            appendOperation(
                operation = PluginPreferencesOperation(
                    type = PluginPreferencesOperationType.REMOVE,
                    key = normalizedKey,
                ),
                nextEntries = nextEntries,
            )
            true
        }
    }

    suspend fun keys(
        prefix: String,
        cursor: String?,
        limit: Long?,
    ): PluginPreferencesKeyPage {
        val normalizedLimit = normalizePageLimit(limit)
        ensureLoaded()
        val effectiveCursor = cursor?.takeIf { item -> item.isNotEmpty() }
        val matched = snapshot.entries.keys.asSequence()
            .filter { key -> prefix.isEmpty() || key.startsWith(prefix) }
            .filter { key -> effectiveCursor == null || key > effectiveCursor }
            .sorted()
            .toList()
        if (normalizedLimit == null || matched.size <= normalizedLimit) {
            return PluginPreferencesKeyPage(
                keys = matched,
                nextCursor = null,
            )
        }
        val page = matched.take(normalizedLimit)
        return PluginPreferencesKeyPage(
            keys = page,
            nextCursor = page.lastOrNull(),
        )
    }

    suspend fun removeByPrefix(prefix: String): Int {
        require(prefix.isNotEmpty()) { "prefix 不能为空" }
        ensureLoaded()
        return writeMutex.withLock {
            val removedKeys = snapshot.entries.keys.filter { key -> key.startsWith(prefix) }
            if (removedKeys.isEmpty()) {
                return@withLock 0
            }
            val nextEntries = snapshot.entries.toMutableMap().apply {
                removedKeys.forEach(::remove)
            }.toMap()
            appendOperation(
                operation = PluginPreferencesOperation(
                    type = PluginPreferencesOperationType.REMOVE_PREFIX,
                    prefix = prefix,
                ),
                nextEntries = nextEntries,
            )
            removedKeys.size
        }
    }

    suspend fun clear(): Int {
        ensureLoaded()
        return writeMutex.withLock {
            val clearedCount = snapshot.entries.size
            if (clearedCount == 0) {
                return@withLock 0
            }
            appendOperation(
                operation = PluginPreferencesOperation(
                    type = PluginPreferencesOperationType.CLEAR,
                ),
                nextEntries = emptyMap(),
            )
            clearedCount
        }
    }

    private suspend fun putValue(
        key: String,
        value: PluginPreferenceValue,
    ) {
        ensureLoaded()
        writeMutex.withLock {
            if (snapshot.entries[key] == value) {
                return@withLock
            }
            val nextEntries = snapshot.entries.toMutableMap().apply {
                put(key, value)
            }.toMap()
            appendOperation(
                operation = PluginPreferencesOperation(
                    type = PluginPreferencesOperationType.PUT,
                    key = key,
                    value = value,
                ),
                nextEntries = nextEntries,
            )
        }
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        loadMutex.withLock {
            if (loaded) return
            recoverJournalIfNeeded()
            val loadedSnapshot = readSnapshotFromDisk()
            snapshot = loadedSnapshot
            loaded = true
            if (loadedSnapshot.requiresRewrite) {
                rewriteJournal(loadedSnapshot.entries)
            }
        }
    }

    private suspend fun appendOperation(
        operation: PluginPreferencesOperation,
        nextEntries: Map<String, PluginPreferenceValue>,
    ) {
        val recordBytes = encodeJournalRecord(operation)
        ensureDirectory()
        val currentSize = currentPreferencesFileSize()
        quotaGuard(
            preferencesFilePathString,
            currentSize + recordBytes.size.toLong(),
        )
        fileSystem.appendingSink(preferencesFilePath).buffer().use { sink ->
            sink.write(recordBytes)
            sink.flush()
        }
        snapshot = snapshot.copy(
            entries = nextEntries,
            journalSizeBytes = currentSize + recordBytes.size.toLong(),
            operationCount = snapshot.operationCount + 1,
            requiresRewrite = false,
        )
        compactIfNeeded()
    }

    private suspend fun compactIfNeeded() {
        val currentSnapshot = snapshot
        if (currentSnapshot.operationCount < PREFERENCES_COMPACT_OP_THRESHOLD) return
        if (currentSnapshot.journalSizeBytes < PREFERENCES_COMPACT_BYTES_THRESHOLD) return
        rewriteJournal(currentSnapshot.entries)
    }

    private suspend fun rewriteJournal(entries: Map<String, PluginPreferenceValue>) {
        val resetOperation = PluginPreferencesOperation(
            type = PluginPreferencesOperationType.RESET_ALL,
            entries = entries.map { (key, value) ->
                PluginPreferenceItem(
                    key = key,
                    value = value,
                )
            },
        )
        val rewrittenBytes = encodeJournalRecord(resetOperation)
        ensureDirectory()
        val currentSize = currentPreferencesFileSize()
        quotaGuard(
            preferencesFilePathString,
            currentSize + rewrittenBytes.size.toLong(),
        )
        fileSystem.delete(tempFilePath, mustExist = false)
        writeFile(tempFilePath, rewrittenBytes)
        if (fileSystem.exists(preferencesFilePath)) {
            fileSystem.delete(backupFilePath, mustExist = false)
            fileSystem.atomicMove(preferencesFilePath, backupFilePath)
        }
        fileSystem.atomicMove(tempFilePath, preferencesFilePath)
        fileSystem.delete(backupFilePath, mustExist = false)
        snapshot = PluginPreferencesSnapshot(
            entries = entries,
            journalSizeBytes = rewrittenBytes.size.toLong(),
            operationCount = 1L,
            requiresRewrite = false,
        )
    }

    private fun recoverJournalIfNeeded() {
        ensureDirectory()
        when {
            fileSystem.exists(preferencesFilePath) -> {
                fileSystem.delete(tempFilePath, mustExist = false)
                fileSystem.delete(backupFilePath, mustExist = false)
            }
            fileSystem.exists(tempFilePath) -> {
                fileSystem.delete(backupFilePath, mustExist = false)
                fileSystem.atomicMove(tempFilePath, preferencesFilePath)
            }
            fileSystem.exists(backupFilePath) -> fileSystem.atomicMove(backupFilePath, preferencesFilePath)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun readSnapshotFromDisk(): PluginPreferencesSnapshot {
        if (!fileSystem.exists(preferencesFilePath)) {
            return PluginPreferencesSnapshot()
        }
        val bytes = fileSystem.source(preferencesFilePath).buffer().use { source ->
            source.readByteArray()
        }
        if (bytes.isEmpty()) {
            return PluginPreferencesSnapshot()
        }

        val buffer = Buffer().write(bytes)
        val entries = linkedMapOf<String, PluginPreferenceValue>()
        var consumedBytes = 0L
        var operationCount = 0L
        var requiresRewrite = false

        while (buffer.size >= Int.SIZE_BYTES.toLong()) {
            val frameLength = buffer.readInt()
            consumedBytes += Int.SIZE_BYTES.toLong()
            if (frameLength <= 0) {
                requiresRewrite = true
                break
            }
            if (buffer.size < frameLength.toLong()) {
                requiresRewrite = true
                break
            }
            val payload = buffer.readByteArray(frameLength.toLong())
            consumedBytes += frameLength.toLong()
            val operation = runCatching {
                ProtoBuf.decodeFromByteArray<PluginPreferencesOperation>(payload)
            }.getOrNull()
            if (operation == null) {
                requiresRewrite = true
                break
            }
            applyOperation(entries, operation)
            operationCount += 1
        }

        if (consumedBytes != bytes.size.toLong()) {
            requiresRewrite = true
        }

        return PluginPreferencesSnapshot(
            entries = entries.toMap(),
            journalSizeBytes = consumedBytes.coerceAtMost(bytes.size.toLong()),
            operationCount = operationCount,
            requiresRewrite = requiresRewrite,
        )
    }

    private fun applyOperation(
        entries: MutableMap<String, PluginPreferenceValue>,
        operation: PluginPreferencesOperation,
    ) {
        when (operation.type) {
            PluginPreferencesOperationType.PUT -> {
                val key = operation.key ?: throw IllegalStateException("PUT 缺少 key")
                val value = operation.value ?: throw IllegalStateException("PUT 缺少 value")
                entries[key] = value
            }
            PluginPreferencesOperationType.REMOVE -> {
                val key = operation.key ?: throw IllegalStateException("REMOVE 缺少 key")
                entries.remove(key)
            }
            PluginPreferencesOperationType.CLEAR -> entries.clear()
            PluginPreferencesOperationType.REMOVE_PREFIX -> {
                val prefix = operation.prefix ?: throw IllegalStateException("REMOVE_PREFIX 缺少 prefix")
                entries.keys.filter { key -> key.startsWith(prefix) }.forEach(entries::remove)
            }
            PluginPreferencesOperationType.RESET_ALL -> {
                entries.clear()
                operation.entries.forEach { item ->
                    entries[item.key] = item.value
                }
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun encodeJournalRecord(operation: PluginPreferencesOperation): ByteArray {
        val payload = ProtoBuf.encodeToByteArray(operation)
        return Buffer()
            .writeInt(payload.size)
            .write(payload)
            .readByteArray()
    }

    private fun normalizeKey(key: String): String {
        require(key.isNotBlank()) { "key 不能为空" }
        require(key.encodeToByteArray().size <= MAX_PLUGIN_PREFERENCE_KEY_BYTES) {
            "key 超出长度限制: 最多 ${MAX_PLUGIN_PREFERENCE_KEY_BYTES} 字节"
        }
        return key
    }

    private fun normalizePageLimit(limit: Long?): Int? {
        if (limit == null) return null
        require(limit in 1..MAX_PLUGIN_PREFERENCES_PAGE_SIZE) {
            "limit 必须在 1..$MAX_PLUGIN_PREFERENCES_PAGE_SIZE 之间"
        }
        return limit.toInt()
    }

    private fun ensureDirectory() {
        fileSystem.createDirectories(preferencesDirectoryPath)
    }

    private fun currentPreferencesFileSize(): Long {
        return fileSystem.metadataOrNull(preferencesFilePath)?.size ?: 0L
    }

    private fun writeFile(
        path: Path,
        bytes: ByteArray,
    ) {
        fileSystem.sink(path).buffer().use { sink ->
            sink.write(bytes)
            sink.flush()
        }
    }
}

private data class PluginPreferencesSnapshot(
    val entries: Map<String, PluginPreferenceValue> = emptyMap(),
    val journalSizeBytes: Long = 0L,
    val operationCount: Long = 0L,
    val requiresRewrite: Boolean = false,
)

@Serializable
private data class PluginPreferencesOperation(
    val type: PluginPreferencesOperationType,
    val key: String? = null,
    val prefix: String? = null,
    val value: PluginPreferenceValue? = null,
    val entries: List<PluginPreferenceItem> = emptyList(),
)

@Serializable
private data class PluginPreferenceItem(
    val key: String,
    val value: PluginPreferenceValue,
)

@Serializable
private enum class PluginPreferencesOperationType {
    PUT,
    REMOVE,
    CLEAR,
    REMOVE_PREFIX,
    RESET_ALL,
}

@Serializable
private data class PluginPreferenceValue(
    val type: PluginPreferenceType,
    val stringValue: String? = null,
    val boolValue: Boolean? = null,
    val longValue: Long? = null,
    val doubleValue: Double? = null,
)

@Serializable
private enum class PluginPreferenceType {
    STRING,
    BOOLEAN,
    LONG,
    DOUBLE,
}
