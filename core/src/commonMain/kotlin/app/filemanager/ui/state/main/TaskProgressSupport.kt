package app.filemanager.ui.state.main

import app.filemanager.service.operation.TraversalScanProgress
import kotlin.time.Clock

internal const val TASK_COPY_SCAN_MESSAGE = "正在获取需要复制的数据"
internal const val TASK_DELETE_SCAN_MESSAGE = "正在获取需要删除的数据"
internal const val TASK_REMOTE_PAUSE_REQUEST_MESSAGE = "正在请求远端暂停"
internal const val TASK_REMOTE_PAUSE_WAITING_MESSAGE = "暂停请求已发送，等待远端就绪"
internal const val TASK_REMOTE_PAUSE_FAILURE_MESSAGE = "远端暂停请求失败"
internal const val TASK_REMOTE_RESUME_REQUEST_MESSAGE = "正在请求远端继续"
internal const val TASK_REMOTE_RESUME_WAITING_MESSAGE = "已恢复，等待继续复制"
internal const val TASK_REMOTE_RESUME_FAILURE_MESSAGE = "远端继续请求失败"
private const val TASK_DIRECTORY_SCAN_PROGRESS_MIN_DELTA = 50
private const val TASK_DIRECTORY_SCAN_PROGRESS_MIN_INTERVAL_MS = 300L

internal fun buildCreatingFolderMessage(path: String): String {
    val normalizedPath = path.trim()
    return if (normalizedPath.isEmpty()) {
        "正在创建文件夹中..."
    } else {
        "正在创建文件夹：$normalizedPath"
    }
}

internal fun buildCreatingEmptyFileMessage(path: String): String {
    val normalizedPath = path.trim()
    return if (normalizedPath.isEmpty()) {
        "正在创建空文件中..."
    } else {
        "正在创建空文件：$normalizedPath"
    }
}

internal fun buildCopyScanMessage(
    discoveredEntries: Int = 0,
): String {
    return buildScanMessage(
        prefix = TASK_COPY_SCAN_MESSAGE,
        discoveredEntries = discoveredEntries,
    )
}

internal fun buildDeleteScanMessage(
    discoveredEntries: Int = 0,
): String {
    return buildScanMessage(
        prefix = TASK_DELETE_SCAN_MESSAGE,
        discoveredEntries = discoveredEntries,
    )
}

internal fun TaskState.putCopyScanProgress(
    task: Task,
    discoveredEntries: Int = 0,
    speedEntriesPerSecond: Double? = null,
    currentParallelism: Int? = null,
): Boolean {
    val normalizedCount = discoveredEntries.coerceAtLeast(0)
    putScanRuntimeStatusIfNeeded(task)
    putRuntimeScanMetrics(
        task = task,
        discoveredEntries = normalizedCount,
        speedEntriesPerSecond = speedEntriesPerSecond,
        currentParallelism = currentParallelism,
    )
    putValue(task, "progressMax", normalizedCount.toString())
    return putResult(
        task,
        taskProgressDisplayPath(task),
        buildCopyScanMessage(
            discoveredEntries = normalizedCount,
        )
    )
}

internal fun TaskState.putDeleteScanProgress(
    task: Task,
    discoveredEntries: Int = 0,
    speedEntriesPerSecond: Double? = null,
    currentParallelism: Int? = null,
): Boolean {
    val normalizedCount = discoveredEntries.coerceAtLeast(0)
    putScanRuntimeStatusIfNeeded(task)
    putRuntimeScanMetrics(
        task = task,
        discoveredEntries = normalizedCount,
        speedEntriesPerSecond = speedEntriesPerSecond,
        currentParallelism = currentParallelism,
    )
    putValue(task, "progressMax", normalizedCount.toString())
    return putResult(
        task,
        taskProgressDisplayPath(task),
        buildDeleteScanMessage(
            discoveredEntries = normalizedCount,
        )
    )
}

/**
 * 构建复制扫描进度发布器，将遍历组件的速度与当前并发写入任务 runtime 指标。
 */
internal fun TaskState.buildCopyScanProgressPublisher(task: Task): suspend (TraversalScanProgress) -> Unit {
    return buildScanProgressPublisher(task) { currentTask, count, speed, parallelism ->
        putCopyScanProgress(
            task = currentTask,
            discoveredEntries = count,
            speedEntriesPerSecond = speed,
            currentParallelism = parallelism,
        )
    }
}

/**
 * 构建删除扫描进度发布器；删除执行顺序不变，只同步扫描阶段的 runtime 指标。
 */
internal fun TaskState.buildDeleteScanProgressPublisher(task: Task): suspend (TraversalScanProgress) -> Unit {
    return buildScanProgressPublisher(task) { currentTask, count, speed, parallelism ->
        putDeleteScanProgress(
            task = currentTask,
            discoveredEntries = count,
            speedEntriesPerSecond = speed,
            currentParallelism = parallelism,
        )
    }
}

internal fun TaskState.putCreatingFolderProgress(task: Task, path: String): Boolean {
    if (path.isNotBlank()) {
        putValue(task, "path", path)
    }
    return putResult(task, "", buildCreatingFolderMessage(path))
}

internal fun TaskState.putCreatingEmptyFileProgress(task: Task, path: String): Boolean {
    if (path.isNotBlank()) {
        putValue(task, "path", path)
    }
    return putResult(task, "", buildCreatingEmptyFileMessage(path))
}

private fun TaskState.putScanRuntimeStatusIfNeeded(task: Task) {
    when ((getTask(task.key) ?: task).runtimePhaseText()) {
        null -> putRuntimeStatus(task = task, phase = TaskRuntimePhase.SCANNING)
    }
}

private fun TaskState.buildScanProgressPublisher(
    task: Task,
    publish: TaskState.(
        task: Task,
        discoveredEntries: Int,
        speedEntriesPerSecond: Double,
        currentParallelism: Int,
    ) -> Unit,
): suspend (TraversalScanProgress) -> Unit {
    val startedAt = Clock.System.now().toEpochMilliseconds()
    var lastPublishedCount = 0
    var lastPublishedAt = 0L
    return progress@{ progress ->
        val normalizedCount = progress.discoveredEntries.coerceAtLeast(0)
        val now = Clock.System.now().toEpochMilliseconds()
        val shouldPublish = lastPublishedAt == 0L ||
            normalizedCount - lastPublishedCount >= TASK_DIRECTORY_SCAN_PROGRESS_MIN_DELTA ||
            now - lastPublishedAt >= TASK_DIRECTORY_SCAN_PROGRESS_MIN_INTERVAL_MS
        if (!shouldPublish) return@progress
        lastPublishedCount = normalizedCount
        lastPublishedAt = now
        publish(
            task,
            normalizedCount,
            calculateScanSpeed(
                discoveredEntries = normalizedCount,
                startedAt = startedAt,
                now = now,
            ),
            progress.currentParallelism,
        )
    }
}

private fun calculateScanSpeed(
    discoveredEntries: Int,
    startedAt: Long,
    now: Long,
): Double {
    val elapsedMillis = (now - startedAt).coerceAtLeast(1L)
    return discoveredEntries.coerceAtLeast(0) * 1000.0 / elapsedMillis
}

private fun buildScanMessage(
    prefix: String,
    discoveredEntries: Int,
): String {
    val details = mutableListOf<String>()
    val normalizedCount = discoveredEntries.coerceAtLeast(0)
    if (normalizedCount > 0) {
        details += "已发现 $normalizedCount 项"
    }
    return if (details.isEmpty()) {
        prefix
    } else {
        "$prefix：${details.joinToString("，")}"
    }
}

private fun TaskState.taskProgressDisplayPath(task: Task): String {
    return (getTask(task.key) ?: task).values["path"]
        ?.takeIf { item -> item.isNotBlank() }
        .orEmpty()
}
