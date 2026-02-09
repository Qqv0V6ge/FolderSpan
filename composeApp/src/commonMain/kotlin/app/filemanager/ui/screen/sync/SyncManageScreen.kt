package app.filemanager.ui.screen.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.SyncRunStatus
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.ui.state.main.SyncState
import app.filemanager.ui.state.main.SyncTask
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

object SyncManageScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        val tasks = syncState.tasks.toList().sortedByDescending { item -> item.updatedAt }
        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("同步管理") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { navigator.push(SyncEditScreen()) },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("新增任务") },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GridList(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    floatingActionButtonPadding = GridListFabPadding,
                ) {
                    items(tasks, key = { item -> item.id }) { task ->
                        SyncTaskCard(
                            task = task,
                            onClick = { navigator.push(SyncRunDetailScreen(task.id)) },
                            onViewDetail = { navigator.push(SyncRunDetailScreen(task.id)) },
                            onRun = {
                                syncState.runNow(task.id)
                                scope.launch {
                                    snackbarHostState.showSnackbar("已开始执行：${task.name.ifBlank { "未命名同步" }}")
                                }
                            },
                            onToggle = {
                                val nextEnabled = !task.enabled
                                syncState.updateEnabled(task.id, nextEnabled)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (nextEnabled) "已启用任务" else "已暂停任务"
                                    )
                                }
                            },
                            onEdit = { navigator.push(SyncEditScreen(task.id)) },
                            onDuplicate = {
                                syncState.duplicateTask(task.id)
                                scope.launch {
                                    snackbarHostState.showSnackbar("已复制任务")
                                }
                            },
                            onDelete = {
                                scope.launch {
                                    val snackbarResult = snackbarHostState.showSnackbar(
                                        message = "确认删除任务：${task.name.ifBlank { "未命名同步" }}？",
                                        actionLabel = "删除",
                                        withDismissAction = true,
                                    )
                                    if (snackbarResult == SnackbarResult.ActionPerformed) {
                                        syncState.deleteTask(task.id)
                                        snackbarHostState.showSnackbar(
                                            "已删除任务：${task.name.ifBlank { "未命名同步" }}"
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncTaskCard(
    task: SyncTask,
    onClick: () -> Unit,
    onViewDetail: () -> Unit,
    onRun: () -> Unit,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val statusText = statusLabel(task.lastStatus)
    val scheduleText = when (task.scheduleType) {
        SyncScheduleType.Manual -> "手动"
        SyncScheduleType.Interval -> "每 ${task.intervalMinutes} 分钟"
    }
    val sourceLabel = endpointText(task.sourceType.name, task.sourceRef, task.sourcePath)
    val targetLabel = endpointText(task.targetType.name, task.targetRef, task.targetPath)
    var menuExpanded by remember(task.id) { mutableStateOf(false) }
    val statusTint = when (task.lastStatus) {
        SyncRunStatus.Success -> MaterialTheme.colorScheme.primary
        SyncRunStatus.Failure -> MaterialTheme.colorScheme.error
        SyncRunStatus.PartialSuccess -> MaterialTheme.colorScheme.tertiary
        SyncRunStatus.Running,
        SyncRunStatus.Queued,
        -> MaterialTheme.colorScheme.tertiary

        SyncRunStatus.Canceled,
        SyncRunStatus.Idle,
        -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = task.name.ifBlank { "未命名同步" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$sourceLabel → $targetLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = statusTint,
                    maxLines = 1,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(
                        text = scheduleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilledTonalIconButton(onClick = onRun) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "立即执行")
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("详情") },
                                onClick = {
                                    menuExpanded = false
                                    onViewDetail()
                                },
                                leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("编辑") },
                                onClick = {
                                    menuExpanded = false
                                    onEdit()
                                },
                                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text(if (task.enabled) "暂停" else "启用") },
                                onClick = {
                                    menuExpanded = false
                                    onToggle()
                                },
                                leadingIcon = {
                                    Icon(
                                        if (task.enabled) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = null
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("复制") },
                                onClick = {
                                    menuExpanded = false
                                    onDuplicate()
                                },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("删除") },
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                },
                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun statusLabel(status: SyncRunStatus): String {
    return when (status) {
        SyncRunStatus.Idle -> "空闲"
        SyncRunStatus.Queued -> "排队中"
        SyncRunStatus.Running -> "执行中"
        SyncRunStatus.Success -> "成功"
        SyncRunStatus.PartialSuccess -> "部分成功"
        SyncRunStatus.Failure -> "失败"
        SyncRunStatus.Canceled -> "已取消"
    }
}

private fun endpointText(type: String, ref: String, path: String): String {
    val endpoint = when (type) {
        "Local" -> "本地"
        "Device" -> "设备(${ref.ifBlank { "?" }})"
        "Network" -> "网络(${ref.ifBlank { "?" }})"
        else -> type
    }
    return "$endpoint:$path"
}
