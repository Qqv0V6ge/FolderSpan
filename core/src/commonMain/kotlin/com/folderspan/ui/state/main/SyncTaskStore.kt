package com.folderspan.ui.state.main

import strings.AppStrings

import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.PrivateFileStorage
import com.folderspan.utils.LogKit
import com.folderspan.utils.ProtoBufCodec
import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal const val SYNC_TASK_STORE_DIR_NAME = "sync-tasks"
private const val MCP_TASK_PREFIX = "mcp1:"
private const val SYNC_TASK_STORE_TASK_DIR_NAME = "tasks"
private const val SYNC_TASK_STORE_RUN_DIR_NAME = "runs"
private const val SYNC_TASK_STORE_META_FILE_NAME = "meta.pb64"
private const val SYNC_TASK_STORE_TASK_FILE_PREFIX = "task-"
private const val SYNC_TASK_STORE_TASK_FILE_SUFFIX = ".pb64"
private const val SYNC_TASK_STORE_RUN_FILE_SUFFIX = ".pb64l"
private const val SYNC_TASK_STORE_RUN_HISTORY_LIMIT = 30
internal const val SYNC_FAILED_ITEM_LIMIT = 10_000

interface SyncTaskStore {
    fun <T> withExclusiveAccess(block: () -> T): T = block()

    fun loadTasks(): List<SyncTask>

    fun saveTask(task: SyncTask): SyncTask

    fun deleteTask(taskId: Long)

    // A batch may still roll back. Keep run history until the local database commits.
    fun deleteTaskDefinition(taskId: Long) = deleteTask(taskId)

    fun appendRun(record: SyncRunRecord)

    fun loadRuns(taskId: Long): List<SyncRunRecord>

    fun deleteRuns(taskId: Long)

    fun saveFailedItems(taskId: Long, runId: Long, items: List<SyncFailureItem>): Int = items.size

    fun loadFailedItems(taskId: Long, runId: Long): List<SyncFailureItem>? = null
}

@Serializable
private data class SyncTaskStoreMeta(
    val nextTaskId: Long = 1L,
)

class TempSyncTaskStore private constructor(resolveBaseDir: () -> String) : SyncTaskStore {
    constructor() : this(::buildDefaultSyncTaskStoreDir)
    constructor(baseDir: String) : this({ baseDir })

    // 首次读写时在操作锁内解析路径，迁移失败后下次操作仍可重试。
    private val baseDir by lazy(resolveBaseDir)

    private companion object {
        val operationLock = TaskRuntimeStoreLock()
    }

    override fun <T> withExclusiveAccess(block: () -> T): T = withOperationLock(block)

    override fun loadTasks(): List<SyncTask> = withOperationLock {
        val taskDir = buildTaskDirPath()
        if (!PrivateFileStorage.exists(FileAccessPermission.Allowed, taskDir)) return@withOperationLock emptyList()
        PrivateFileStorage.getFileAndFolder(FileAccessPermission.Allowed, taskDir)
            .getOrDefault(emptyList())
            .filter { file -> !file.isDirectory && file.name.startsWith(SYNC_TASK_STORE_TASK_FILE_PREFIX) }
            .mapNotNull { file -> loadTaskFile(file.path) }
            .sortedWith(compareByDescending<SyncTask> { task -> task.updatedAt }.thenByDescending { task -> task.id })
    }

    override fun saveTask(task: SyncTask): SyncTask = withOperationLock {
        require(task.mcpDelegation?.temporary != true && task.mcpDelegation?.operationId == null) {
            "A one-time sync request cannot be stored as a scheduled delegation"
        }
        val normalized = if (task.id > 0L) {
            ensureNextTaskIdAfter(task.id)
            task
        } else {
            task.copy(id = nextTaskId())
        }
        replaceTextFile(
            path = buildTaskFilePath(normalized.id),
            // Store the delegation and definition atomically without exporting it in SyncTask serialization.
            content = normalized.mcpDelegation?.let {
                MCP_TASK_PREFIX + encodeProtoLine(it) + ":" + encodeProtoLine(normalized)
            } ?: encodeProtoLine(normalized),
            label = AppStrings.ui_sync_tasks,
        )
        normalized
    }

    override fun deleteTask(taskId: Long) = withOperationLock {
        deleteFileIfExists(buildTaskFilePath(taskId), AppStrings.ui_sync_tasks)
        deleteRunsLocked(taskId)
    }

    override fun deleteTaskDefinition(taskId: Long) = withOperationLock {
        deleteFileIfExists(buildTaskFilePath(taskId), AppStrings.ui_sync_tasks, strict = true)
    }

    override fun appendRun(record: SyncRunRecord) = withOperationLock {
        ensureParentDirectory(buildRunFilePath(record.taskId))
        PrivateFileStorage.createFile(FileAccessPermission.Allowed, buildRunFilePath(record.taskId)).onFailure { error ->
            LogKit.e(AppStrings.ui_failed_create_synchronization_running_record_taskid_arg0.format(arg0 = (record.taskId).toString()), error)
        }
        runCatching {
            PrivateFileStorage.appendToFile(
                FileAccessPermission.Allowed,
                buildRunFilePath(record.taskId),
                encodeProtoLine(record) + "\n",
            )
        }.onFailure { error ->
            LogKit.e(AppStrings.ui_failed_append_synchronization_running_record_taskid_arg0.format(arg0 = (record.taskId).toString()), error)
        }.getOrThrow()
        trimRunsLocked(record.taskId)
    }

    override fun loadRuns(taskId: Long): List<SyncRunRecord> = withOperationLock {
        loadRunRecordsLocked(taskId)
            .asReversed().distinctBy { it.runId }
            .sortedByDescending { record -> record.startedAt }
            .take(SYNC_TASK_STORE_RUN_HISTORY_LIMIT)
    }

    override fun deleteRuns(taskId: Long) = withOperationLock {
        deleteRunsLocked(taskId)
    }

    override fun saveFailedItems(taskId: Long, runId: Long, items: List<SyncFailureItem>): Int = withOperationLock {
        replaceTextFile(
            buildFailedItemsPath(taskId, runId),
            items.take(SYNC_FAILED_ITEM_LIMIT).joinToString("\n", postfix = if (items.isEmpty()) "" else "\n") { encodeProtoLine(it) },
            AppStrings.ui_synchronize_running_records,
        )
        (items.size - SYNC_FAILED_ITEM_LIMIT).coerceAtLeast(0)
    }

    override fun loadFailedItems(taskId: Long, runId: Long): List<SyncFailureItem>? = withOperationLock {
        val path = buildFailedItemsPath(taskId, runId)
        if (!PrivateFileStorage.exists(FileAccessPermission.Allowed, path)) return@withOperationLock null
        runCatching {
            PrivateFileStorage.readFile(FileAccessPermission.Allowed, path).getOrThrow().decodeToString()
                .lineSequence().filter { it.isNotBlank() }.take(SYNC_FAILED_ITEM_LIMIT)
                .map { decodeProtoLine<SyncFailureItem>(it) }.toList()
        }.onFailure { error -> LogKit.e(AppStrings.ui_synchronize_running_records, error) }.getOrNull()
    }

    private fun loadTaskFile(path: String): SyncTask? {
        return runCatching {
            val content = PrivateFileStorage.readFile(FileAccessPermission.Allowed, path)
                .getOrElse { failure -> throw failure }
                .decodeToString()
            if (!content.startsWith(MCP_TASK_PREFIX)) decodeProtoLine<SyncTask>(content)
            else {
                val parts = content.removePrefix(MCP_TASK_PREFIX).split(':', limit = 2)
                val delegation = decodeProtoLine<McpSyncDelegation>(parts[0])
                require(!delegation.temporary)
                decodeProtoLine<SyncTask>(parts[1]).copy(mcpDelegation = delegation)
            }
        }.onFailure { error ->
            LogKit.e(AppStrings.ui_failed_read_synchronization_task_file_path_arg0.format(arg0 = path), error)
        }.getOrNull()
    }

    private fun nextTaskId(): Long {
        val meta = loadMeta()
        var nextId = meta.nextTaskId.coerceAtLeast(1L)
        // A restored data copy may lack metadata. Never overwrite a task an older reader skipped.
        while (PrivateFileStorage.exists(FileAccessPermission.Allowed, buildTaskFilePath(nextId))) {
            check(nextId < Long.MAX_VALUE)
            nextId++
        }
        check(nextId < Long.MAX_VALUE)
        saveMeta(meta.copy(nextTaskId = nextId + 1L))
        return nextId
    }

    private fun ensureNextTaskIdAfter(taskId: Long) {
        val meta = loadMeta()
        if (meta.nextTaskId <= taskId) {
            saveMeta(meta.copy(nextTaskId = taskId + 1L))
        }
    }

    private fun loadMeta(): SyncTaskStoreMeta {
        val path = buildMetaFilePath()
        if (!PrivateFileStorage.exists(FileAccessPermission.Allowed, path)) return SyncTaskStoreMeta()
        return runCatching {
            val content = PrivateFileStorage.readFile(FileAccessPermission.Allowed, path)
                .getOrElse { failure -> throw failure }
                .decodeToString()
            decodeProtoLine<SyncTaskStoreMeta>(content)
        }.onFailure { error ->
            LogKit.e(AppStrings.ui_failed_read_synchronization_task_warehouse_metadata_path_arg0.format(arg0 = path), error)
        }.getOrDefault(SyncTaskStoreMeta())
    }

    private fun saveMeta(meta: SyncTaskStoreMeta) {
        replaceTextFile(
            path = buildMetaFilePath(),
            content = encodeProtoLine(meta),
            label = AppStrings.ui_synchronize_task_repository_metadata,
        )
    }

    private fun deleteRunsLocked(taskId: Long) {
        deleteFileIfExists(buildRunFilePath(taskId), AppStrings.ui_synchronize_running_records)
        val directory = buildFailedItemsDir(taskId)
        if (PrivateFileStorage.exists(FileAccessPermission.Allowed, directory)) {
            PrivateFileStorage.deleteDirectory(FileAccessPermission.Allowed, directory)
        }
    }

    private fun loadRunRecordsLocked(taskId: Long): List<SyncRunRecord> {
        val path = buildRunFilePath(taskId)
        if (!PrivateFileStorage.exists(FileAccessPermission.Allowed, path)) return emptyList()
        return PrivateFileStorage.readFileLines(FileAccessPermission.Allowed, path)
            .mapNotNull { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                runCatching { decodeProtoLine<SyncRunRecord>(trimmed) }
                    .onFailure { error -> LogKit.e(AppStrings.ui_failed_parse_synchronization_running_record_taskid_arg0.format(arg0 = (taskId).toString()), error) }
                    .getOrNull()
            }
    }

    private fun trimRunsLocked(taskId: Long) {
        val latestRecords = loadRunRecordsLocked(taskId)
            .asReversed().distinctBy { it.runId }
            .sortedByDescending { record -> record.startedAt }
            .take(SYNC_TASK_STORE_RUN_HISTORY_LIMIT)
            .asReversed()
        val content = latestRecords.joinToString(separator = "\n") { record ->
            encodeProtoLine(record)
        }.let { text ->
            if (text.isEmpty()) text else "$text\n"
        }
        replaceTextFile(
            path = buildRunFilePath(taskId),
            content = content,
            label = AppStrings.ui_synchronize_running_records,
        )
        val retained = latestRecords.mapTo(mutableSetOf()) { "${it.runId}.failed.pb64l" }
        val directory = buildFailedItemsDir(taskId)
        if (PrivateFileStorage.exists(FileAccessPermission.Allowed, directory)) {
            PrivateFileStorage.getFileAndFolder(FileAccessPermission.Allowed, directory).getOrThrow()
                .filter { !it.isDirectory && it.name.endsWith(".failed.pb64l") && it.name !in retained }
                .forEach { deleteFileIfExists(it.path, AppStrings.ui_synchronize_running_records) }
        }
    }

    private fun replaceTextFile(path: String, content: String, label: String) {
        ensureParentDirectory(path)
        runCatching {
            replaceTaskCleanupFile(path, content)
        }.onFailure { error ->
            LogKit.e(AppStrings.ui_replacement_arg0_failed_path_arg1.format(arg0 = label, arg1 = path), error)
        }.getOrThrow()
    }

    private fun deleteFileIfExists(path: String, label: String, strict: Boolean = false) {
        if (!PrivateFileStorage.exists(FileAccessPermission.Allowed, path)) return
        PrivateFileStorage.deleteFile(FileAccessPermission.Allowed, path).onFailure { error ->
            LogKit.e(AppStrings.ui_failed_delete_arg0_path_arg1.format(arg0 = label, arg1 = path), error)
            if (strict) throw error
        }
    }

    private fun ensureParentDirectory(path: String) {
        PrivateFileStorage.createDirectoryIfNotExists(FileAccessPermission.Allowed, buildParentPath(path))
    }

    private fun buildTaskDirPath(): String {
        return joinPath(baseDir, SYNC_TASK_STORE_TASK_DIR_NAME)
    }

    private fun buildRunDirPath(): String {
        return joinPath(baseDir, SYNC_TASK_STORE_RUN_DIR_NAME)
    }

    private fun buildMetaFilePath(): String {
        return joinPath(baseDir, SYNC_TASK_STORE_META_FILE_NAME)
    }

    private fun buildTaskFilePath(taskId: Long): String {
        return joinPath(buildTaskDirPath(), "$SYNC_TASK_STORE_TASK_FILE_PREFIX$taskId$SYNC_TASK_STORE_TASK_FILE_SUFFIX")
    }

    private fun buildRunFilePath(taskId: Long): String {
        return joinPath(buildRunDirPath(), "$taskId$SYNC_TASK_STORE_RUN_FILE_SUFFIX")
    }

    private fun buildFailedItemsDir(taskId: Long): String = joinPath(buildRunDirPath(), taskId.toString())

    private fun buildFailedItemsPath(taskId: Long, runId: Long): String =
        joinPath(buildFailedItemsDir(taskId), "$runId.failed.pb64l")

    private fun buildParentPath(path: String): String {
        val separator = PrivateFileStorage.getPathSeparator()
        val normalized = path.trimEnd('/', '\\')
        val index = normalized.lastIndexOf(separator)
        return if (index <= 0) separator else normalized.substring(0, index)
    }

    private inline fun <T> withOperationLock(block: () -> T): T {
        operationLock.lock()
        try {
            return block()
        } finally {
            operationLock.unlock()
        }
    }

    private inline fun <reified T> encodeProtoLine(value: T): String {
        return Base64.encode(ProtoBufCodec.encode(value))
    }

    private inline fun <reified T> decodeProtoLine(value: String): T {
        return ProtoBufCodec.decode(Base64.decode(value.trim()))
    }
}

private fun buildDefaultSyncTaskStoreDir(): String {
    val legacyDirectory = joinPath(PrivateFileStorage.getAppPath(), SYNC_TASK_STORE_DIR_NAME)
    return resolveSyncTaskStoreDirectory(legacyDirectory)
}

// 各平台提供同步任务的持久化目录，iOS 在这里迁移旧目录。
internal expect fun resolveSyncTaskStoreDirectory(legacyDirectory: String): String

private fun joinPath(parent: String, child: String): String {
    val separator = PrivateFileStorage.getPathSeparator()
    val normalizedParent = parent.trimEnd('/', '\\')
    return if (normalizedParent.endsWith(separator)) {
        normalizedParent + child
    } else {
        normalizedParent + separator + child
    }
}
