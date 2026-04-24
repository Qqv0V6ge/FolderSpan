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

internal fun TaskState.putCreatingFolderProgress(task: Task, path: String): Boolean {
    if (path.isNotBlank()) {
        putValue(task, "path", path)
    }
    return putTransientResult(task, "", buildCreatingFolderMessage(path))
}
