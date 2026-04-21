package app.filemanager.ui.components.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.filemanager.data.StatusEnum
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskState
import app.filemanager.utils.scrollToAfterFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
@Composable
fun TaskInfoDialog(
    task: Task,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onToResult: () -> Unit
) {
    val taskState = koinInject<TaskState>()
    val fileState = koinInject<FileState>()
    val revision = taskState.revision
    val latestTask = remember(revision, task) {
        taskState.tasks.firstOrNull { item ->  item.key == task.key } ?: task
    }
    val canRetryFailedItems by produceState(
        initialValue = taskState.hasLoadableRetryFailures(latestTask),
        key1 = latestTask.key,
        key2 = revision,
    ) {
        value = withContext(Dispatchers.Default) {
            taskState.hasLoadableRetryFailures(latestTask)
        }
    }

    AlertDialog(
        title = {
            latestTask.ToTitle(style = MaterialTheme.typography.titleLarge)
        },
        text = {
            FileOperation(task)
        },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onDismiss) {
                Text("取消")
            }
        },
        dismissButton = {
            when (latestTask.status) {
                StatusEnum.SUCCESS -> Box(Modifier.size(0.dp))
                StatusEnum.FAILURE -> Row {
                    if (canRetryFailedItems) {
                        TextButton(
                            onClick = { fileState.retryFailedTask(latestTask) }
                        ) {
                            Text("重试失败项")
                        }
                    }
                    TextButton(onToResult) {
                        Text("查看结果")
                    }
                    TextButton(
                        {
                            taskState.delete(latestTask)
                            onDismiss()
                        }
                    ) {
                        Text("删除任务")
                    }
                }

                StatusEnum.LOADING -> Row {
                    TextButton(
                        {
                            taskState.requestCancel(latestTask)
                            onDismiss()
                        }
                    ) {
                        Text("取消任务")
                    }
                    TextButton(
                        { taskState.requestPause(latestTask) }
                    ) {
                        Text("暂停任务")
                    }
                }

                StatusEnum.PAUSE -> Row {
                    TextButton(
                        {
                            taskState.requestCancel(latestTask)
                            onDismiss()
                        }
                    ) {
                        Text("取消任务")
                    }
                    TextButton(
                        { taskState.requestResume(latestTask) }
                    ) {
                        Text("继续任务")
                    }
                }
            }
        }

    )
}

@Composable
private fun FileOperation(task: Task) {
    val scrollState = rememberScrollState()

    val taskState = koinInject<TaskState>()

    var currentTask by remember(task.key) { mutableStateOf(task) }

    LaunchedEffect(task.key) {
        while (true) {
            delay(500)

            if (scrollState.value != scrollState.maxValue) {
                scrollState.scrollToAfterFrame(scrollState.maxValue)
            }
            val tempTask = taskState.tasks.firstOrNull { item ->  item.key == task.key }

            if (tempTask == null) {
                break
            }

            currentTask = tempTask
        }
    }

    val currentIndex = (currentTask.values["progressCur"] ?: "0").toIntOrNull() ?: 0
    val total = (currentTask.values["progressMax"] ?: "0").toIntOrNull() ?: 0
    val progress = if (total > 0) (currentIndex.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val transientMessage = currentTask.transientResultMessage()
    val transientPath = currentTask.transientResultPath().orEmpty()
    val failureCount = remember(currentTask, taskState.revision) { taskState.getFailureCount(currentTask) }
    val failureSummary = remember(currentTask, taskState.revision) { taskState.getFailureSummary(currentTask) }
    val summaryResults = remember(currentTask.result) { currentTask.result.entries.take(5).map { it.toPair() } }
    Column {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .height(10.dp),
        )
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("$total 总计")
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(
                    Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ProgressIndicatorDefaults.linearColor)
                )
                Spacer(Modifier.width(4.dp))
                Text("$currentIndex 完成")
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(
                    Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ProgressIndicatorDefaults.linearTrackColor)
                )
                Spacer(Modifier.width(4.dp))
                Text("${(total - currentIndex).coerceAtLeast(0)} 剩余")
            }
        }
        Spacer(Modifier.height(16.dp))
        if (!transientMessage.isNullOrBlank()) {
            SelectionContainer {
                Box(
                    Modifier
                        .heightIn(max = 200.dp)
                        .verticalScroll(scrollState)
                ) {
                    Text(
                        if (transientPath.isNotEmpty()) {
                            "$transientPath: $transientMessage"
                        } else {
                            transientMessage
                        }
                    )
                }
            }
        }
        if (failureCount > 0) {
            Spacer(Modifier.height(12.dp))
            Text("失败项：$failureCount")
            failureSummary?.let { (path, message) ->
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Box(
                        Modifier
                            .heightIn(max = 200.dp)
                            .verticalScroll(scrollState)
                    ) {
                        Text("$path: $message")
                    }
                }
            }
            if (failureCount > 1) {
                Spacer(Modifier.height(8.dp))
                Text("其余失败详情请点击“查看结果”")
            }
        } else if (summaryResults.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SelectionContainer {
                Box(
                    Modifier
                        .heightIn(max = 200.dp)
                        .verticalScroll(scrollState)
                ) {
                    Text(
                        buildString {
                            summaryResults.forEachIndexed { index, item ->
                                if (index > 0) append('\n')
                                if (item.first.isNotEmpty()) {
                                    append(item.first)
                                    append(": ")
                                }
                                append(item.second)
                            }
                        }
                    )
                }
            }
        }
    }
}
