package app.filemanager.ui.state.main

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
