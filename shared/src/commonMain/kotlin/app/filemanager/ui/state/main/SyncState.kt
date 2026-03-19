package app.filemanager.ui.state.main

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.network.buildProtocolId
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.EmptyDataException
import app.filemanager.db.SyncTask as DbSyncTask
import app.filemanager.ui.state.file.FileState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import app.filemanager.utils.executeAsOneAwait
import app.filemanager.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

enum class SyncEndpointType {
    Local,
    Device,
    Network,
}

enum class SyncConflictPolicy {
    Replace,
    Skip,
    Rename,
}

enum class SyncScheduleType {
    Manual,
    Interval,
}

enum class SyncRunStatus {
    Idle,
    Queued,
    Running,
    Success,
    PartialSuccess,
    Failure,
    Canceled,
}

private const val RUN_HISTORY_LIMIT = 30
private const val RUN_ITEM_LIMIT = 200

@OptIn(ExperimentalTime::class)
private fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

internal fun parseSyncFilterPatterns(filterRaw: String): List<String> {
    return filterRaw
        .split(',', ';', '\n', '\r')
        .map { item -> item.trim() }
        .filter { item -> item.isNotBlank() }
}

private fun wildcardPatternToRegex(pattern: String): Regex {
    val body = buildString {
        for (char in pattern) {
            when (char) {
                '*' -> append(".*")
                '?' -> append('.')
                '.', '(', ')', '[', ']', '{', '}', '+', '^', '$', '|', '\\' -> {
                    append('\\')
                    append(char)
                }

                else -> append(char)
            }
        }
    }
    return Regex("^$body$", RegexOption.IGNORE_CASE)
}

internal fun syncFilterMatches(relativePath: String, fileName: String, patterns: List<String>): Boolean {
    if (patterns.isEmpty()) return false
    val normalizedRelative = relativePath.replace('\\', '/').trimStart('/')
    return patterns.any { pattern ->
        val regex = wildcardPatternToRegex(pattern)
        regex.matches(fileName) || regex.matches(normalizedRelative)
    }
}

internal fun syncFileChanged(source: FileSimpleInfo, target: FileSimpleInfo): Boolean {
    if (source.isDirectory != target.isDirectory) return true
    if (source.isDirectory) return false
    if (source.size != target.size) return true

    val sourceUpdated = source.updatedDate
    val targetUpdated = target.updatedDate
    if (sourceUpdated > 0L && targetUpdated > 0L) {
        return sourceUpdated > targetUpdated
    }

    return false
}

private fun splitFileNameAndExt(fileName: String): Pair<String, String> {
    val dot = fileName.lastIndexOf('.')
    if (dot <= 0 || dot >= fileName.length - 1) {
        return fileName to ""
    }
    return fileName.substring(0, dot) to fileName.substring(dot)
}

private fun isRootPath(path: String, separator: String): Boolean {
    val normalized = if (separator == "/") {
        path.replace('\\', '/')
    } else {
        path.replace('/', '\\')
    }

    if (normalized == separator) return true
    if (separator == "\\") {
        return Regex("^[A-Za-z]:\\\\?$").matches(normalized)
    }
    return false
}

private fun normalizePathForCompare(path: String, separator: String): String {
    var normalized = path.trim()
    if (normalized.isBlank()) return separator
    normalized = if (separator == "/") {
        normalized.replace('\\', '/')
    } else {
        normalized.replace('/', '\\')
    }

    while (normalized.length > separator.length && normalized.endsWith(separator) && !isRootPath(normalized, separator)) {
        normalized = normalized.dropLast(separator.length)
    }
    return normalized
}

private fun parentPathOf(path: String, separator: String): String {
    val normalized = normalizePathForCompare(path, separator)
    if (isRootPath(normalized, separator)) return normalized

    val trimmed = normalized.trimEnd('/', '\\')
    val slashIndex = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))

    if (slashIndex < 0) return separator
    if (slashIndex == 0) return trimmed.substring(0, 1)
    if (separator == "\\" && slashIndex == 2 && trimmed.getOrNull(1) == ':') {
        return trimmed.substring(0, 3)
    }

    return trimmed.substring(0, slashIndex)
}

private fun fileNameOf(path: String, separator: String): String {
    val normalized = normalizePathForCompare(path, separator).trimEnd('/', '\\')
    if (isRootPath(normalized, separator)) return normalized

    val slashIndex = maxOf(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'))
    return if (slashIndex >= 0) normalized.substring(slashIndex + 1) else normalized
}

private fun joinPath(parent: String, child: String, separator: String): String {
    val normalizedParent = normalizePathForCompare(parent, separator)
    val normalizedChild = if (separator == "/") {
        child.replace('\\', '/').trimStart('/')
    } else {
        child.replace('/', '\\').trimStart('\\')
    }

    if (normalizedChild.isBlank()) return normalizedParent
    if (isRootPath(normalizedParent, separator)) {
        return normalizedParent + normalizedChild
    }

    return normalizedParent.trimEnd('/', '\\') + separator + normalizedChild
}

internal fun buildSyncRenamePath(
    path: String,
    isDirectory: Boolean,
    occupied: Set<String>,
    separator: String,
): String {
    val normalizedOccupied = occupied.mapTo(mutableSetOf()) { item ->
        normalizePathForCompare(item, separator)
    }
    var candidate = normalizePathForCompare(path, separator)
    var index = 1
    while (normalizedOccupied.contains(normalizePathForCompare(candidate, separator))) {
        val parent = parentPathOf(path, separator)
        val fileName = fileNameOf(path, separator)
        val (base, ext) = if (isDirectory) {
            fileName to ""
        } else {
            splitFileNameAndExt(fileName)
        }
        candidate = joinPath(parent, "$base($index)$ext", separator)
        index++
    }
    return candidate
}

internal fun syncTargetInsideSourcePath(
    sourcePath: String,
    targetPath: String,
    separator: String,
): Boolean {
    val normalizedSource = normalizePathForCompare(sourcePath, separator)
    val normalizedTarget = normalizePathForCompare(targetPath, separator)
    if (normalizedSource == normalizedTarget) return false
    val prefix = if (isRootPath(normalizedSource, separator)) {
        normalizedSource
    } else {
        normalizedSource + separator
    }
    return normalizedTarget.startsWith(prefix)
}

private fun sanitizeSyncMessage(rawMessage: String?): String {
    if (rawMessage.isNullOrBlank()) return ""

    var message = rawMessage.orEmpty()
    val sensitivePatterns = listOf(
        Regex("(?i)(password\\s*[:=]\\s*)([^\\s,;]+)"),
        Regex("(?i)(token\\s*[:=]\\s*)([^\\s,;]+)"),
        Regex("(?i)(authorization\\s*[:=]\\s*)([^\\s,;]+)"),
    )

    sensitivePatterns.forEach { pattern ->
        message = pattern.replace(message) { match ->
            val prefix = match.groupValues.getOrElse(1) { "" }
            prefix + "***"
        }
    }

    return message
}

private fun isNotFoundMessage(message: String?): Boolean {
    if (message.isNullOrBlank()) return false
    val text = message.lowercase()
    return text.contains("not found") ||
            text.contains("no such") ||
            text.contains("does not exist") ||
            text.contains("不存在") ||
            text.contains("找不到") ||
            text.contains("enoent") ||
            text.contains("404")
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SyncTask(
    @EncodeDefault val id: Long,
    @EncodeDefault val name: String,
    @EncodeDefault val enabled: Boolean = true,
    @EncodeDefault val sourceType: SyncEndpointType,
    @EncodeDefault val sourceRef: String = "",
    @EncodeDefault val sourcePath: String,
    @EncodeDefault val targetType: SyncEndpointType,
    @EncodeDefault val targetRef: String = "",
    @EncodeDefault val targetPath: String,
    @EncodeDefault val includeSubdirectories: Boolean = true,
    @EncodeDefault val includeEmptyDirectories: Boolean = true,
    @EncodeDefault val filterRaw: String = "",
    @EncodeDefault val conflictPolicy: SyncConflictPolicy = SyncConflictPolicy.Replace,
    @EncodeDefault val retryLimit: Int = 1,
    @EncodeDefault val timeoutSeconds: Int = 600,
    @EncodeDefault val concurrency: Int = 1,
    @EncodeDefault val scheduleType: SyncScheduleType = SyncScheduleType.Manual,
    @EncodeDefault val intervalMinutes: Long = 0,
    @EncodeDefault val cron: String = "",
    @EncodeDefault val lastRunAt: Long = 0,
    @EncodeDefault val nextRunAt: Long = 0,
    @EncodeDefault val lastStatus: SyncRunStatus = SyncRunStatus.Idle,
    @EncodeDefault val lastMessage: String = "",
    @EncodeDefault val createdAt: Long = nowMillis(),
    @EncodeDefault val updatedAt: Long = nowMillis(),
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SyncRunItem(
    @EncodeDefault val path: String,
    @EncodeDefault val success: Boolean,
    @EncodeDefault val message: String = "",
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SyncRunRecord(
    @EncodeDefault val runId: Long,
    @EncodeDefault val taskId: Long,
    @EncodeDefault val trigger: String,
    @EncodeDefault val startedAt: Long,
    @EncodeDefault val endedAt: Long,
    @EncodeDefault val status: SyncRunStatus,
    @EncodeDefault val totalCount: Int,
    @EncodeDefault val successCount: Int,
    @EncodeDefault val failureCount: Int,
    @EncodeDefault val message: String = "",
    @EncodeDefault val items: List<SyncRunItem> = emptyList(),
)

data class SyncEndpoint(
    val type: SyncEndpointType,
    val ref: String,
    val label: String,
    val canRead: Boolean = true,
    val canWrite: Boolean = true,
)

private data class SyncSourceFileEntry(
    val relativePath: String,
    val file: FileSimpleInfo,
)

private data class SyncSourceSnapshot(
    val files: List<SyncSourceFileEntry>,
    val directories: List<String>,
)

private data class SyncTargetSnapshot(
    val rootInfo: FileSimpleInfo?,
    val filesByRelative: MutableMap<String, FileSimpleInfo>,
    val filesByAbsolute: MutableMap<String, FileSimpleInfo>,
    val directoryPaths: MutableSet<String>,
    val occupiedPaths: MutableSet<String>,
)

private data class SyncExecutionSummary(
    val status: SyncRunStatus,
    val successCount: Int,
    val failureCount: Int,
    val message: String,
    val items: List<SyncRunItem>,
)

class SyncState(
    private val database: FileManagerDatabase,
) : KoinComponent {
    private val fileState by inject<FileState>()
    private val deviceState by inject<DeviceState>()
    private val networkState by inject<NetworkState>()
    private val taskState by inject<TaskState>()

    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainScope = MainScope()
    private val runLocks = mutableMapOf<Long, Mutex>()
    private val runningOperationTasks = mutableMapOf<Long, Task>()

    val tasks = androidx.compose.runtime.mutableStateListOf<SyncTask>()
    val runHistory = androidx.compose.runtime.mutableStateMapOf<Long, List<SyncRunRecord>>()

    var revision by mutableIntStateOf(0)
        private set

    init {
        mainScope.launch {
            loadTasks()
        }
        startScheduler()
    }

    private fun notifyChanged() {
        revision++
    }

    private fun normalizePath(path: String): String {
        return path.trim().ifBlank { PathUtils.getPathSeparator() }
    }

    fun availableEndpoints(): List<SyncEndpoint> {
        val result = mutableListOf<SyncEndpoint>()
        result.add(
            SyncEndpoint(
                type = SyncEndpointType.Local,
                ref = "",
                label = "本地",
                canRead = true,
                canWrite = true,
            )
        )
        result.addAll(
            deviceState.devices.map { item ->
                val permission = item.menuPermission
                SyncEndpoint(
                    type = SyncEndpointType.Device,
                    ref = item.id,
                    label = item.name,
                    canRead = permission.copy,
                    canWrite = permission.paste,
                )
            }
        )
        result.addAll(
            networkState.entries.map { entry ->
                val network = entry.network
                val permission = network.menuPermission
                val label = "${network.name} (${network.protocol})"
                SyncEndpoint(
                    type = SyncEndpointType.Network,
                    ref = network.buildProtocolId(),
                    label = label,
                    canRead = permission.copy,
                    canWrite = permission.paste,
                )
            }
        )
        return result
    }

    private fun endpointReadWrite(type: SyncEndpointType, ref: String): Pair<Boolean, Boolean>? {
        return when (type) {
            SyncEndpointType.Local -> true to true
            SyncEndpointType.Device -> {
                val permission = deviceState.devices.firstOrNull { item -> item.id == ref }?.menuPermission
                if (permission == null) null else permission.copy to permission.paste
            }

            SyncEndpointType.Network -> {
                val permission = networkState.networks.firstOrNull { item -> item.buildProtocolId() == ref }?.menuPermission
                if (permission == null) null else permission.copy to permission.paste
            }
        }
    }

    private fun endpointSeparatorForValidation(type: SyncEndpointType, ref: String): String {
        return when (type) {
            SyncEndpointType.Local -> PathUtils.getPathSeparator()
            SyncEndpointType.Device -> {
                deviceState.devices.firstOrNull { item -> item.id == ref }?.pathSeparator ?: PathUtils.getPathSeparator()
            }

            SyncEndpointType.Network -> {
                networkState.networks.firstOrNull { item -> item.buildProtocolId() == ref }?.pathSeparator ?: "/"
            }
        }
    }

    fun validateTask(
        name: String,
        sourceType: SyncEndpointType,
        sourceRef: String,
        sourcePath: String,
        targetType: SyncEndpointType,
        targetRef: String,
        targetPath: String,
        strictEndpointAvailability: Boolean = true,
    ): String? {
        if (name.isBlank()) return "任务名称不能为空"
        if (sourcePath.isBlank()) return "来源路径不能为空"
        if (targetPath.isBlank()) return "目标路径不能为空"
        if (sourceType != SyncEndpointType.Local && sourceRef.isBlank()) return "请选择来源端点"
        if (targetType != SyncEndpointType.Local && targetRef.isBlank()) return "请选择目标端点"

        val normalizedSourcePath = normalizePath(sourcePath)
        val normalizedTargetPath = normalizePath(targetPath)
        if (
            sourceType == targetType &&
            sourceRef == targetRef &&
            normalizedSourcePath == normalizedTargetPath
        ) {
            return "来源与目标不能相同"
        }
        if (sourceType == targetType && sourceRef == targetRef) {
            val separator = endpointSeparatorForValidation(sourceType, sourceRef)
            if (syncTargetInsideSourcePath(normalizedSourcePath, normalizedTargetPath, separator)) {
                return "目标路径不能位于来源目录内"
            }
        }

        if (strictEndpointAvailability) {
            if (sourceType == SyncEndpointType.Device && deviceState.devices.none { item -> item.id == sourceRef }) {
                return "来源设备不存在或未连接"
            }
            if (targetType == SyncEndpointType.Device && deviceState.devices.none { item -> item.id == targetRef }) {
                return "目标设备不存在或未连接"
            }
            if (sourceType == SyncEndpointType.Network && networkState.networks.none { it.buildProtocolId() == sourceRef }) {
                return "来源网络盘不存在"
            }
            if (targetType == SyncEndpointType.Network && networkState.networks.none { it.buildProtocolId() == targetRef }) {
                return "目标网络盘不存在"
            }

            val sourceReadWrite = endpointReadWrite(sourceType, sourceRef)
                ?: return "来源端点不可用"
            val targetReadWrite = endpointReadWrite(targetType, targetRef)
                ?: return "目标端点不可用"

            if (!sourceReadWrite.first) return "来源端点不支持读取"
            if (!targetReadWrite.second) return "目标端点不支持写入"
        }

        return null
    }

    @OptIn(ExperimentalTime::class)
    suspend fun createOrUpdateTask(task: SyncTask): Result<SyncTask> {
        val error = validateTask(
            name = task.name,
            sourceType = task.sourceType,
            sourceRef = task.sourceRef,
            sourcePath = task.sourcePath,
            targetType = task.targetType,
            targetRef = task.targetRef,
            targetPath = task.targetPath,
            strictEndpointAvailability = task.id <= 0L,
        )
        if (error != null) {
            return Result.failure(IllegalArgumentException(error))
        }

        val now = nowMillis()
        val normalized = task.copy(
            id = task.id.coerceAtLeast(0L),
            sourcePath = normalizePath(task.sourcePath),
            targetPath = normalizePath(task.targetPath),
            createdAt = if (task.createdAt > 0L) task.createdAt else now,
            updatedAt = now,
            nextRunAt = computeNextRun(task.copy(updatedAt = now), now),
        )

        val saved = if (normalized.id > 0L) {
            updateTaskToDatabase(normalized)
            normalized
        } else {
            val insertedId = insertTaskToDatabase(normalized)
            if (insertedId <= 0L) {
                return Result.failure(IllegalStateException("任务保存失败"))
            }
            normalized.copy(id = insertedId)
        }

        replaceOrAddTask(saved)
        notifyChanged()
        return Result.success(saved)
    }

    @OptIn(ExperimentalTime::class)
    fun newTaskTemplate(): SyncTask {
        val now = nowMillis()
        return SyncTask(
            id = 0,
            name = "",
            sourceType = SyncEndpointType.Local,
            sourceRef = "",
            sourcePath = PathUtils.getHomePath(),
            targetType = SyncEndpointType.Local,
            targetRef = "",
            targetPath = PathUtils.getHomePath(),
            createdAt = now,
            updatedAt = now,
        )
    }

    fun getTask(taskId: Long): SyncTask? {
        return tasks.firstOrNull { item -> item.id == taskId }
    }

    fun duplicateTask(taskId: Long) {
        val source = getTask(taskId) ?: return
        val now = nowMillis()
        val duplicate = source.copy(
            id = 0,
            name = "${source.name}-副本",
            lastRunAt = 0,
            nextRunAt = 0,
            lastStatus = SyncRunStatus.Idle,
            lastMessage = "",
            createdAt = now,
            updatedAt = now,
        )

        mainScope.launch {
            createOrUpdateTask(duplicate)
        }
    }

    fun deleteTask(taskId: Long) {
        tasks.removeAll { item -> item.id == taskId }
        runHistory.remove(taskId)
        runLocks.remove(taskId)
        runningOperationTasks.remove(taskId)
        deleteTaskFromDatabaseAsync(taskId)
        notifyChanged()
    }

    fun updateEnabled(taskId: Long, enabled: Boolean) {
        val index = tasks.indexOfFirst { item -> item.id == taskId }
        if (index < 0) return

        val current = tasks[index]
        val now = nowMillis()
        tasks[index] = current.copy(
            enabled = enabled,
            updatedAt = now,
            nextRunAt = computeNextRun(current.copy(enabled = enabled), now)
        )
        updateTaskToDatabaseAsync(tasks[index])
        notifyChanged()
    }

    fun updateSchedule(
        taskId: Long,
        scheduleType: SyncScheduleType,
        intervalMinutes: Long,
        cron: String,
    ) {
        val index = tasks.indexOfFirst { item -> item.id == taskId }
        if (index < 0) return

        val current = tasks[index]
        val now = nowMillis()
        val interval = intervalMinutes.coerceAtLeast(0)
        tasks[index] = current.copy(
            scheduleType = scheduleType,
            intervalMinutes = interval,
            cron = cron,
            updatedAt = now,
            nextRunAt = computeNextRun(
                current.copy(
                    scheduleType = scheduleType,
                    intervalMinutes = interval,
                    cron = cron,
                    updatedAt = now,
                ),
                now
            )
        )
        updateTaskToDatabaseAsync(tasks[index])
        notifyChanged()
    }

    private fun computeNextRun(task: SyncTask, now: Long = nowMillis()): Long {
        if (!task.enabled) return 0
        return when (task.scheduleType) {
            SyncScheduleType.Manual -> 0
            SyncScheduleType.Interval -> {
                val minutes = task.intervalMinutes.coerceAtLeast(1)
                now + minutes * 60_000L
            }
        }
    }

    fun recordsFor(taskId: Long): List<SyncRunRecord> {
        return runHistory[taskId].orEmpty()
    }

    fun getRunRecord(taskId: Long, runId: Long): SyncRunRecord? {
        return runHistory[taskId].orEmpty().firstOrNull { item -> item.runId == runId }
    }

    fun runNow(taskId: Long) {
        val task = getTask(taskId) ?: return
        scope.launch {
            runTaskInternal(task, trigger = "manual")
        }
    }

    fun retryFailedItems(taskId: Long, runId: Long) {
        val record = getRunRecord(taskId, runId) ?: return
        if (record.failureCount <= 0) return
        runNow(taskId)
    }

    fun cancelActiveRun(taskId: Long) {
        val operationTask = runningOperationTasks[taskId]
        if (operationTask != null) {
            taskState.requestCancel(operationTask, "用户取消同步")
        }

        val index = tasks.indexOfFirst { item -> item.id == taskId }
        if (index < 0) return

        val task = tasks[index]
        if (task.lastStatus == SyncRunStatus.Running || task.lastStatus == SyncRunStatus.Queued) {
            tasks[index] = task.copy(
                lastStatus = SyncRunStatus.Canceled,
                lastMessage = "已取消",
                updatedAt = nowMillis(),
                nextRunAt = computeNextRun(task),
            )
            updateTaskToDatabaseAsync(tasks[index])
            notifyChanged()
        }
    }

    private suspend fun runTaskInternal(task: SyncTask, trigger: String) {
        val lock = runLocks.getOrPut(task.id) { Mutex() }
        if (!lock.tryLock()) {
            updateTaskStatus(task.id, SyncRunStatus.Queued, "任务已在运行，忽略重复触发")
            return
        }

        val operationTask = createOperationTask(task)
        runningOperationTasks[task.id] = operationTask
        taskState.addOrUpdate(operationTask)

        try {
            val current = getTask(task.id) ?: return
            updateTaskStatus(current.id, SyncRunStatus.Running, "同步执行中")
            val record = executeTask(current, trigger, operationTask)
            onTaskFinished(current, record)
            finalizeOperationTask(operationTask, record)
        } finally {
            runningOperationTasks.remove(task.id)
            taskState.clearSignals(operationTask.key)
            lock.unlock()
        }
    }

    private fun createOperationTask(task: SyncTask): Task {
        return Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            values = mapOf("path" to task.sourcePath),
            protocol = toProtocol(task.sourceType),
            protocolId = task.sourceRef,
        )
    }

    private fun finalizeOperationTask(operationTask: Task, record: SyncRunRecord) {
        when (record.status) {
            SyncRunStatus.Success -> {
                taskState.delete(operationTask)
            }

            SyncRunStatus.PartialSuccess,
            SyncRunStatus.Failure,
            SyncRunStatus.Canceled,
            SyncRunStatus.Queued,
            SyncRunStatus.Running,
            SyncRunStatus.Idle,
            -> {
                val message = when (record.status) {
                    SyncRunStatus.Canceled -> "同步已取消"
                    else -> record.message
                }
                taskState.putResult(operationTask, "sync_result", message)
                taskState.updateStatus(operationTask, StatusEnum.FAILURE)
            }
        }
    }

    private suspend fun updateTaskStatus(taskId: Long, status: SyncRunStatus, message: String) {
        var updatedTask: SyncTask? = null
        withContext(Dispatchers.Main) {
            val index = tasks.indexOfFirst { item -> item.id == taskId }
            if (index < 0) return@withContext

            val task = tasks[index]
            val nextTask = task.copy(
                lastStatus = status,
                lastMessage = message,
                updatedAt = nowMillis(),
            )
            updatedTask = nextTask
            tasks[index] = nextTask
            notifyChanged()
        }

        updatedTask?.let { task ->
            updateTaskToDatabase(task)
        }
    }

    private suspend fun ensureOperationRunning(taskKey: Long) {
        if (!taskState.awaitIfPaused(taskKey)) {
            throw CancellationException("任务已取消")
        }
        if (taskState.isTaskCancelled(taskKey)) {
            throw CancellationException("任务已取消")
        }
    }

    private fun endpointSeparator(type: SyncEndpointType, desk: DiskBase): String {
        return when (type) {
            SyncEndpointType.Local -> PathUtils.getPathSeparator()
            SyncEndpointType.Device -> (desk as? Device)?.pathSeparator ?: PathUtils.getPathSeparator()
            SyncEndpointType.Network -> (desk as? Network)?.pathSeparator ?: "/"
        }
    }

    private fun wrapReadResult(
        result: Result<FileSimpleInfo>,
        protocol: FileProtocol,
        protocolId: String,
    ): Result<FileSimpleInfo?> {
        if (result.isSuccess) {
            val info = result.getOrThrow().withCopy(protocol = protocol, protocolId = protocolId)
            return Result.success(info)
        }

        val error = result.exceptionOrNull()
        if (isNotFoundMessage(error?.message)) {
            return Result.success(null)
        }

        return Result.failure(error ?: IllegalStateException("读取路径失败"))
    }

    private suspend fun readNetworkPathInfo(
        access: NetworkAccess,
        protocolId: String,
        path: String,
        separator: String,
    ): Result<FileSimpleInfo?> {
        if (isRootPath(path, separator)) {
            return Result.success(
                FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    isDirectory = true,
                    protocol = FileProtocol.Network,
                    protocolId = protocolId,
                )
            )
        }

        val parent = parentPathOf(path, separator)
        val name = fileNameOf(path, separator)
        val listResult = access.getList(parent)
        if (listResult.isFailure) {
            val error = listResult.exceptionOrNull()
            if (isNotFoundMessage(error?.message)) {
                return Result.success(null)
            }
            return Result.failure(error ?: IllegalStateException("读取网络路径失败"))
        }

        val list = listResult.getOrDefault(emptyList())
        val match = list.firstOrNull { item ->
            normalizePathForCompare(item.path, separator) == path || item.name == name
        }

        return Result.success(match?.withCopy(protocol = FileProtocol.Network, protocolId = protocolId))
    }

    private suspend fun readPathInfo(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        path: String,
    ): Result<FileSimpleInfo?> {
        val separator = endpointSeparator(type, desk)
        val normalized = normalizePathForCompare(path, separator)

        return when (type) {
            SyncEndpointType.Local -> {
                wrapReadResult(FileUtils.getFile(normalized), FileProtocol.Local, "")
            }

            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                wrapReadResult(device.files.get(normalized), FileProtocol.Device, ref)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                readNetworkPathInfo(network, ref, normalized, separator)
            }
        }
    }

    private suspend fun listChildren(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        path: String,
    ): Result<List<FileSimpleInfo>> {
        val result = when (type) {
            SyncEndpointType.Local -> PathUtils.getFileAndFolder(path)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                device.paths.getList(path)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                network.getList(path)
            }
        }

        if (result.isFailure) {
            val error = result.exceptionOrNull() ?: IllegalStateException("读取目录失败")
            if (error is EmptyDataException) {
                return Result.success(emptyList())
            }
            return Result.failure(error)
        }

        val protocol = toProtocol(type)
        val list = result.getOrDefault(emptyList()).map { item ->
            item.withCopy(
                protocol = protocol,
                protocolId = ref,
            )
        }
        return Result.success(list)
    }

    private suspend fun createDirectory(
        type: SyncEndpointType,
        desk: DiskBase,
        path: String,
    ): Result<Boolean> {
        val separator = endpointSeparator(type, desk)
        val normalized = normalizePathForCompare(path, separator)

        return when (type) {
            SyncEndpointType.Local -> FileUtils.createFolder(normalized)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                device.paths.createDirectory(normalized)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                if (isRootPath(normalized, separator)) {
                    Result.success(true)
                } else {
                    val parent = parentPathOf(normalized, separator)
                    val name = fileNameOf(normalized, separator)
                    if (name.isBlank()) {
                        Result.success(true)
                    } else {
                        network.createFolder(parent, name)
                    }
                }
            }
        }
    }

    private suspend fun deletePath(
        type: SyncEndpointType,
        desk: DiskBase,
        path: String,
        isDirectory: Boolean,
    ): Result<Boolean> {
        return when (type) {
            SyncEndpointType.Local -> FileUtils.deleteFile(path)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                if (isDirectory) {
                    device.paths.deleteDirectory(path)
                } else {
                    val result = device.files.delete(listOf(path))
                    if (result.isFailure) {
                        Result.failure(result.exceptionOrNull() ?: IllegalStateException("删除失败"))
                    } else {
                        val value = result.getOrDefault(emptyList()).firstOrNull()?.getOrDefault(false) ?: true
                        Result.success(value)
                    }
                }
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                network.delete(path, isDirectory)
            }
        }
    }

    private suspend fun ensureDirectoryExists(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        path: String,
        knownDirectories: MutableSet<String>,
        occupiedPaths: MutableSet<String>,
    ): Result<Boolean> {
        val separator = endpointSeparator(type, desk)
        val normalized = normalizePathForCompare(path, separator)

        if (normalized.isBlank()) return Result.success(true)
        if (isRootPath(normalized, separator)) {
            knownDirectories.add(normalized)
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        if (knownDirectories.contains(normalized)) {
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        val existsResult = readPathInfo(type, ref, desk, normalized)
        if (existsResult.isFailure) {
            return Result.failure(existsResult.exceptionOrNull() ?: IllegalStateException("读取目录失败"))
        }

        val existing = existsResult.getOrNull()
        if (existing?.isDirectory == true) {
            knownDirectories.add(normalized)
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        if (existing != null && !existing.isDirectory) {
            val deleteResult = deletePath(type, desk, normalized, false)
            if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                val error = deleteResult.exceptionOrNull() ?: IllegalStateException("目标路径与目录冲突")
                return Result.failure(error)
            }
        }

        val parent = parentPathOf(normalized, separator)
        if (parent != normalized) {
            val parentResult = ensureDirectoryExists(
                type = type,
                ref = ref,
                desk = desk,
                path = parent,
                knownDirectories = knownDirectories,
                occupiedPaths = occupiedPaths,
            )
            if (parentResult.isFailure) {
                return parentResult
            }
        }

        val createResult = createDirectory(type, desk, normalized)
        if (createResult.isFailure) {
            return Result.failure(createResult.exceptionOrNull() ?: IllegalStateException("创建目录失败"))
        }

        knownDirectories.add(normalized)
        occupiedPaths.add(normalized)
        return Result.success(createResult.getOrDefault(true))
    }

    private fun appendRunItem(
        items: MutableList<SyncRunItem>,
        path: String,
        success: Boolean,
        message: String,
    ) {
        if (items.size >= RUN_ITEM_LIMIT) return
        items.add(
            SyncRunItem(
                path = path,
                success = success,
                message = sanitizeSyncMessage(message),
            )
        )
    }

    private suspend fun copyWithRetries(
        task: SyncTask,
        operationTask: Task,
        sourceDesk: DiskBase,
        targetDesk: DiskBase,
        sourceFile: FileSimpleInfo,
        destinationPath: String,
    ): Result<Boolean> {
        val attempts = task.retryLimit.coerceAtLeast(0) + 1
        var lastError: Throwable? = null

        val source = sourceFile.withCopy(
            protocol = toProtocol(task.sourceType),
            protocolId = task.sourceRef,
        )
        val destination = sourceFile.withCopy(
            path = destinationPath,
            protocol = toProtocol(task.targetType),
            protocolId = task.targetRef,
        )
        taskState.putResult(operationTask, destinationPath, "开始同步")

        repeat(attempts) { index ->
            ensureOperationRunning(operationTask.key)

            if (index > 0) {
                taskState.putResult(operationTask, destinationPath, "重试中(${index + 1}/$attempts)")
            }

            val result = try {
                withTimeout(task.timeoutSeconds.coerceAtLeast(1) * 1000L) {
                    fileState.runCopyAcrossEndpoints(
                        task = operationTask,
                        src = source,
                        dest = destination,
                        sourceDesk = sourceDesk,
                        targetDesk = targetDesk,
                    )
                }
            } catch (_: TimeoutCancellationException) {
                Result.failure(IllegalStateException("同步超时(${task.timeoutSeconds}s)"))
            }

            if (result.isSuccess && result.getOrDefault(false)) {
                taskState.putResult(operationTask, destinationPath, "同步完成")
                return Result.success(true)
            }

            val error = result.exceptionOrNull()
            if (error is CancellationException && taskState.isTaskCancelled(operationTask.key)) {
                return Result.failure(error)
            }

            lastError = error ?: IllegalStateException("复制失败")
            if (index < attempts - 1) {
                delay(200L)
            }
        }

        return Result.failure(lastError ?: IllegalStateException("复制失败"))
    }

    private suspend fun collectSourceSnapshot(
        task: SyncTask,
        sourceDesk: DiskBase,
        sourceRoot: FileSimpleInfo,
        filters: List<String>,
    ): Result<SyncSourceSnapshot> {
        if (!sourceRoot.isDirectory) {
            val relative = fileNameOf(
                sourceRoot.path,
                endpointSeparator(task.sourceType, sourceDesk),
            )
            return if (syncFilterMatches(relative, sourceRoot.name, filters)) {
                Result.success(SyncSourceSnapshot(files = emptyList(), directories = emptyList()))
            } else {
                Result.success(
                    SyncSourceSnapshot(
                        files = listOf(SyncSourceFileEntry(relativePath = relative, file = sourceRoot)),
                        directories = emptyList(),
                    )
                )
            }
        }

        val files = mutableListOf<SyncSourceFileEntry>()
        val directories = mutableListOf<String>()

        val queue = ArrayDeque<Pair<String, String>>()
        queue.addLast(sourceRoot.path to "")

        while (queue.isNotEmpty()) {
            val (currentPath, relativePrefix) = queue.removeFirst()
            val listResult = listChildren(
                type = task.sourceType,
                ref = task.sourceRef,
                desk = sourceDesk,
                path = currentPath,
            )
            if (listResult.isFailure) {
                return Result.failure(
                    listResult.exceptionOrNull() ?: IllegalStateException("读取来源目录失败")
                )
            }

            val children = listResult.getOrDefault(emptyList())
            for (child in children) {
                val relativePath = if (relativePrefix.isBlank()) {
                    child.name
                } else {
                    "$relativePrefix/${child.name}"
                }

                if (syncFilterMatches(relativePath, child.name, filters)) {
                    continue
                }

                if (child.isDirectory) {
                    if (task.includeSubdirectories) {
                        directories.add(relativePath)
                        queue.addLast(child.path to relativePath)
                    }
                } else {
                    files.add(SyncSourceFileEntry(relativePath = relativePath, file = child))
                }
            }

            if (!task.includeSubdirectories) {
                queue.clear()
            }
        }

        val directoryList = if (task.includeEmptyDirectories) {
            directories
        } else {
            directories.filter { dirPath ->
                files.any { entry -> entry.relativePath.startsWith("$dirPath/") }
            }
        }

        return Result.success(
            SyncSourceSnapshot(
                files = files.sortedBy { item -> item.relativePath },
                directories = directoryList.sortedBy { item -> item.length },
            )
        )
    }

    private suspend fun collectTargetSnapshot(
        task: SyncTask,
        targetDesk: DiskBase,
        targetRootPath: String,
    ): Result<SyncTargetSnapshot> {
        val filesByRelative = mutableMapOf<String, FileSimpleInfo>()
        val filesByAbsolute = mutableMapOf<String, FileSimpleInfo>()
        val directoryPaths = mutableSetOf<String>()
        val occupiedPaths = mutableSetOf<String>()

        val targetSeparator = endpointSeparator(task.targetType, targetDesk)
        val rootResult = readPathInfo(task.targetType, task.targetRef, targetDesk, targetRootPath)
        if (rootResult.isFailure) {
            return Result.failure(rootResult.exceptionOrNull() ?: IllegalStateException("读取目标路径失败"))
        }

        val rootInfo = rootResult.getOrNull()
        if (rootInfo != null) {
            val rootAbsolute = normalizePathForCompare(rootInfo.path, targetSeparator)
            occupiedPaths.add(rootAbsolute)
            if (rootInfo.isDirectory) {
                directoryPaths.add(rootAbsolute)
            } else {
                filesByAbsolute[rootAbsolute] = rootInfo
            }
        }

        if (rootInfo?.isDirectory != true) {
            return Result.success(
                SyncTargetSnapshot(
                    rootInfo = rootInfo,
                    filesByRelative = filesByRelative,
                    filesByAbsolute = filesByAbsolute,
                    directoryPaths = directoryPaths,
                    occupiedPaths = occupiedPaths,
                )
            )
        }

        val queue = ArrayDeque<Pair<String, String>>()
        queue.addLast(targetRootPath to "")

        while (queue.isNotEmpty()) {
            val (currentPath, relativePrefix) = queue.removeFirst()
            val listResult = listChildren(
                type = task.targetType,
                ref = task.targetRef,
                desk = targetDesk,
                path = currentPath,
            )
            if (listResult.isFailure) {
                return Result.failure(listResult.exceptionOrNull() ?: IllegalStateException("读取目标目录失败"))
            }

            val children = listResult.getOrDefault(emptyList())
            for (child in children) {
                val relativePath = if (relativePrefix.isBlank()) {
                    child.name
                } else {
                    "$relativePrefix/${child.name}"
                }
                val absolutePath = normalizePathForCompare(child.path, targetSeparator)
                occupiedPaths.add(absolutePath)

                if (child.isDirectory) {
                    directoryPaths.add(absolutePath)
                    if (task.includeSubdirectories) {
                        queue.addLast(child.path to relativePath)
                    }
                } else {
                    filesByRelative[relativePath] = child
                    filesByAbsolute[absolutePath] = child
                }
            }
        }

        return Result.success(
            SyncTargetSnapshot(
                rootInfo = rootInfo,
                filesByRelative = filesByRelative,
                filesByAbsolute = filesByAbsolute,
                directoryPaths = directoryPaths,
                occupiedPaths = occupiedPaths,
            )
        )
    }

    private suspend fun executeDirectorySync(
        task: SyncTask,
        sourceDesk: DiskBase,
        targetDesk: DiskBase,
        sourceRoot: FileSimpleInfo,
        sourceSnapshot: SyncSourceSnapshot,
        operationTask: Task,
    ): SyncExecutionSummary {
        val targetSeparator = endpointSeparator(task.targetType, targetDesk)
        var targetRootPath = normalizePathForCompare(task.targetPath, targetSeparator)

        val snapshotResult = collectTargetSnapshot(task, targetDesk, targetRootPath)
        if (snapshotResult.isFailure) {
            val error = snapshotResult.exceptionOrNull()?.message ?: "读取目标路径失败"
            return SyncExecutionSummary(
                status = SyncRunStatus.Failure,
                successCount = 0,
                failureCount = 1,
                message = sanitizeSyncMessage(error),
                items = listOf(SyncRunItem(path = targetRootPath, success = false, message = sanitizeSyncMessage(error))),
            )
        }

        val targetSnapshot = snapshotResult.getOrThrow()
        val items = mutableListOf<SyncRunItem>()

        var successCount = 0
        var failureCount = 0
        var canceled = false

        if (targetSnapshot.rootInfo != null && !targetSnapshot.rootInfo.isDirectory) {
            when (task.conflictPolicy) {
                SyncConflictPolicy.Skip -> {
                    val msg = "目标路径为文件，已按策略跳过"
                    appendRunItem(items, targetRootPath, true, msg)
                    return SyncExecutionSummary(
                        status = SyncRunStatus.Success,
                        successCount = 1,
                        failureCount = 0,
                        message = msg,
                        items = items,
                    )
                }

                SyncConflictPolicy.Rename -> {
                    targetRootPath = buildSyncRenamePath(
                        path = targetRootPath,
                        isDirectory = true,
                        occupied = targetSnapshot.occupiedPaths,
                        separator = targetSeparator,
                    )
                }

                SyncConflictPolicy.Replace -> {
                    val rootAbsolute = normalizePathForCompare(targetSnapshot.rootInfo.path, targetSeparator)
                    val deleteResult = deletePath(
                        type = task.targetType,
                        desk = targetDesk,
                        path = rootAbsolute,
                        isDirectory = false,
                    )
                    if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                        val msg = deleteResult.exceptionOrNull()?.message ?: "无法删除目标冲突文件"
                        appendRunItem(items, rootAbsolute, false, msg)
                        return SyncExecutionSummary(
                            status = SyncRunStatus.Failure,
                            successCount = 0,
                            failureCount = 1,
                            message = sanitizeSyncMessage(msg),
                            items = items,
                        )
                    }

                    targetSnapshot.filesByAbsolute.remove(rootAbsolute)
                    targetSnapshot.occupiedPaths.remove(rootAbsolute)
                    appendRunItem(items, rootAbsolute, true, "已删除冲突文件")
                }
            }
        }

        val ensureRootResult = ensureDirectoryExists(
            type = task.targetType,
            ref = task.targetRef,
            desk = targetDesk,
            path = targetRootPath,
            knownDirectories = targetSnapshot.directoryPaths,
            occupiedPaths = targetSnapshot.occupiedPaths,
        )
        if (ensureRootResult.isFailure) {
            val msg = ensureRootResult.exceptionOrNull()?.message ?: "创建目标根目录失败"
            appendRunItem(items, targetRootPath, false, msg)
            return SyncExecutionSummary(
                status = SyncRunStatus.Failure,
                successCount = 0,
                failureCount = 1,
                message = sanitizeSyncMessage(msg),
                items = items,
            )
        }

        val dirWork = if (task.includeEmptyDirectories) sourceSnapshot.directories.size else 0
        val totalWork = sourceSnapshot.files.size + dirWork
        taskState.putValue(operationTask, "progressMax", totalWork.toString())
        var progress = 0

        if (task.includeEmptyDirectories) {
            for (relativeDir in sourceSnapshot.directories) {
                try {
                    ensureOperationRunning(operationTask.key)
                } catch (_: CancellationException) {
                    canceled = true
                    break
                }

                val targetRelative = relativeDir.replace('/', targetSeparator.first())
                val directoryPath = joinPath(targetRootPath, targetRelative, targetSeparator)
                val ensureDirectoryResult = ensureDirectoryExists(
                    type = task.targetType,
                    ref = task.targetRef,
                    desk = targetDesk,
                    path = directoryPath,
                    knownDirectories = targetSnapshot.directoryPaths,
                    occupiedPaths = targetSnapshot.occupiedPaths,
                )

                if (ensureDirectoryResult.isFailure) {
                    val msg = ensureDirectoryResult.exceptionOrNull()?.message ?: "创建目录失败"
                    appendRunItem(items, directoryPath, false, msg)
                    failureCount++
                } else {
                    appendRunItem(items, directoryPath, true, "目录已就绪")
                    successCount++
                }

                progress++
                taskState.putValue(operationTask, "progressCur", progress.toString())
            }
        }

        if (!canceled) {
            for (entry in sourceSnapshot.files) {
                try {
                    ensureOperationRunning(operationTask.key)
                } catch (_: CancellationException) {
                    canceled = true
                    break
                }

                val targetRelative = entry.relativePath.replace('/', targetSeparator.first())
                val preferredTargetPath = joinPath(targetRootPath, targetRelative, targetSeparator)
                var finalTargetPath = preferredTargetPath
                val preferredAbsolute = normalizePathForCompare(preferredTargetPath, targetSeparator)

                val existingFile = targetSnapshot.filesByAbsolute[preferredAbsolute]
                val existingDirectory = targetSnapshot.directoryPaths.contains(preferredAbsolute)

                if (existingFile != null && !syncFileChanged(entry.file, existingFile)) {
                    appendRunItem(items, preferredTargetPath, true, "无变更，已跳过")
                    successCount++
                    progress++
                    taskState.putValue(operationTask, "progressCur", progress.toString())
                    continue
                }

                if (existingDirectory || existingFile != null) {
                    when (task.conflictPolicy) {
                        SyncConflictPolicy.Skip -> {
                            appendRunItem(items, preferredTargetPath, true, "存在冲突，已跳过")
                            successCount++
                            progress++
                            taskState.putValue(operationTask, "progressCur", progress.toString())
                            continue
                        }

                        SyncConflictPolicy.Rename -> {
                            finalTargetPath = buildSyncRenamePath(
                                path = preferredTargetPath,
                                isDirectory = false,
                                occupied = targetSnapshot.occupiedPaths,
                                separator = targetSeparator,
                            )
                        }

                        SyncConflictPolicy.Replace -> {
                            if (existingDirectory) {
                                val deleteResult = deletePath(
                                    type = task.targetType,
                                    desk = targetDesk,
                                    path = preferredAbsolute,
                                    isDirectory = true,
                                )
                                if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                                    val msg = deleteResult.exceptionOrNull()?.message ?: "删除冲突目录失败"
                                    appendRunItem(items, preferredTargetPath, false, msg)
                                    failureCount++
                                    progress++
                                    taskState.putValue(operationTask, "progressCur", progress.toString())
                                    continue
                                }
                                targetSnapshot.directoryPaths.remove(preferredAbsolute)
                                targetSnapshot.occupiedPaths.remove(preferredAbsolute)
                            }
                        }
                    }
                }

                val parentPath = parentPathOf(finalTargetPath, targetSeparator)
                val ensureParentResult = ensureDirectoryExists(
                    type = task.targetType,
                    ref = task.targetRef,
                    desk = targetDesk,
                    path = parentPath,
                    knownDirectories = targetSnapshot.directoryPaths,
                    occupiedPaths = targetSnapshot.occupiedPaths,
                )
                if (ensureParentResult.isFailure) {
                    val msg = ensureParentResult.exceptionOrNull()?.message ?: "创建父目录失败"
                    appendRunItem(items, finalTargetPath, false, msg)
                    failureCount++
                    progress++
                    taskState.putValue(operationTask, "progressCur", progress.toString())
                    continue
                }

                taskState.putValue(operationTask, "path", finalTargetPath)
                val copyResult = copyWithRetries(
                    task = task,
                    operationTask = operationTask,
                    sourceDesk = sourceDesk,
                    targetDesk = targetDesk,
                    sourceFile = entry.file,
                    destinationPath = finalTargetPath,
                )

                if (copyResult.isSuccess && copyResult.getOrDefault(false)) {
                    appendRunItem(items, finalTargetPath, true, "同步完成")
                    successCount++
                    val finalAbsolute = normalizePathForCompare(finalTargetPath, targetSeparator)
                    targetSnapshot.occupiedPaths.add(finalAbsolute)
                    targetSnapshot.filesByAbsolute[finalAbsolute] = entry.file.withCopy(
                        path = finalTargetPath,
                        protocol = toProtocol(task.targetType),
                        protocolId = task.targetRef,
                    )
                    if (finalAbsolute == preferredAbsolute) {
                        targetSnapshot.filesByRelative[entry.relativePath] = entry.file.withCopy(
                            path = finalTargetPath,
                            protocol = toProtocol(task.targetType),
                            protocolId = task.targetRef,
                        )
                    }
                } else {
                    val msg = copyResult.exceptionOrNull()?.message ?: "同步失败"
                    appendRunItem(items, finalTargetPath, false, msg)
                    failureCount++
                    taskState.putResult(operationTask, finalTargetPath, sanitizeSyncMessage(msg))
                }

                progress++
                taskState.putValue(operationTask, "progressCur", progress.toString())
            }
        }

        val status = when {
            canceled -> SyncRunStatus.Canceled
            failureCount == 0 -> SyncRunStatus.Success
            successCount > 0 -> SyncRunStatus.PartialSuccess
            else -> SyncRunStatus.Failure
        }

        val message = when (status) {
            SyncRunStatus.Canceled -> "同步已取消"
            SyncRunStatus.Success -> if (successCount == 0) "无变更" else "同步成功"
            SyncRunStatus.PartialSuccess -> "部分成功"
            SyncRunStatus.Failure -> "同步失败"
            else -> "同步完成"
        }

        return SyncExecutionSummary(
            status = status,
            successCount = successCount,
            failureCount = failureCount,
            message = message,
            items = items,
        )
    }

    private suspend fun executeSingleFileSync(
        task: SyncTask,
        sourceDesk: DiskBase,
        targetDesk: DiskBase,
        sourceFile: FileSimpleInfo,
        operationTask: Task,
    ): SyncExecutionSummary {
        val items = mutableListOf<SyncRunItem>()
        val targetSeparator = endpointSeparator(task.targetType, targetDesk)
        val targetRootPath = normalizePathForCompare(task.targetPath, targetSeparator)

        val targetRootResult = readPathInfo(task.targetType, task.targetRef, targetDesk, targetRootPath)
        if (targetRootResult.isFailure) {
            val msg = targetRootResult.exceptionOrNull()?.message ?: "读取目标路径失败"
            appendRunItem(items, targetRootPath, false, msg)
            return SyncExecutionSummary(
                status = SyncRunStatus.Failure,
                successCount = 0,
                failureCount = 1,
                message = sanitizeSyncMessage(msg),
                items = items,
            )
        }

        val targetRootInfo = targetRootResult.getOrNull()
        val knownDirectories = mutableSetOf<String>()
        val occupiedPaths = mutableSetOf<String>()

        if (targetRootInfo != null) {
            val absolute = normalizePathForCompare(targetRootInfo.path, targetSeparator)
            occupiedPaths.add(absolute)
            if (targetRootInfo.isDirectory) {
                knownDirectories.add(absolute)

                val listResult = listChildren(
                    type = task.targetType,
                    ref = task.targetRef,
                    desk = targetDesk,
                    path = targetRootInfo.path,
                )
                if (listResult.isSuccess) {
                    listResult.getOrDefault(emptyList()).forEach { child ->
                        occupiedPaths.add(normalizePathForCompare(child.path, targetSeparator))
                    }
                }
            }
        }

        var preferredTargetPath = if (targetRootInfo?.isDirectory == true) {
            joinPath(targetRootPath, sourceFile.name, targetSeparator)
        } else {
            targetRootPath
        }

        val preferredResult = readPathInfo(task.targetType, task.targetRef, targetDesk, preferredTargetPath)
        if (preferredResult.isFailure) {
            val msg = preferredResult.exceptionOrNull()?.message ?: "读取目标文件失败"
            appendRunItem(items, preferredTargetPath, false, msg)
            return SyncExecutionSummary(
                status = SyncRunStatus.Failure,
                successCount = 0,
                failureCount = 1,
                message = sanitizeSyncMessage(msg),
                items = items,
            )
        }

        val existing = preferredResult.getOrNull()
        var finalTargetPath = preferredTargetPath

        if (existing != null && !existing.isDirectory && !syncFileChanged(sourceFile, existing)) {
            appendRunItem(items, preferredTargetPath, true, "无变更，已跳过")
            return SyncExecutionSummary(
                status = SyncRunStatus.Success,
                successCount = 1,
                failureCount = 0,
                message = "无变更",
                items = items,
            )
        }

        if (existing != null) {
            when (task.conflictPolicy) {
                SyncConflictPolicy.Skip -> {
                    appendRunItem(items, preferredTargetPath, true, "存在冲突，已跳过")
                    return SyncExecutionSummary(
                        status = SyncRunStatus.Success,
                        successCount = 1,
                        failureCount = 0,
                        message = "冲突已跳过",
                        items = items,
                    )
                }

                SyncConflictPolicy.Rename -> {
                    finalTargetPath = buildSyncRenamePath(
                        path = preferredTargetPath,
                        isDirectory = false,
                        occupied = occupiedPaths,
                        separator = targetSeparator,
                    )
                }

                SyncConflictPolicy.Replace -> {
                    if (existing.isDirectory) {
                        val deleteResult = deletePath(
                            type = task.targetType,
                            desk = targetDesk,
                            path = preferredTargetPath,
                            isDirectory = true,
                        )
                        if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                            val msg = deleteResult.exceptionOrNull()?.message ?: "删除冲突目录失败"
                            appendRunItem(items, preferredTargetPath, false, msg)
                            return SyncExecutionSummary(
                                status = SyncRunStatus.Failure,
                                successCount = 0,
                                failureCount = 1,
                                message = sanitizeSyncMessage(msg),
                                items = items,
                            )
                        }
                    }
                }
            }
        }

        taskState.putValue(operationTask, "progressMax", "1")
        taskState.putValue(operationTask, "progressCur", "0")

        val parent = parentPathOf(finalTargetPath, targetSeparator)
        val ensureParentResult = ensureDirectoryExists(
            type = task.targetType,
            ref = task.targetRef,
            desk = targetDesk,
            path = parent,
            knownDirectories = knownDirectories,
            occupiedPaths = occupiedPaths,
        )
        if (ensureParentResult.isFailure) {
            val msg = ensureParentResult.exceptionOrNull()?.message ?: "创建父目录失败"
            appendRunItem(items, finalTargetPath, false, msg)
            return SyncExecutionSummary(
                status = SyncRunStatus.Failure,
                successCount = 0,
                failureCount = 1,
                message = sanitizeSyncMessage(msg),
                items = items,
            )
        }

        taskState.putValue(operationTask, "path", finalTargetPath)
        val copyResult = copyWithRetries(
            task = task,
            operationTask = operationTask,
            sourceDesk = sourceDesk,
            targetDesk = targetDesk,
            sourceFile = sourceFile,
            destinationPath = finalTargetPath,
        )

        taskState.putValue(operationTask, "progressCur", "1")

        return if (copyResult.isSuccess && copyResult.getOrDefault(false)) {
            appendRunItem(items, finalTargetPath, true, "同步完成")
            SyncExecutionSummary(
                status = SyncRunStatus.Success,
                successCount = 1,
                failureCount = 0,
                message = "同步成功",
                items = items,
            )
        } else {
            val msg = copyResult.exceptionOrNull()?.message ?: "同步失败"
            appendRunItem(items, finalTargetPath, false, msg)
            taskState.putResult(operationTask, finalTargetPath, sanitizeSyncMessage(msg))
            SyncExecutionSummary(
                status = SyncRunStatus.Failure,
                successCount = 0,
                failureCount = 1,
                message = sanitizeSyncMessage(msg),
                items = items,
            )
        }
    }

    @OptIn(ExperimentalTime::class)
    private suspend fun executeTask(
        task: SyncTask,
        trigger: String,
        operationTask: Task,
    ): SyncRunRecord {
        val startedAt = nowMillis()

        val sourceDesk = resolveEndpoint(task.sourceType, task.sourceRef)
            ?: return SyncRunRecord(
                runId = startedAt,
                taskId = task.id,
                trigger = trigger,
                startedAt = startedAt,
                endedAt = nowMillis(),
                status = SyncRunStatus.Failure,
                totalCount = 1,
                successCount = 0,
                failureCount = 1,
                message = "来源端点不可用",
                items = listOf(SyncRunItem(task.sourcePath, false, "来源端点不可用")),
            )

        val targetDesk = resolveEndpoint(task.targetType, task.targetRef)
            ?: return SyncRunRecord(
                runId = startedAt,
                taskId = task.id,
                trigger = trigger,
                startedAt = startedAt,
                endedAt = nowMillis(),
                status = SyncRunStatus.Failure,
                totalCount = 1,
                successCount = 0,
                failureCount = 1,
                message = "目标端点不可用",
                items = listOf(SyncRunItem(task.targetPath, false, "目标端点不可用")),
            )

        return try {
            ensureOperationRunning(operationTask.key)

            val sourceInfoResult = readPathInfo(
                type = task.sourceType,
                ref = task.sourceRef,
                desk = sourceDesk,
                path = task.sourcePath,
            )
            if (sourceInfoResult.isFailure) {
                val message = sourceInfoResult.exceptionOrNull()?.message ?: "读取来源路径失败"
                return SyncRunRecord(
                    runId = startedAt,
                    taskId = task.id,
                    trigger = trigger,
                    startedAt = startedAt,
                    endedAt = nowMillis(),
                    status = SyncRunStatus.Failure,
                    totalCount = 1,
                    successCount = 0,
                    failureCount = 1,
                    message = sanitizeSyncMessage(message),
                    items = listOf(
                        SyncRunItem(
                            path = task.sourcePath,
                            success = false,
                            message = sanitizeSyncMessage(message),
                        )
                    ),
                )
            }

            val sourceRoot = sourceInfoResult.getOrNull()
            if (sourceRoot == null) {
                return SyncRunRecord(
                    runId = startedAt,
                    taskId = task.id,
                    trigger = trigger,
                    startedAt = startedAt,
                    endedAt = nowMillis(),
                    status = SyncRunStatus.Failure,
                    totalCount = 1,
                    successCount = 0,
                    failureCount = 1,
                    message = "来源路径不存在",
                    items = listOf(SyncRunItem(path = task.sourcePath, success = false, message = "来源路径不存在")),
                )
            }
            if (sourceRoot.isDirectory && task.sourceType == task.targetType && task.sourceRef == task.targetRef) {
                val separator = endpointSeparator(task.sourceType, sourceDesk)
                if (syncTargetInsideSourcePath(task.sourcePath, task.targetPath, separator)) {
                    return SyncRunRecord(
                        runId = startedAt,
                        taskId = task.id,
                        trigger = trigger,
                        startedAt = startedAt,
                        endedAt = nowMillis(),
                        status = SyncRunStatus.Failure,
                        totalCount = 1,
                        successCount = 0,
                        failureCount = 1,
                        message = "目标路径不能位于来源目录内",
                        items = listOf(
                            SyncRunItem(
                                path = task.targetPath,
                                success = false,
                                message = "目标路径不能位于来源目录内",
                            )
                        ),
                    )
                }
            }

            val filters = parseSyncFilterPatterns(task.filterRaw)
            val sourceSnapshotResult = collectSourceSnapshot(
                task = task,
                sourceDesk = sourceDesk,
                sourceRoot = sourceRoot,
                filters = filters,
            )
            if (sourceSnapshotResult.isFailure) {
                val message = sourceSnapshotResult.exceptionOrNull()?.message ?: "读取来源目录失败"
                return SyncRunRecord(
                    runId = startedAt,
                    taskId = task.id,
                    trigger = trigger,
                    startedAt = startedAt,
                    endedAt = nowMillis(),
                    status = SyncRunStatus.Failure,
                    totalCount = 1,
                    successCount = 0,
                    failureCount = 1,
                    message = sanitizeSyncMessage(message),
                    items = listOf(
                        SyncRunItem(
                            path = task.sourcePath,
                            success = false,
                            message = sanitizeSyncMessage(message),
                        )
                    ),
                )
            }

            val sourceSnapshot = sourceSnapshotResult.getOrThrow()

            val summary = if (sourceRoot.isDirectory) {
                executeDirectorySync(
                    task = task,
                    sourceDesk = sourceDesk,
                    targetDesk = targetDesk,
                    sourceRoot = sourceRoot,
                    sourceSnapshot = sourceSnapshot,
                    operationTask = operationTask,
                )
            } else {
                val single = sourceSnapshot.files.firstOrNull()?.file ?: sourceRoot
                executeSingleFileSync(
                    task = task,
                    sourceDesk = sourceDesk,
                    targetDesk = targetDesk,
                    sourceFile = single,
                    operationTask = operationTask,
                )
            }

            SyncRunRecord(
                runId = startedAt,
                taskId = task.id,
                trigger = trigger,
                startedAt = startedAt,
                endedAt = nowMillis(),
                status = summary.status,
                totalCount = summary.successCount + summary.failureCount,
                successCount = summary.successCount,
                failureCount = summary.failureCount,
                message = summary.message,
                items = summary.items,
            )
        } catch (_: CancellationException) {
            SyncRunRecord(
                runId = startedAt,
                taskId = task.id,
                trigger = trigger,
                startedAt = startedAt,
                endedAt = nowMillis(),
                status = SyncRunStatus.Canceled,
                totalCount = 1,
                successCount = 0,
                failureCount = 1,
                message = "同步已取消",
                items = listOf(SyncRunItem(task.targetPath, false, "同步已取消")),
            )
        } catch (error: Throwable) {
            val message = sanitizeSyncMessage(error.message ?: "同步异常")
            SyncRunRecord(
                runId = startedAt,
                taskId = task.id,
                trigger = trigger,
                startedAt = startedAt,
                endedAt = nowMillis(),
                status = SyncRunStatus.Failure,
                totalCount = 1,
                successCount = 0,
                failureCount = 1,
                message = message,
                items = listOf(SyncRunItem(task.targetPath, false, message)),
            )
        }
    }

    @OptIn(ExperimentalTime::class)
    private suspend fun onTaskFinished(task: SyncTask, record: SyncRunRecord) {
        var updatedTask: SyncTask? = null
        withContext(Dispatchers.Main) {
            val existing = runHistory[task.id].orEmpty()
            runHistory[task.id] = (listOf(record) + existing).take(RUN_HISTORY_LIMIT)

            val index = tasks.indexOfFirst { item -> item.id == task.id }
            if (index >= 0) {
                val current = tasks[index]
                val now = nowMillis()
                val nextTask = current.copy(
                    lastRunAt = record.endedAt,
                    lastStatus = record.status,
                    lastMessage = record.message,
                    nextRunAt = computeNextRun(current, now),
                    updatedAt = now,
                )
                updatedTask = nextTask
                tasks[index] = nextTask
            }
            notifyChanged()
        }

        updatedTask?.let { taskItem ->
            updateTaskToDatabase(taskItem)
        }
    }

    private fun toProtocol(type: SyncEndpointType): FileProtocol {
        return when (type) {
            SyncEndpointType.Local -> FileProtocol.Local
            SyncEndpointType.Device -> FileProtocol.Device
            SyncEndpointType.Network -> FileProtocol.Network
        }
    }

    private fun resolveEndpoint(type: SyncEndpointType, ref: String): DiskBase? {
        return when (type) {
            SyncEndpointType.Local -> Local()
            SyncEndpointType.Device -> deviceState.devices.firstOrNull { item -> item.id == ref }
            SyncEndpointType.Network -> networkState.networks.firstOrNull { item -> item.buildProtocolId() == ref }
        }
    }

    private fun startScheduler() {
        scope.launch {
            while (true) {
                delay(1_000L)
                val now = nowMillis()
                val dueTasks = tasks.filter { item ->
                    item.enabled &&
                            item.scheduleType == SyncScheduleType.Interval &&
                            item.nextRunAt > 0 &&
                            item.nextRunAt <= now &&
                            item.lastStatus != SyncRunStatus.Running
                }

                dueTasks.forEach { dueTask ->
                    runTaskInternal(dueTask, trigger = "schedule")
                }
            }
        }
    }

    private fun protocolToEndpointType(protocol: FileProtocol): SyncEndpointType? {
        return when (protocol) {
            FileProtocol.Local -> SyncEndpointType.Local
            FileProtocol.Device -> SyncEndpointType.Device
            FileProtocol.Network -> SyncEndpointType.Network
            FileProtocol.Share -> null
        }
    }

    private fun dbTaskToUiTask(item: DbSyncTask): SyncTask? {
        val sourceType = protocolToEndpointType(item.sourceProtocol) ?: return null
        val targetType = protocolToEndpointType(item.targetProtocol) ?: return null
        return SyncTask(
            id = item.id,
            name = item.name,
            enabled = item.enabled,
            sourceType = sourceType,
            sourceRef = item.sourceProtocolId,
            sourcePath = item.sourcePath,
            targetType = targetType,
            targetRef = item.targetProtocolId,
            targetPath = item.targetPath,
            includeSubdirectories = item.includeSubdirectories,
            includeEmptyDirectories = item.includeEmptyDirectories,
            filterRaw = item.filterRaw,
            conflictPolicy = item.conflictPolicy,
            retryLimit = item.retryLimit.toInt(),
            timeoutSeconds = item.timeoutSeconds.toInt(),
            concurrency = item.concurrency.toInt(),
            scheduleType = item.scheduleType,
            intervalMinutes = item.intervalMinutes,
            cron = item.cron,
            lastRunAt = item.lastRunAt,
            nextRunAt = item.nextRunAt,
            lastStatus = item.lastStatus,
            lastMessage = item.lastMessage,
            createdAt = item.createdAt,
            updatedAt = item.updatedAt,
        )
    }

    private fun replaceOrAddTask(task: SyncTask) {
        val index = tasks.indexOfFirst { item -> item.id == task.id }
        if (index >= 0) {
            tasks[index] = task
        } else {
            tasks.add(task)
        }
    }

    private suspend fun insertTaskToDatabase(task: SyncTask): Long {
        return withContext(Dispatchers.Default) {
            database.syncTaskQueries.insert(
                name = task.name,
                enabled = task.enabled,
                sourceProtocol = toProtocol(task.sourceType),
                sourceProtocolId = task.sourceRef,
                sourcePath = task.sourcePath,
                targetProtocol = toProtocol(task.targetType),
                targetProtocolId = task.targetRef,
                targetPath = task.targetPath,
                includeSubdirectories = task.includeSubdirectories,
                includeEmptyDirectories = task.includeEmptyDirectories,
                filterRaw = task.filterRaw,
                conflictPolicy = task.conflictPolicy,
                retryLimit = task.retryLimit.toLong(),
                timeoutSeconds = task.timeoutSeconds.toLong(),
                concurrency = task.concurrency.toLong(),
                scheduleType = task.scheduleType,
                intervalMinutes = task.intervalMinutes,
                cron = task.cron,
                lastRunAt = task.lastRunAt,
                nextRunAt = task.nextRunAt,
                lastStatus = task.lastStatus,
                lastMessage = task.lastMessage,
                createdAt = task.createdAt,
                updatedAt = task.updatedAt,
            ).awaitDatabaseReady()

            val insertedId = database.syncTaskQueries.lastInsertRowId().executeAsOneAwait()
            if (insertedId > 0L) {
                insertedId
            } else {
                database.syncTaskQueries.selectInsertedIdFallback(
                    createdAt = task.createdAt,
                    updatedAt = task.updatedAt,
                    name = task.name,
                    sourceProtocol = toProtocol(task.sourceType),
                    sourceProtocolId = task.sourceRef,
                    sourcePath = task.sourcePath,
                    targetProtocol = toProtocol(task.targetType),
                    targetProtocolId = task.targetRef,
                    targetPath = task.targetPath,
                ).executeAsOneOrNullAwait() ?: 0L
            }
        }
    }

    private suspend fun updateTaskToDatabase(task: SyncTask) {
        if (task.id <= 0L) return
        withContext(Dispatchers.Default) {
            database.syncTaskQueries.updateById(
                name = task.name,
                enabled = task.enabled,
                sourceProtocol = toProtocol(task.sourceType),
                sourceProtocolId = task.sourceRef,
                sourcePath = task.sourcePath,
                targetProtocol = toProtocol(task.targetType),
                targetProtocolId = task.targetRef,
                targetPath = task.targetPath,
                includeSubdirectories = task.includeSubdirectories,
                includeEmptyDirectories = task.includeEmptyDirectories,
                filterRaw = task.filterRaw,
                conflictPolicy = task.conflictPolicy,
                retryLimit = task.retryLimit.toLong(),
                timeoutSeconds = task.timeoutSeconds.toLong(),
                concurrency = task.concurrency.toLong(),
                scheduleType = task.scheduleType,
                intervalMinutes = task.intervalMinutes,
                cron = task.cron,
                lastRunAt = task.lastRunAt,
                nextRunAt = task.nextRunAt,
                lastStatus = task.lastStatus,
                lastMessage = task.lastMessage,
                createdAt = task.createdAt,
                updatedAt = task.updatedAt,
                id = task.id,
            ).awaitDatabaseReady()
        }
    }

    private fun updateTaskToDatabaseAsync(task: SyncTask) {
        scope.launch {
            updateTaskToDatabase(task)
        }
    }

    private suspend fun deleteTaskFromDatabase(taskId: Long) {
        if (taskId <= 0L) return
        withContext(Dispatchers.Default) {
            database.syncTaskQueries.deleteById(taskId).awaitDatabaseReady()
        }
    }

    private fun deleteTaskFromDatabaseAsync(taskId: Long) {
        scope.launch {
            deleteTaskFromDatabase(taskId)
        }
    }

    private suspend fun loadTasks() {
        val reloaded = withContext(Dispatchers.Default) {
            database.syncTaskQueries.selectAll().executeAsListAwait()
                .mapNotNull(::dbTaskToUiTask)
        }

        tasks.clear()
        tasks.addAll(reloaded)
        notifyChanged()
    }

}
