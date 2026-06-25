package app.filemanager.ui.screen.task

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.toIcon
import app.filemanager.ui.navigation.pushSafe
import app.filemanager.ui.components.dialog.TaskInfoDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskState
import app.filemanager.ui.state.main.TaskType
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import kotlin.time.Duration.Companion.milliseconds

object TaskListScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val taskState = koinInject<TaskState>()
        val fileState = koinInject<FileState>()

        var checkedTask by remember { mutableStateOf<Task?>(null) }
        var selectedFilter by remember { mutableStateOf<StatusEnum?>(null) }
        var selectionMode by remember { mutableStateOf(false) }
        var selectedTasks by remember { mutableStateOf(setOf<Long>()) }

        val revision = taskState.revision
        val tasks = remember(revision) {
            val (loadingTasks, otherTasks) = taskState.tasks.toList()
                .partition { item -> item.status == StatusEnum.LOADING }
            loadingTasks + otherTasks
        }

        val filteredTasks = if (selectedFilter == null) {
            tasks
        } else {
            tasks.filter { item -> item.status == selectedFilter }
        }

        val loadingCount = tasks.count { item -> item.status == StatusEnum.LOADING }
        val pauseCount = tasks.count { item -> item.status == StatusEnum.PAUSE }
        val failureCount = tasks.count { item -> item.status == StatusEnum.FAILURE }

        // 当进入选择模式但过滤后没有任务时，退出选择模式
        LaunchedEffect(filteredTasks.size, selectionMode) {
            if (selectionMode && filteredTasks.isEmpty()) {
                selectionMode = false
                selectedTasks = emptySet()
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (selectionMode) {
                            Text("已选 ${selectedTasks.size} 项")
                        } else {
                            Text(if (tasks.isEmpty()) "任务管理" else "任务管理 (${tasks.size})")
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectionMode) {
                                selectionMode = false
                                selectedTasks = emptySet()
                            } else {
                                navigator.pop()
                            }
                        }) {
                            Icon(
                                if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Default.ArrowBack,
                                contentDescription = null
                            )
                        }
                    },
                    actions = {
                        if (!selectionMode && tasks.isNotEmpty()) {
                            IconButton(onClick = { selectionMode = true }) {
                                Icon(Icons.Default.Checklist, contentDescription = "批量操作")
                            }
                        }
                        if (selectionMode) {
                            // 全选/取消全选
                            TextButton(onClick = {
                                selectedTasks = if (selectedTasks.size == filteredTasks.size) {
                                    emptySet()
                                } else {
                                    filteredTasks.map { item -> item.key }.toSet()
                                }
                            }) {
                                Text(if (selectedTasks.size == filteredTasks.size) "取消全选" else "全选")
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                if (selectionMode && selectedTasks.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(8.dp)
                    ) {
                        // 暂停按钮
                        val canPause = selectedTasks.any { key ->
                            tasks.find { item -> item.key == key }?.status == StatusEnum.LOADING
                        }
                        if (canPause) {
                            FloatingActionButton(
                                onClick = {
                                    selectedTasks.forEach { key ->
                                        tasks.find { item -> item.key == key }?.let { task ->
                                            if (task.status == StatusEnum.LOADING) {
                                                taskState.requestPause(task)
                                            }
                                        }
                                    }
                                },
                                containerColor = colorScheme.secondary
                            ) {
                                Icon(Icons.Default.Pause, "暂停")
                            }
                        }

                        // 继续按钮
                        val canResume = selectedTasks.any { key ->
                            tasks.find { item -> item.key == key }?.status == StatusEnum.PAUSE
                        }
                        if (canResume) {
                            FloatingActionButton(
                                onClick = {
                                    selectedTasks.forEach { key ->
                                        tasks.find { item -> item.key == key }?.let { task ->
                                            if (task.status == StatusEnum.PAUSE) {
                                                taskState.requestResume(task)
                                            }
                                        }
                                    }
                                },
                                containerColor = colorScheme.primary
                            ) {
                                Icon(Icons.Default.PlayArrow, "继续")
                            }
                        }

                        val canContinue = selectedTasks.any { key ->
                            tasks.find { item -> item.key == key }?.let(taskState::canContinueTask) == true
                        }
                        if (canContinue) {
                            FloatingActionButton(
                                onClick = {
                                    selectedTasks.forEach { key ->
                                        tasks.find { item -> item.key == key }?.let { task ->
                                            if (task.status == StatusEnum.FAILURE && taskState.canContinueTask(task)) {
                                                fileState.continueTask(task)
                                            }
                                        }
                                    }
                                },
                                containerColor = colorScheme.primary
                            ) {
                                Icon(Icons.Default.Refresh, "继续任务")
                            }
                        }

                        // 删除按钮
                        FloatingActionButton(
                            onClick = {
                                selectedTasks.forEach { key ->
                                    tasks.find { item -> item.key == key }?.let { task ->
                                        when (task.status) {
                                            StatusEnum.LOADING, StatusEnum.PAUSE -> taskState.requestCancel(task)
                                            else -> taskState.delete(task)
                                        }
                                    }
                                }
                                selectedTasks = emptySet()
                                selectionMode = false
                            },
                            containerColor = colorScheme.error
                        ) {
                            Icon(Icons.Default.Delete, "删除")
                        }
                    }
                }
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize()
            ) {
                // 过滤按钮
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    SegmentedButton(
                        selected = selectedFilter == null,
                        onClick = { selectedFilter = null },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 4)
                    ) {
                        Text("全部 (${tasks.size})")
                    }
                    SegmentedButton(
                        selected = selectedFilter == StatusEnum.LOADING,
                        onClick = {
                            selectedFilter = if (selectedFilter == StatusEnum.LOADING) null else StatusEnum.LOADING
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 4)
                    ) {
                        Text("执行中 ($loadingCount)")
                    }
                    SegmentedButton(
                        selected = selectedFilter == StatusEnum.PAUSE,
                        onClick = {
                            selectedFilter = if (selectedFilter == StatusEnum.PAUSE) null else StatusEnum.PAUSE
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 2, count = 4)
                    ) {
                        Text("暂停 ($pauseCount)")
                    }
                    SegmentedButton(
                        selected = selectedFilter == StatusEnum.FAILURE,
                        onClick = {
                            selectedFilter = if (selectedFilter == StatusEnum.FAILURE) null else StatusEnum.FAILURE
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 3, count = 4)
                    ) {
                        Text("失败 ($failureCount)")
                    }
                }

                GridList(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    errorState = if (filteredTasks.isEmpty()) {
                        GridListErrorState.EmptyData()
                    } else {
                        null
                    }
                ) {
                    items(filteredTasks, key = { item -> item.key }) { task ->
                        TaskListItem(
                            task = task,
                            onClick = { clickedTask ->
                                if (selectionMode) {
                                    selectedTasks = if (clickedTask.key in selectedTasks) {
                                        selectedTasks - clickedTask.key
                                    } else {
                                        selectedTasks + clickedTask.key
                                    }
                                } else {
                                    checkedTask = clickedTask
                                }
                            },
                            selected = task.key in selectedTasks,
                            selectionMode = selectionMode,
                            onPause = { item -> taskState.requestPause(item) },
                            onResume = { item -> taskState.requestResume(item) },
                            onContinue = { item -> fileState.continueTask(item) },
                            onDelete = { item ->
                                when (item.status) {
                                    StatusEnum.LOADING, StatusEnum.PAUSE -> taskState.requestCancel(item)
                                    else -> taskState.delete(item)
                                }
                            },
                            modifier = Modifier.padding(4.dp)
                        )
                    }
                }
            }
        }

        if (checkedTask != null) {
            TaskInfoDialog(
                task = checkedTask!!,
                onConfirm = {},
                onDismiss = { checkedTask = null },
                onToResult = {
                    navigator.pushSafe(TaskResultScreen(checkedTask!!))
                    checkedTask = null
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskListItem(
    task: Task,
    onClick: (Task) -> Unit,
    selected: Boolean,
    selectionMode: Boolean,
    onPause: (Task) -> Unit,
    onResume: (Task) -> Unit,
    onContinue: (Task) -> Unit,
    onDelete: (Task) -> Unit,
    modifier: Modifier = Modifier
) {
    val taskState = koinInject<TaskState>()
    var currentTask by remember(task.key) { mutableStateOf(task) }

    LaunchedEffect(task) {
        currentTask = task
    }

    LaunchedEffect(task.key) {
        while (true) {
            val refreshedTask = taskState.tasks.firstOrNull { item -> item.key == task.key } ?: break
            currentTask = refreshedTask
            delay(500.milliseconds)
        }
    }

    val canContinueTask = remember(currentTask, taskState.revision) { taskState.canContinueTask(currentTask) }
    val currentIndex = currentTask.currentProgressCur()
    val total = currentTask.currentProgressMax()
    val progress = if (total > 0) (currentIndex.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

    val containerColor = when {
        selected -> colorScheme.primaryContainer
        else -> colorScheme.surface
    }

    Card(
        modifier = modifier
            .fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = containerColor
        ),
        border = CardDefaults.outlinedCardBorder(enabled = true),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 0.dp
        )
    ) {
        Box(
            Modifier.combinedClickable(
                onClick = { onClick(currentTask) },
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 左侧：选择框（选择模式时）或任务图标
                    if (selectionMode) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = { onClick(currentTask) },
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    } else {
                        Surface(
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = when (currentTask.taskType) {
                                TaskType.Copy -> colorScheme.primaryContainer
                                TaskType.Move -> colorScheme.tertiaryContainer
                                TaskType.Delete -> colorScheme.errorContainer.copy(alpha = 0.7f)
                            },
                            tonalElevation = 2.dp
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxSize()
                            ) {
                                CompositionLocalProvider(
                                    LocalContentColor provides when (currentTask.taskType) {
                                        TaskType.Copy -> colorScheme.onPrimaryContainer
                                        TaskType.Move -> colorScheme.onTertiaryContainer
                                        TaskType.Delete -> colorScheme.onErrorContainer
                                    }
                                ) {
                                    currentTask.ToIcon()
                                }
                            }
                        }
                    }

                    // 中间：任务信息
                    Column(modifier = Modifier.weight(1f)) {
                        currentTask.ToTitle(style = typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            currentTask.protocol.toIcon()
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = currentTask.values["path"] ?: "",
                                style = typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // 右侧：状态图标
                    currentTask.ToStatusIcon()
                }

                // 操作按钮行（非选择模式时显示）
                if (!selectionMode) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 暂停/继续按钮
                        when (currentTask.status) {
                            StatusEnum.LOADING -> {
                                FilledTonalButton(
                                    onClick = { onPause(currentTask) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = colorScheme.secondaryContainer,
                                        contentColor = colorScheme.onSecondaryContainer
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.Pause,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("暂停")
                                }
                            }

                            StatusEnum.PAUSE -> {
                                FilledTonalButton(
                                    onClick = { onResume(currentTask) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = colorScheme.primaryContainer,
                                        contentColor = colorScheme.onPrimaryContainer
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("继续")
                                }
                            }

                            StatusEnum.FAILURE if canContinueTask -> {
                                FilledTonalButton(
                                    onClick = { onContinue(currentTask) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = colorScheme.primaryContainer,
                                        contentColor = colorScheme.onPrimaryContainer
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("继续任务")
                                }
                            }

                            else -> {
                                // 占位，保持布局一致
                                Spacer(Modifier.weight(1f))
                            }
                        }

                        // 删除按钮
                        val deleteLabel = if (currentTask.status == StatusEnum.LOADING || currentTask.status == StatusEnum.PAUSE) {
                            "取消任务"
                        } else {
                            "删除任务"
                        }
                        FilledTonalButton(
                            onClick = { onDelete(currentTask) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = colorScheme.errorContainer,
                                contentColor = colorScheme.onErrorContainer
                            )
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(deleteLabel)
                        }
                    }
                }

                // 进度条
                if (currentTask.status == StatusEnum.LOADING || currentTask.status == StatusEnum.PAUSE) {
                    Spacer(Modifier.height(12.dp))
                    Column {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .height(8.dp),
                            color = when (currentTask.status) {
                                StatusEnum.PAUSE -> colorScheme.secondary
                                else -> colorScheme.primary
                            },
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "$currentIndex / $total",
                                style = typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${(progress * 100).toInt()}%",
                                style = typography.bodySmall,
                                color = colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "速度 ${currentTask.runtimeMetricSpeedText() ?: "--"}",
                                style = typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "剩余 ${currentTask.runtimeMetricRemainingText() ?: "--"}",
                                style = typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "并行 ${currentTask.activeParallelCount()}",
                                style = typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 错误信息
                val failedResultCount = remember(currentTask, taskState.revision) { taskState.getFailureCount(currentTask) }
                if (failedResultCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = colorScheme.errorContainer,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Error,
                                contentDescription = null,
                                tint = colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "$failedResultCount 个错误",
                                style = typography.bodySmall,
                                color = colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                // 成功信息
                if (currentTask.status == StatusEnum.SUCCESS && currentTask.result.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = currentTask.result.values.firstOrNull() ?: "完成",
                        style = typography.bodySmall,
                        color = colorScheme.primary
                    )
                }
            }
        }
    }
}
