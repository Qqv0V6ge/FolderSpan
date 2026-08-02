package com.folderspan.ui.state.main

import strings.AppStrings

import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import com.folderspan.utils.ProtoBufCodec
import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val TASK_FAILURE_RESULTS_DIR_NAME = "task-failure-results"
private const val TASK_FAILURE_RESULTS_FILE_SUFFIX = ".pb64l"
private const val TASK_FAILURE_RESULTS_VERSION = 1
private const val TASK_FAILURE_RESULTS_MAX_BYTES = 4L * 1024L * 1024L
private const val TASK_FAILURE_RESULTS_MAX_RECORDS = 8_192
private const val TASK_FAILURE_RESULTS_MAX_LINE_CHARS = 64 * 1024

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

class TempTaskFailureResultStore : TaskFailureResultStore {
    private companion object {
        val operationLock = TaskRuntimeStoreLock()
    }

    override fun recordFailure(taskKey: Long, entry: TaskRetryEntry, message: String) = withOperationLock {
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

    override fun recordResolved(taskKey: Long, entry: TaskRetryEntry) = withOperationLock {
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

    override fun loadFailures(taskKey: Long): TaskFailureLoadedResult = withOperationLock {
        loadFailuresUnlocked(taskKey)
    }

    private fun loadFailuresUnlocked(taskKey: Long): TaskFailureLoadedResult {
        val filePath = buildTaskFailureFilePath(taskKey)
        if (!PathUtils.exists(filePath)) {
            return TaskFailureLoadedResult(entries = emptyList(), fileAvailable = false)
        }

        val latestByEntryKey = LinkedHashMap<String, TaskFailurePersistedRecord>()
        return runCatching {
            val before = FileUtils.getFile(filePath).getOrThrow()
            require(before.size in 0..TASK_FAILURE_RESULTS_MAX_BYTES) {
                "Task failure journal exceeds the bounded read limit"
            }
            val content = if (before.size == 0L) {
                ""
            } else {
                FileUtils.readFileRange(filePath, 0L, before.size - 1L)
                    .getOrThrow()
                    .decodeToString()
            }
            val after = FileUtils.getFile(filePath).getOrThrow()
            require(after.size == before.size && after.updatedDate == before.updatedDate) {
                "Task failure journal changed while it was being read"
            }
            var recordCount = 0
            content.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEach
                require(line.length <= TASK_FAILURE_RESULTS_MAX_LINE_CHARS) {
                    "Task failure journal record exceeds the line limit"
                }
                recordCount += 1
                require(recordCount <= TASK_FAILURE_RESULTS_MAX_RECORDS) {
                    "Task failure journal exceeds the record limit"
                }
                val record = decodeProtoLine<TaskFailurePersistedRecord>(line)
                latestByEntryKey[record.entry.entryKey] = record
            }
            TaskFailureLoadedResult(
                entries = latestByEntryKey.values
                    .mapNotNull { record -> record.toActiveEntryOrNull() },
                fileAvailable = true,
            )
        }.getOrElse { error ->
            LogKit.e(AppStrings.ui_failed_read_task_failure_item_file_taskkey_arg0_path.format(arg0 = (taskKey).toString(), arg1 = (filePath).toString()), error)
            TaskFailureLoadedResult(entries = emptyList(), fileAvailable = false)
        }
    }

    override fun replaceFailures(taskKey: Long, entries: List<TaskRetryEntry>) = withOperationLock {
        deleteTask(taskKey)
        if (entries.isEmpty()) return@withOperationLock
        entries.forEach { entry ->
            recordFailure(taskKey, entry, entry.failureMessage)
        }
    }

    override fun deleteTask(taskKey: Long) = withOperationLock {
        val filePath = buildTaskFailureFilePath(taskKey)
        if (!PathUtils.exists(filePath)) return@withOperationLock
        FileUtils.deleteFile(filePath).onFailure { error ->
            LogKit.e(AppStrings.ui_failed_delete_task_failure_item_file_taskkey_arg0_path.format(arg0 = (taskKey).toString(), arg1 = (filePath).toString()), error)
        }
    }

    private fun appendRecord(taskKey: Long, record: TaskFailurePersistedRecord) {
        ensureBaseDirectory()
        val filePath = buildTaskFailureFilePath(taskKey)
        val encodedRecord = encodeProtoLine(record) + "\n"
        require(encodedRecord.length <= TASK_FAILURE_RESULTS_MAX_LINE_CHARS) {
            "Task failure journal record exceeds the line limit"
        }
        compactJournalBeforeAppend(
            taskKey = taskKey,
            filePath = filePath,
            requiredBytes = encodedRecord.encodeToByteArray().size.toLong(),
        )
        FileUtils.createFile(filePath).onFailure { error ->
            LogKit.e(AppStrings.ui_failed_create_task_failure_item_file_taskkey_arg0_path.format(arg0 = (taskKey).toString(), arg1 = (filePath).toString()), error)
        }
        runCatching {
            FileUtils.appendToFile(
                filePath,
                encodedRecord
            )
        }.onFailure { error ->
            LogKit.e(AppStrings.ui_failed_append_task_failure_item_file_taskkey_arg0_path.format(arg0 = (taskKey).toString(), arg1 = (filePath).toString()), error)
        }
    }

    private fun compactJournalBeforeAppend(taskKey: Long, filePath: String, requiredBytes: Long) {
        val currentSize = FileUtils.getFile(filePath).getOrNull()?.size ?: return
        if (currentSize + requiredBytes <= TASK_FAILURE_RESULTS_MAX_BYTES) return

        val activeEntries = loadFailuresUnlocked(taskKey)
            .takeIf { loaded -> loaded.fileAvailable }
            ?.entries
            .orEmpty()
        FileUtils.deleteFile(filePath)
        FileUtils.createFile(filePath).getOrThrow()

        var retainedBytes = 0L
        activeEntries
            .takeLast(TASK_FAILURE_RESULTS_MAX_RECORDS)
            .forEach { entry ->
                val line = encodeProtoLine(
                    TaskFailurePersistedRecord(
                        updatedAt = Clock.System.now().toEpochMilliseconds(),
                        lifecycleState = TaskFailureLifecycleState.FAILED,
                        entry = entry.withState(TaskRetryState.FAILURE).withFailureMessage(""),
                        displayMessage = entry.failureMessage,
                    )
                ) + "\n"
                val lineBytes = line.encodeToByteArray().size.toLong()
                if (line.length > TASK_FAILURE_RESULTS_MAX_LINE_CHARS ||
                    retainedBytes + lineBytes + requiredBytes > TASK_FAILURE_RESULTS_MAX_BYTES
                ) {
                    return@forEach
                }
                FileUtils.appendToFile(filePath, line)
                retainedBytes += lineBytes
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
        return buildTaskFailureBaseDir() + separator + taskKey + TASK_FAILURE_RESULTS_FILE_SUFFIX
    }

    private inline fun <reified T> encodeProtoLine(value: T): String {
        return Base64.encode(ProtoBufCodec.encode(value))
    }

    private inline fun <reified T> decodeProtoLine(value: String): T {
        return ProtoBufCodec.decode(Base64.decode(value.trim()))
    }

    private inline fun <T> withOperationLock(block: () -> T): T {
        operationLock.lock()
        try {
            return block()
        } finally {
            operationLock.unlock()
        }
    }

    private fun TaskFailurePersistedRecord.toActiveEntryOrNull(): TaskRetryEntry? {
        if (lifecycleState != TaskFailureLifecycleState.FAILED) return null
        return entry
            .withState(TaskRetryState.FAILURE)
            .withFailureMessage(displayMessage)
    }
}
