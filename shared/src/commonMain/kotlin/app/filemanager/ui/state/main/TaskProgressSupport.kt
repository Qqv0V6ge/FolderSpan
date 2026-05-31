package app.filemanager.ui.state.main

internal const val TASK_COPY_SCAN_MESSAGE = "正在获取需要复制的数据"
internal const val TASK_DELETE_SCAN_MESSAGE = "正在获取需要删除的数据"
internal const val TASK_REMOTE_PAUSE_REQUEST_MESSAGE = "正在请求远端暂停"
internal const val TASK_REMOTE_PAUSE_WAITING_MESSAGE = "暂停请求已发送，等待远端就绪"
internal const val TASK_REMOTE_PAUSE_FAILURE_MESSAGE = "远端暂停请求失败"
internal const val TASK_REMOTE_RESUME_REQUEST_MESSAGE = "正在请求远端继续"
internal const val TASK_REMOTE_RESUME_WAITING_MESSAGE = "已恢复，等待继续复制"
internal const val TASK_REMOTE_RESUME_FAILURE_MESSAGE = "远端继续请求失败"

internal fun buildCreatingFolderMessage(path: String): String {
    val normalizedPath = path.trim()
    return if (normalizedPath.isEmpty()) {
        "正在创建文件夹中..."
    } else {
        "正在创建文件夹：$normalizedPath"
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
    if (speedEntriesPerSecond != null || currentParallelism != null) {
        putRuntimeScanMetrics(
            task = task,
            discoveredEntries = normalizedCount,
            speedEntriesPerSecond = speedEntriesPerSecond,
            currentParallelism = currentParallelism,
        )
    }
    putValue(task, "progressMax", normalizedCount.toString())
    return putResult(
        task,
        "",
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
    if (speedEntriesPerSecond != null || currentParallelism != null) {
        putRuntimeScanMetrics(
            task = task,
            discoveredEntries = normalizedCount,
            speedEntriesPerSecond = speedEntriesPerSecond,
            currentParallelism = currentParallelism,
        )
    }
    putValue(task, "progressMax", normalizedCount.toString())
    return putResult(
        task,
        "",
        buildDeleteScanMessage(
            discoveredEntries = normalizedCount,
        )
    )
}

internal fun TaskState.putCreatingFolderProgress(task: Task, path: String): Boolean {
    if (path.isNotBlank()) {
        putValue(task, "path", path)
    }
    return putResult(task, "", buildCreatingFolderMessage(path))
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
