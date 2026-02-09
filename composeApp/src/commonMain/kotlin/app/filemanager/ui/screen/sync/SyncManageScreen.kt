package app.filemanager.ui.screen.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.extensions.timestampToYMDHM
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
import org.koin.compose.koinInject

object SyncManageScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val revision = syncState.revision
        val snackbarHostState = remember { SnackbarHostState() }

        val tasks = remember(revision) {
            syncState.tasks.toList().sortedByDescending { item -> item.updatedAt }
        }
        var selectedTaskId by remember { mutableStateOf<Long?>(null) }
        val selectedTask = remember(selectedTaskId, revision) {
            selectedTaskId?.let { item -> syncState.getTask(item) }
        }
        val selectedRecords = remember(selectedTaskId, revision) {
            selectedTaskId?.let { item -> syncState.recordsFor(item) }.orEmpty()
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("同步管理") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        IconButton(onClick = { navigator.push(SyncEditScreen()) }) {
                            Icon(Icons.Default.Add, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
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
                            selected = selectedTaskId == task.id,
                            onClick = { selectedTaskId = task.id },
                            onRun = { syncState.runNow(task.id) },
                            onToggle = { syncState.updateEnabled(task.id, !task.enabled) },
                            onEdit = { navigator.push(SyncEditScreen(task.id)) },
                            onDuplicate = { syncState.duplicateTask(task.id) },
                            onDelete = {
                                if (selectedTaskId == task.id) {
                                    selectedTaskId = null
                                }
                                syncState.deleteTask(task.id)
                            }
                        )
                    }
                }

                if (selectedTask != null) {
                    SyncRunPanel(
                        task = selectedTask,
                        records = selectedRecords,
                        onRetry = { runId -> syncState.retryFailedItems(selectedTask.id, runId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncTaskCard(
    task: SyncTask,
    selected: Boolean,
    onClick: () -> Unit,
    onRun: () -> Unit,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val statusText = when (task.lastStatus) {
        SyncRunStatus.Idle -> "空闲"
        SyncRunStatus.Queued -> "排队中"
        SyncRunStatus.Running -> "执行中"
        SyncRunStatus.Success -> "成功"
        SyncRunStatus.PartialSuccess -> "部分成功"
        SyncRunStatus.Failure -> "失败"
        SyncRunStatus.Canceled -> "已取消"
    }
    val scheduleText = when (task.scheduleType) {
        SyncScheduleType.Manual -> "手动"
        SyncScheduleType.Interval -> "每 ${task.intervalMinutes} 分钟"
    }
    val sourceLabel = endpointText(task.sourceType.name, task.sourceRef, task.sourcePath)
    val targetLabel = endpointText(task.targetType.name, task.targetRef, task.targetPath)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = task.name.ifBlank { "未命名同步" },
                    style = MaterialTheme.typography.titleMedium,
                )
                AssistChip(
                    onClick = { },
                    label = {
                        Text(
                            if (task.enabled) "$statusText / 启用" else "$statusText / 暂停"
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }
            Text(
                text = "$sourceLabel → $targetLabel",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(14.dp))
                Text(
                    text = scheduleText,
                    style = MaterialTheme.typography.bodySmall,
                )
                val lastRunText = if (task.lastRunAt > 0) {
                    task.lastRunAt.timestampToYMDHM()
                } else {
                    "未运行"
                }
                Text(
                    text = "上次: $lastRunText",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (task.lastMessage.isNotBlank()) {
                Text(
                    text = task.lastMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onRun) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "立即执行")
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        if (task.enabled) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "启停"
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Sync, contentDescription = "编辑")
                }
                IconButton(onClick = onDuplicate) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "删除")
                }
            }
        }
    }
}

@Composable
private fun SyncRunPanel(
    task: SyncTask,
    records: List<app.filemanager.ui.state.main.SyncRunRecord>,
    onRetry: (Long) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "运行详情 · ${task.name.ifBlank { "未命名同步" }}",
                style = MaterialTheme.typography.titleMedium,
            )
            if (records.isEmpty()) {
                Text("暂无运行记录", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            val latest = records.first()
            Text(
                text = "状态: ${latest.status}，成功 ${latest.successCount}/${latest.totalCount}，失败 ${latest.failureCount}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "开始: ${latest.startedAt.timestampToYMDHM()}，结束: ${latest.endedAt.timestampToYMDHM()}",
                style = MaterialTheme.typography.bodySmall,
            )
            latest.items.take(5).forEach { item ->
                Text(
                    text = "${if (item.success) "✓" else "✗"} ${item.path} ${item.message}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (latest.failureCount > 0) {
                AssistChip(
                    onClick = { onRetry(latest.runId) },
                    label = { Text("重试失败项") },
                    leadingIcon = {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }
        }
    }
}

private fun endpointText(type: String, ref: String, path: String): String {
    val endpoint = when (type) {
        "Local" -> "Local"
        "Device" -> "Device(${ref.ifBlank { "?" }})"
        "Network" -> "Network(${ref.ifBlank { "?" }})"
        else -> type
    }
    return "$endpoint:$path"
}
