package app.filemanager.ui.state.main

import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val TASK_FAILURE_RESULTS_DIR_NAME = "task-failure-results"
private const val TASK_FAILURE_RESULTS_VERSION = 1

@Serializable
enum class TaskFailureLifecycleState {
    FAILED,
    RESOLVED,
}

@Serializable
data class TaskFailurePersistedRecord(
    val version: Int = TASK_FAILURE_RESULTS_VERSION,
    val updatedAt: Long,
    val lifecycleState: TaskFailureLifecycleState,
    val entry: TaskRetryEntry,
    val displayMessage: String = "",
)

data class TaskFailureLoadedResult(
    val entries: List<TaskRetryEntry> = emptyList(),
    val fileAvailable: Boolean = true,
)

interface TaskFailureResultStore {
    fun recordFailure(taskKey: Long, entry: TaskRetryEntry, message: String)

    fun recordResolved(taskKey: Long, entry: TaskRetryEntry)

    fun loadFailures(taskKey: Long): TaskFailureLoadedResult

    fun replaceFailures(taskKey: Long, entries: List<TaskRetryEntry>)

    fun deleteTask(taskKey: Long)
}

@OptIn(ExperimentalTime::class)
class TempTaskFailureResultStore : TaskFailureResultStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun recordFailure(taskKey: Long, entry: TaskRetryEntry, message: String) {
        appendRecord(
            taskKey = taskKey,
            record = TaskFailurePersistedRecord(
                updatedAt = Clock.System.now().toEpochMilliseconds(),
                lifecycleState = TaskFailureLifecycleState.FAILED,
                entry = entry.withState(TaskRetryState.FAILURE).withFailureMessage(""),
                displayMessage = message,
            )
        )
    }

    override fun recordResolved(taskKey: Long, entry: TaskRetryEntry) {
        appendRecord(
            taskKey = taskKey,
            record = TaskFailurePersistedRecord(
                updatedAt = Clock.System.now().toEpochMilliseconds(),
                lifecycleState = TaskFailureLifecycleState.RESOLVED,
                entry = entry.withState(TaskRetryState.SUCCESS).withFailureMessage(""),
                displayMessage = "",
            )
        )
    }

    override fun loadFailures(taskKey: Long): TaskFailureLoadedResult {
        val filePath = buildTaskFailureFilePath(taskKey)
        if (!PathUtils.exists(filePath)) {
            return TaskFailureLoadedResult(entries = emptyList(), fileAvailable = false)
        }

        val latestByEntryKey = LinkedHashMap<String, TaskFailurePersistedRecord>()
        return runCatching {
            FileUtils.readFileLines(filePath).forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEach
                val record = json.decodeFromString<TaskFailurePersistedRecord>(line)
                latestByEntryKey[record.entry.entryKey] = record
            }
            TaskFailureLoadedResult(
                entries = latestByEntryKey.values
                    .mapNotNull { record -> record.toActiveEntryOrNull() },
                fileAvailable = true,
            )
        }.getOrElse { error ->
            LogKit.e("读取任务失败项文件失败: taskKey=$taskKey, path=$filePath", error)
            TaskFailureLoadedResult(entries = emptyList(), fileAvailable = false)
        }
    }

    override fun replaceFailures(taskKey: Long, entries: List<TaskRetryEntry>) {
        deleteTask(taskKey)
        if (entries.isEmpty()) return
        entries.forEach { entry ->
            recordFailure(taskKey, entry, entry.failureMessage)
        }
    }

    override fun deleteTask(taskKey: Long) {
        val filePath = buildTaskFailureFilePath(taskKey)
        if (!PathUtils.exists(filePath)) return
        FileUtils.deleteFile(filePath).onFailure { error ->
            LogKit.e("删除任务失败项文件失败: taskKey=$taskKey, path=$filePath", error)
        }
    }

    private fun appendRecord(taskKey: Long, record: TaskFailurePersistedRecord) {
        ensureBaseDirectory()
        val filePath = buildTaskFailureFilePath(taskKey)
        FileUtils.createFile(filePath).onFailure { error ->
            LogKit.e("创建任务失败项文件失败: taskKey=$taskKey, path=$filePath", error)
        }
        runCatching {
            FileUtils.appendToFile(
                filePath,
                json.encodeToString(TaskFailurePersistedRecord.serializer(), record) + "\n"
            )
        }.onFailure { error ->
            LogKit.e("追加任务失败项文件失败: taskKey=$taskKey, path=$filePath", error)
        }
    }

    private fun ensureBaseDirectory() {
        PathUtils.createDirectoryIfNotExists(buildTaskFailureBaseDir())
    }

    private fun buildTaskFailureBaseDir(): String {
        val separator = PathUtils.getPathSeparator()
        val cachePath = PathUtils.getCachePath().trimEnd('/', '\\')
        return if (cachePath.endsWith(separator)) {
            cachePath + TASK_FAILURE_RESULTS_DIR_NAME
        } else {
            cachePath + separator + TASK_FAILURE_RESULTS_DIR_NAME
        }
    }

    private fun buildTaskFailureFilePath(taskKey: Long): String {
        val separator = PathUtils.getPathSeparator()
        return buildTaskFailureBaseDir() + separator + taskKey + ".jsonl"
    }

    private fun TaskFailurePersistedRecord.toActiveEntryOrNull(): TaskRetryEntry? {
        if (lifecycleState != TaskFailureLifecycleState.FAILED) return null
        return entry
            .withState(TaskRetryState.FAILURE)
            .withFailureMessage(displayMessage)
    }
}
