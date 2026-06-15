package app.filemanager.ui.state.main

import app.filemanager.data.StatusEnum
import kotlin.math.round

internal fun TaskRuntimeQueueEntry.queueDisplayPath(): String {
    return when (kind) {
        TaskRuntimeEntryKind.DIRECTORY_CREATE,
        TaskRuntimeEntryKind.EMPTY_FILE_CREATE,
        TaskRuntimeEntryKind.FILE_COPY -> dest.path.ifBlank { src.path }

        TaskRuntimeEntryKind.SOURCE_DELETE,
        TaskRuntimeEntryKind.TARGET_DELETE -> src.path.ifBlank { dest.path }
    }
}

internal fun TaskRuntimeQueueEntry.queueDisplayMessage(
    taskStatus: StatusEnum,
    stage: TaskRuntimeStage,
    category: TaskRuntimeQueueCategory,
    fileName: String,
    runState: TaskRuntimeRunState?,
): String {
    val path = queueDisplayPath()
    val isCurrent = runState?.currentStage == stage &&
        runState.currentQueueCategory == category &&
        runState.currentQueueFile == fileName &&
        runState.currentEntryPath == path
    val stateText = when {
        isCurrent && taskStatus == StatusEnum.PAUSE -> "暂停中"
        isCurrent -> "执行中"
        else -> "队列中"
    }
    return "$stateText · ${queueActionText(category)}"
}

internal fun TaskRuntimeQueueEntry.queueActionText(category: TaskRuntimeQueueCategory): String {
    val targetType = when (category) {
        TaskRuntimeQueueCategory.DIRECTORIES -> "目录"
        TaskRuntimeQueueCategory.EMPTY_FILES -> "空文件"
        TaskRuntimeQueueCategory.FILES -> "文件"
    }
    return when (kind) {
        TaskRuntimeEntryKind.DIRECTORY_CREATE -> "创建目录"
        TaskRuntimeEntryKind.EMPTY_FILE_CREATE -> "创建空文件"
        TaskRuntimeEntryKind.FILE_COPY -> "复制$targetType"
        TaskRuntimeEntryKind.SOURCE_DELETE -> "删除源$targetType"
        TaskRuntimeEntryKind.TARGET_DELETE -> "删除$targetType"
    }
}

internal fun String.isMeaningfulTaskResult(): Boolean {
    val message = trim()
    if (message.isEmpty()) return false
    return !message.isTransientTaskResultMessage()
}

internal fun String.isTaskLevelRuntimeStatusMessage(): Boolean {
    return startsWith(TASK_COPY_SCAN_MESSAGE) || startsWith(TASK_DELETE_SCAN_MESSAGE)
}

internal fun Double.formatItemsPerSecond(): String {
    val rounded = round(this * 10.0) / 10.0
    val longPart = rounded.toLong()
    val text = if (rounded == longPart.toDouble()) {
        "$longPart.0"
    } else {
        rounded.toString()
    }
    return "$text 项/s"
}

internal fun TaskRuntimePhase.toTaskRuntimePhaseValue(): String? {
    return when (this) {
        TaskRuntimePhase.SCANNING -> "scan"
        TaskRuntimePhase.EXECUTING -> "execute"
    }
}

internal fun TaskRuntimeStage.orderedQueueCategories(): List<TaskRuntimeQueueCategory> {
    return when (this) {
        TaskRuntimeStage.COPY -> listOf(
            TaskRuntimeQueueCategory.DIRECTORIES,
            TaskRuntimeQueueCategory.EMPTY_FILES,
            TaskRuntimeQueueCategory.FILES,
        )

        TaskRuntimeStage.DELETE_SOURCE,
        TaskRuntimeStage.DELETE -> listOf(
            TaskRuntimeQueueCategory.FILES,
            TaskRuntimeQueueCategory.DIRECTORIES,
        )
    }
}
