package app.filemanager.ui.state.main

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotApplyConflictException
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import app.filemanager.extensions.formatDuration
import app.filemanager.extensions.formatSpeed
import app.filemanager.utils.LogKit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.math.round
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

internal const val MAX_TASK_VALUE_ENTRIES = 100
internal const val MAX_TASK_RESULT_ENTRIES = 100
internal const val TASK_PATH_VALUE_KEY = "path"
internal const val TASK_PROGRESS_CUR_VALUE_KEY = "progressCur"
internal const val TASK_PROGRESS_MAX_VALUE_KEY = "progressMax"
internal const val TASK_OVERALL_PROGRESS_CUR_VALUE_KEY = "__overall_progress_cur"
internal const val TASK_OVERALL_PROGRESS_MAX_VALUE_KEY = "__overall_progress_max"
internal const val TASK_PROTOCOL_LABEL_VALUE_KEY = "protocolLabel"
internal const val TASK_ENDPOINT_VALUE_KEY = "endpoint"
internal const val TASK_SOURCE_PATH_VALUE_KEY = "sourcePath"
internal const val TASK_TARGET_PATH_VALUE_KEY = "targetPath"
internal const val TRANSIENT_RESULT_PATH_VALUE_KEY = "__transient_result_path"
internal const val TRANSIENT_RESULT_MESSAGE_VALUE_KEY = "__transient_result_message"
internal const val FAILURE_COUNT_VALUE_KEY = "__failure_count"
internal const val FAILURE_FIRST_PATH_VALUE_KEY = "__failure_first_path"
internal const val FAILURE_FIRST_MESSAGE_VALUE_KEY = "__failure_first_message"
internal const val TASK_RUNTIME_PHASE_VALUE_KEY = "__runtime_phase"
internal const val TASK_RUNTIME_STAGE_VALUE_KEY = "__runtime_stage"
internal const val TASK_RUNTIME_QUEUE_CATEGORY_VALUE_KEY = "__runtime_queue_category"
internal const val TASK_RUNTIME_QUEUE_FILE_VALUE_KEY = "__runtime_queue_file"
internal const val TASK_RUNTIME_REMAINING_VALUE_KEY = "__runtime_remaining"
internal const val TASK_RUNTIME_RESUMED_VALUE_KEY = "__runtime_resumed"
internal const val TASK_RUNTIME_METRIC_KIND_VALUE_KEY = "__runtime_metric_kind"
internal const val TASK_RUNTIME_METRIC_COMPLETED_VALUE_KEY = "__runtime_metric_completed"
internal const val TASK_RUNTIME_METRIC_TOTAL_VALUE_KEY = "__runtime_metric_total"
internal const val TASK_RUNTIME_METRIC_SPEED_VALUE_KEY = "__runtime_metric_speed"
internal const val TASK_RUNTIME_METRIC_ETA_MS_VALUE_KEY = "__runtime_metric_eta_ms"
internal const val TASK_RUNTIME_METRIC_STARTED_AT_VALUE_KEY = "__runtime_metric_started_at"
internal const val TASK_RUNTIME_METRIC_UPDATED_AT_VALUE_KEY = "__runtime_metric_updated_at"
internal const val TASK_RUNTIME_PARALLEL_COUNT_VALUE_KEY = "__runtime_parallel_count"
internal const val TASK_RUNTIME_METRIC_KIND_BYTES = "bytes"
internal const val TASK_RUNTIME_METRIC_KIND_ITEMS = "items"
internal val TASK_PROGRESS_PERCENT_REGEX = Regex("""(?:复制|上传|下载|传输)进度\s+([0-9]+(?:\.[0-9]+)?)%""")
internal val COMPLETED_RUNTIME_VALUE_KEYS = setOf(
    TASK_PROGRESS_CUR_VALUE_KEY,
    TASK_PROGRESS_MAX_VALUE_KEY,
    TASK_OVERALL_PROGRESS_CUR_VALUE_KEY,
    TASK_OVERALL_PROGRESS_MAX_VALUE_KEY,
    TASK_PROTOCOL_LABEL_VALUE_KEY,
    TASK_ENDPOINT_VALUE_KEY,
    TASK_SOURCE_PATH_VALUE_KEY,
    TASK_TARGET_PATH_VALUE_KEY,
    TRANSIENT_RESULT_PATH_VALUE_KEY,
    TRANSIENT_RESULT_MESSAGE_VALUE_KEY,
    TASK_RUNTIME_PHASE_VALUE_KEY,
    TASK_RUNTIME_STAGE_VALUE_KEY,
    TASK_RUNTIME_QUEUE_CATEGORY_VALUE_KEY,
    TASK_RUNTIME_QUEUE_FILE_VALUE_KEY,
    TASK_RUNTIME_REMAINING_VALUE_KEY,
    TASK_RUNTIME_RESUMED_VALUE_KEY,
    TASK_RUNTIME_METRIC_KIND_VALUE_KEY,
    TASK_RUNTIME_METRIC_COMPLETED_VALUE_KEY,
    TASK_RUNTIME_METRIC_TOTAL_VALUE_KEY,
    TASK_RUNTIME_METRIC_SPEED_VALUE_KEY,
    TASK_RUNTIME_METRIC_ETA_MS_VALUE_KEY,
    TASK_RUNTIME_METRIC_STARTED_AT_VALUE_KEY,
    TASK_RUNTIME_METRIC_UPDATED_AT_VALUE_KEY,
    TASK_RUNTIME_PARALLEL_COUNT_VALUE_KEY,
)

internal val orderedRuntimeStages = listOf(
    TaskRuntimeStage.COPY,
    TaskRuntimeStage.DELETE_SOURCE,
    TaskRuntimeStage.DELETE,
)


enum class TaskType {
    Copy,
    Move,
    Delete
}


@OptIn(ExperimentalTime::class, ExperimentalSerializationApi::class)
@Serializable
data class Task(
    @ProtoNumber(1) val taskType: TaskType,
    @ProtoNumber(2) val key: Long = Clock.System.now().toEpochMilliseconds() + Random.nextInt(),
    @ProtoNumber(3) val status: StatusEnum,
    // 任务参数
    @ProtoNumber(4) val values: Map<String, String> = emptyMap(),
    // 任务结果
    @ProtoNumber(5) val result: Map<String, String> = emptyMap(),
    @ProtoNumber(6) val protocol: FileProtocol = FileProtocol.Local,
    @ProtoNumber(7) val protocolId: String = "",
    @ProtoNumber(8) val retryEntries: List<TaskRetryEntry> = emptyList(),
    @ProtoNumber(9) val activeResults: Map<String, String> = emptyMap(),
) {
    private fun activeRuntimePhaseText(): String? {
        return when (values[TASK_RUNTIME_PHASE_VALUE_KEY]) {
            "scan" -> "遍历"
            "execute" -> "执行"
            else -> null
        }
    }

    fun runtimePhaseText(): String? = activeRuntimePhaseText()

    fun runtimeStageText(): String? {
        return when (values[TASK_RUNTIME_STAGE_VALUE_KEY]) {
            TaskRuntimeStage.COPY.name -> "复制"
            TaskRuntimeStage.DELETE_SOURCE.name -> "删除源"
            TaskRuntimeStage.DELETE.name -> "删除"
            else -> null
        }
    }

    fun runtimeQueueCategoryText(): String? {
        return when (values[TASK_RUNTIME_QUEUE_CATEGORY_VALUE_KEY]) {
            TaskRuntimeQueueCategory.DIRECTORIES.name -> "目录"
            TaskRuntimeQueueCategory.EMPTY_FILES.name -> "空文件"
            TaskRuntimeQueueCategory.FILES.name -> "文件"
            else -> null
        }
    }

    fun runtimeQueueFile(): String? {
        return values[TASK_RUNTIME_QUEUE_FILE_VALUE_KEY]?.takeIf { item -> item.isNotBlank() }
    }

    fun runtimeRemainingEntries(): Int? {
        return values[TASK_RUNTIME_REMAINING_VALUE_KEY]?.toIntOrNull()
    }

    fun resumedFromRecovery(): Boolean {
        return values[TASK_RUNTIME_RESUMED_VALUE_KEY] == "true"
    }

    fun runtimeMetricSpeedText(): String? {
        val speed = values[TASK_RUNTIME_METRIC_SPEED_VALUE_KEY]?.toDoubleOrNull()
            ?.takeIf { item -> item >= 0.0 }
            ?: return null
        return when (values[TASK_RUNTIME_METRIC_KIND_VALUE_KEY]) {
            TASK_RUNTIME_METRIC_KIND_BYTES -> speed.formatSpeed()
            TASK_RUNTIME_METRIC_KIND_ITEMS -> speed.formatItemsPerSecond()
            else -> null
        }
    }

    fun runtimeMetricRemainingText(): String? {
        return values[TASK_RUNTIME_METRIC_ETA_MS_VALUE_KEY]
            ?.toLongOrNull()
            ?.takeIf { item -> item >= 0L }
            ?.formatDuration()
    }

    fun activeParallelCount(): Int {
        val explicitParallelCount = values[TASK_RUNTIME_PARALLEL_COUNT_VALUE_KEY]
            ?.toIntOrNull()
            ?.coerceAtLeast(0)
        explicitParallelCount?.let { count -> return count }
        return activeResults.count { (_, value) ->
            value.isNotBlank() && !value.isTaskLevelRuntimeStatusMessage()
        }
    }

    @Composable
    fun ToTitle(style: TextStyle = TextStyle.Default) {
        if (status == StatusEnum.SUCCESS) {
            if (failureCount() > 0) {
                return when (taskType) {
                    TaskType.Copy -> Text("复制完成（部分失败）", style = style)
                    TaskType.Move -> Text("移动完成（部分失败）", style = style)
                    TaskType.Delete -> Text("删除完成（部分失败）", style = style)
                }
            }
            return when (taskType) {
                TaskType.Copy -> Text("复制成功", style = style)
                TaskType.Move -> Text("移动成功", style = style)
                TaskType.Delete -> Text("删除成功", style = style)
            }
        }
        if (status == StatusEnum.PAUSE) {
            return when (taskType) {
                TaskType.Copy -> Text("复制暂停中", style = style)
                TaskType.Move -> Text("移动暂停中", style = style)
                TaskType.Delete -> Text("删除暂停中", style = style)
            }
        }
        if (status == StatusEnum.FAILURE) {
            return when (taskType) {
                TaskType.Copy -> Text("复制失败", style = style)
                TaskType.Move -> Text("移动失败", style = style)
                TaskType.Delete -> Text("删除失败", style = style)
            }
        }

        return when (taskType) {
            TaskType.Copy -> Text("复制中", style = style)
            TaskType.Move -> Text("移动中", style = style)
            TaskType.Delete -> Text("删除中", style = style)
        }
    }

    @Composable
    fun ToIcon() {
        when (taskType) {
            TaskType.Copy -> Icon(Icons.Outlined.FileCopy, null)
            TaskType.Move -> Icon(Icons.Default.ContentCut, null)
            TaskType.Delete -> Icon(Icons.Default.Delete, null)
        }
    }

    @Composable
    fun ToStatusIcon() {
        when (status) {
            StatusEnum.SUCCESS -> Icon(
                Icons.Default.CheckCircle,
                null,
                tint = MaterialTheme.colorScheme.primary
            )

            StatusEnum.FAILURE -> Icon(
                Icons.Outlined.ErrorOutline,
                null,
                tint = MaterialTheme.colorScheme.error
            )

            StatusEnum.PAUSE -> Icon(
                Icons.Default.PauseCircle,
                null,
                tint = MaterialTheme.colorScheme.secondary
            )

            StatusEnum.LOADING -> CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 3.dp
            )
        }
    }

    fun withStatus(newStatus: StatusEnum): Task =
        if (status == newStatus) this else copy(status = newStatus)

    fun withProtocol(newProtocol: FileProtocol): Task =
        if (protocol == newProtocol) this else copy(protocol = newProtocol)

    fun withProtocolId(newProtocolId: String): Task =
        if (protocolId == newProtocolId) this else copy(protocolId = newProtocolId)

    /**
     * 写入单个临时 value；若超过 `MAX_TASK_VALUE_ENTRIES` 会移除最早插入的条目。
     *
     * @param key 临时值键
     * @param value 临时值内容
     * @return 更新后的任务实体
     */
    fun withValue(key: String, value: String): Task {
        return withValues(listOf(key to value))
    }

    fun withValues(entries: Iterable<Pair<String, String>>): Task {
        val updates = entries.toList()
        if (updates.isEmpty()) return this
        if (updates.all { (key, value) -> values[key] == value }) return this
        val newValues = LinkedHashMap(values)
        var changed = false
        updates.forEach { (key, value) ->
            if (newValues[key] == value) return@forEach
            changed = true
            newValues.remove(key)
            if (newValues.size >= MAX_TASK_VALUE_ENTRIES) {
                val iterator = newValues.entries.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            newValues[key] = value
        }
        return if (changed) copy(values = newValues) else this
    }

    fun withoutValues(keys: Collection<String>): Task {
        if (keys.isEmpty()) return this
        if (keys.none { key -> values.containsKey(key) }) return this
        val newValues = values.toMutableMap()
        keys.forEach { key -> newValues.remove(key) }
        return copy(values = newValues)
    }

    fun clearCompletedRuntimeState(): Task {
        val retainedPath = values[TASK_PATH_VALUE_KEY]
        val retainedValues = buildMap {
            retainedPath?.let { path -> put(TASK_PATH_VALUE_KEY, path) }
            this@Task.values.forEach { (key, value) ->
                // Network/UI diagnostics are only relevant while the task is active.
                if (key !in COMPLETED_RUNTIME_VALUE_KEYS && key != TASK_PATH_VALUE_KEY) {
                    put(key, value)
                }
            }
        }
        return when {
            result.isEmpty() && retryEntries.isEmpty() && activeResults.isEmpty() && values == retainedValues -> this
            else -> copy(
                values = retainedValues,
                result = emptyMap(),
                retryEntries = emptyList(),
                activeResults = emptyMap(),
            )
        }
    }

    fun withoutValue(key: String): Task {
        return withoutValues(listOf(key))
    }

    fun withTransientResult(path: String, message: String): Task {
        val previousTransientPath = transientResultPath()
        val withoutStaleTaskLevelResult = if (
            previousTransientPath != null &&
            previousTransientPath.isBlank() &&
            previousTransientPath != path
        ) {
            withoutActiveResult(previousTransientPath)
        } else {
            this
        }
        return withoutStaleTaskLevelResult.withValues(
            listOf(
                TRANSIENT_RESULT_PATH_VALUE_KEY to path,
                TRANSIENT_RESULT_MESSAGE_VALUE_KEY to message,
            )
        ).withActiveResult(path, message)
    }

    fun withoutTransientResult(path: String? = null): Task {
        if (!values.containsKey(TRANSIENT_RESULT_MESSAGE_VALUE_KEY)) return this
        val currentPath = values[TRANSIENT_RESULT_PATH_VALUE_KEY]
        if (path != null && currentPath != path) return this
        return withoutValues(
            listOf(
                TRANSIENT_RESULT_PATH_VALUE_KEY,
                TRANSIENT_RESULT_MESSAGE_VALUE_KEY,
            )
        )
    }

    fun transientResultPath(): String? = values[TRANSIENT_RESULT_PATH_VALUE_KEY]

    fun transientResultMessage(): String? = values[TRANSIENT_RESULT_MESSAGE_VALUE_KEY]

    fun currentProgressCur(): Int {
        return values[TASK_OVERALL_PROGRESS_CUR_VALUE_KEY]
            ?.toIntOrNull()
            ?: values[TASK_PROGRESS_CUR_VALUE_KEY]?.toIntOrNull()
            ?: 0
    }

    fun currentProgressMax(): Int {
        return values[TASK_OVERALL_PROGRESS_MAX_VALUE_KEY]
            ?.toIntOrNull()
            ?: values[TASK_PROGRESS_MAX_VALUE_KEY]?.toIntOrNull()
            ?: 0
    }

    fun failureCount(): Int {
        values[FAILURE_COUNT_VALUE_KEY]?.toIntOrNull()?.let { stored ->
            return stored.coerceAtLeast(0)
        }
        return failedRetryEntries().size
    }

    fun firstFailurePath(): String? {
        return values[FAILURE_FIRST_PATH_VALUE_KEY]
            ?.takeIf { item -> item.isNotBlank() }
            ?: failedRetryEntries().firstOrNull()?.resultPath
    }

    fun firstFailureMessage(): String? {
        return values[FAILURE_FIRST_MESSAGE_VALUE_KEY]
            ?.takeIf { item -> item.isNotBlank() }
            ?: failedRetryEntries().firstOrNull()?.failureMessage?.takeIf { item -> item.isNotBlank() }
    }

    fun withFailureSummary(failureCount: Int, firstFailurePath: String?, firstFailureMessage: String?): Task {
        val normalizedCount = failureCount.coerceAtLeast(0)
        var updated = this
        if (normalizedCount <= 0) {
            if (updated.values.containsKey(FAILURE_COUNT_VALUE_KEY)) {
                updated = updated.withoutValue(FAILURE_COUNT_VALUE_KEY)
            }
            if (updated.values.containsKey(FAILURE_FIRST_PATH_VALUE_KEY)) {
                updated = updated.withoutValue(FAILURE_FIRST_PATH_VALUE_KEY)
            }
            if (updated.values.containsKey(FAILURE_FIRST_MESSAGE_VALUE_KEY)) {
                updated = updated.withoutValue(FAILURE_FIRST_MESSAGE_VALUE_KEY)
            }
            return updated
        }

        val normalizedPath = firstFailurePath?.takeIf { item -> item.isNotBlank() }.orEmpty()
        val normalizedMessage = firstFailureMessage?.takeIf { item -> item.isNotBlank() }.orEmpty()
        updated = updated.withValue(FAILURE_COUNT_VALUE_KEY, normalizedCount.toString())
        if (normalizedPath.isNotEmpty()) {
            updated = updated.withValue(FAILURE_FIRST_PATH_VALUE_KEY, normalizedPath)
        } else if (updated.values.containsKey(FAILURE_FIRST_PATH_VALUE_KEY)) {
            updated = updated.withoutValue(FAILURE_FIRST_PATH_VALUE_KEY)
        }
        if (normalizedMessage.isNotEmpty()) {
            updated = updated.withValue(FAILURE_FIRST_MESSAGE_VALUE_KEY, normalizedMessage)
        } else if (updated.values.containsKey(FAILURE_FIRST_MESSAGE_VALUE_KEY)) {
            updated = updated.withoutValue(FAILURE_FIRST_MESSAGE_VALUE_KEY)
        }
        return updated
    }

    fun withFailureSummary(entries: List<TaskRetryEntry>): Task {
        val first = entries.firstOrNull()
        return withFailureSummary(
            failureCount = entries.size,
            firstFailurePath = first?.resultPath,
            firstFailureMessage = first?.failureMessage,
        )
    }

    fun appendFailureSummary(path: String, message: String): Task {
        if (path.isBlank() && message.isBlank()) return this
        val currentCount = failureCount()
        val firstPath = firstFailurePath()
        val firstMessage = firstFailureMessage()
        return withFailureSummary(
            failureCount = currentCount + 1,
            firstFailurePath = firstPath ?: path,
            firstFailureMessage = firstMessage ?: message,
        )
    }

    /**
     * 写入单个结果条目；若超过 `MAX_TASK_RESULT_ENTRIES` 会移除最早插入的条目。
     *
     * @param key 结果键
     * @param value 结果内容
     * @return 更新后的任务实体
     */
    fun withResult(key: String, value: String): Task {
        val current = result[key]
        if (current == value) return this
        val newResult = LinkedHashMap(result).apply { remove(key) }
        if (newResult.size >= MAX_TASK_RESULT_ENTRIES) {
            val iterator = newResult.entries.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        newResult[key] = value
        return copy(result = newResult)
    }

    fun withActiveResult(key: String, value: String): Task {
        val normalizedValue = value.trim()
        if (normalizedValue.isEmpty()) {
            return withoutActiveResult(key)
        }
        val current = activeResults[key]
        if (current == value) return this
        val newResult = LinkedHashMap(activeResults).apply { remove(key) }
        if (!newResult.containsKey(key) && newResult.size >= MAX_TASK_RESULT_ENTRIES) {
            val iterator = newResult.entries.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        newResult[key] = value
        return copy(activeResults = newResult)
    }

    fun withoutActiveResult(key: String): Task {
        if (!activeResults.containsKey(key)) return this
        val newResult = activeResults.toMutableMap().apply { remove(key) }
        return copy(activeResults = newResult)
    }

    fun withoutResult(key: String): Task {
        if (!result.containsKey(key)) return this
        val newResult = result.toMutableMap().apply { remove(key) }
        return copy(result = newResult)
    }

    fun clearResult(): Task = if (result.isEmpty()) this else copy(result = emptyMap())

    fun clearActiveResults(): Task = if (activeResults.isEmpty()) this else copy(activeResults = emptyMap())

    fun clearTransientResult(): Task {
        return withoutValues(
            listOf(
                TRANSIENT_RESULT_PATH_VALUE_KEY,
                TRANSIENT_RESULT_MESSAGE_VALUE_KEY,
            )
        )
    }

    fun withRetryEntries(entries: List<TaskRetryEntry>): Task {
        if (retryEntries == entries) return this
        return copy(retryEntries = entries)
    }

    fun withRetryEntry(entry: TaskRetryEntry): Task {
        val index = retryEntries.indexOfFirst { item -> item.entryKey == entry.entryKey }
        if (index < 0) {
            return copy(retryEntries = retryEntries + entry)
        }
        if (retryEntries[index] == entry) return this
        val newEntries = retryEntries.toMutableList()
        newEntries[index] = entry
        return copy(retryEntries = newEntries)
    }

    fun updateRetryEntryState(entryKey: String, state: TaskRetryState): Task {
        val index = retryEntries.indexOfFirst { item -> item.entryKey == entryKey }
        if (index < 0) return this
        val entry = retryEntries[index]
        if (entry.state == state) return this
        val newEntries = retryEntries.toMutableList()
        newEntries[index] = entry.withState(state)
        return copy(retryEntries = newEntries)
    }

    fun failedRetryEntries(): List<TaskRetryEntry> {
        return retryEntries.filter { item -> item.state == TaskRetryState.FAILURE }
    }
}

