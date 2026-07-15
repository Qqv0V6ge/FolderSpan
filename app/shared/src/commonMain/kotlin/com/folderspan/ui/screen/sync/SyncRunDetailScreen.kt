package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.extensions.timestampToYMDHM
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.grid.GridListFabPadding
import com.folderspan.ui.components.model.StringMapUiState
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.state.main.*
import com.folderspan.utils.executeAsListAwait
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

class SyncRunDetailScreen(
    private val taskId: Long,
) : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val deviceState = koinInject<DeviceState>()
        val database = koinInject<FolderSpanDatabase>()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var confirmClearRecords by remember(taskId) { mutableStateOf(false) }

        val task = syncState.getTask(taskId)
        val records = syncState.recordsFor(taskId)
        val showClearRecordsAction = task != null && records.isNotEmpty()
        val connectedDeviceNameById = deviceState.devices.associate { item -> item.id to item.name }
        val taskDeviceIds = remember(task) {
            buildSet {
                task?.let { item ->
                    if (item.sourceType == SyncEndpointType.Device && item.sourceRef.isNotBlank()) {
                        add(item.sourceRef)
                    }
                    if (item.targetType == SyncEndpointType.Device && item.targetRef.isNotBlank()) {
                        add(item.targetRef)
                    }
                }
            }
        }
        var persistedDeviceNameById by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        LaunchedEffect(taskDeviceIds) {
            if (taskDeviceIds.isEmpty()) {
                persistedDeviceNameById = emptyMap()
                return@LaunchedEffect
            }
            val dbDevices = withContext(Dispatchers.Default) {
                database.deviceQueries.queryByIds(taskDeviceIds).executeAsListAwait()
            }
            persistedDeviceNameById = dbDevices.associate { item -> item.id to item.name }
        }
        val deviceNameById = persistedDeviceNameById + connectedDeviceNameById

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(task?.name?.ifBlank { "运行详情" } ?: "运行详情")
                    },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        if (task != null) {
                            IconButton(onClick = { navigator.push(SyncEditScreen(task.id)) }) {
                                Icon(Icons.Default.Edit, contentDescription = "编辑")
                            }
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = if (showClearRecordsAction) {
                {
                    ExtendedFloatingActionButton(
                        onClick = { confirmClearRecords = true },
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        icon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        text = { Text("清空记录") },
                    )
                }
            } else {
                null
            },
        ) { paddingValues ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(vertical = 8.dp),
                verticalSpacing = 10.dp,
                horizontalSpacing = 10.dp,
                floatingActionButtonPadding = if (showClearRecordsAction) GridListFabPadding else 0.dp,
            ) {
                if (task == null) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        ) {
                            Text(
                                text = "任务不存在或已删除",
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                } else {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SyncTaskSummaryCard(task, StringMapUiState(deviceNameById))
                    }

                    if (records.isEmpty()) {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                )
                            ) {
                                Text(
                                    text = "暂无运行记录",
                                    modifier = Modifier.padding(14.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    } else {
                        items(records, key = { item -> item.runId }) { record ->
                            SyncRunRecordCard(
                                task = task,
                                record = record,
                                onRetry = {
                                    syncState.retryFailedItems(task.id, record.runId)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("已触发重试失败项")
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        if (confirmClearRecords && task != null) {
            AlertDialog(
                onDismissRequest = { confirmClearRecords = false },
                icon = { Icon(Icons.Default.Delete, contentDescription = null) },
                title = { Text("清空执行记录？") },
                text = {
                    Text("将清空当前任务的 ${records.size} 条执行记录。此操作不能撤销。")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            syncState.clearRunRecords(task.id)
                            confirmClearRecords = false
                            scope.launch {
                                snackbarHostState.showSnackbar("已清空执行记录")
                            }
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text("清空")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClearRecords = false }) {
                        Text("取消")
                    }
                },
            )
        }
    }
}

@Composable
private fun SyncTaskSummaryCard(task: SyncTask, deviceNameByIdUiState: StringMapUiState) {
    val scheduleText = when (task.scheduleType) {
        SyncScheduleType.Manual -> "手动"
        SyncScheduleType.Interval -> "每 ${task.intervalMinutes} 分钟"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RectangleShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = task.name.ifBlank { "未命名同步" },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "来源：${endpointText(task.sourceType.name, task.sourceRef, task.sourcePath, deviceNameByIdUiState.items)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "目标：${endpointText(task.targetType.name, task.targetRef, task.targetPath, deviceNameByIdUiState.items)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "调度：$scheduleText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SyncRunRecordCard(
    task: SyncTask,
    record: SyncRunRecord,
    onRetry: () -> Unit,
) {
    val runTimeText = remember(record.startedAt, record.endedAt) {
        "开始 ${record.startedAt.timestampToYMDHM()} · 结束 ${record.endedAt.timestampToYMDHM()}"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "${record.trigger} · ${statusLabel(record.status)}",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = "成功 ${record.successCount}/${record.totalCount} · 失败 ${record.failureCount}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = runTimeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            record.items.take(8).forEach { item ->
                Text(
                    text = "${if (item.success) "✓" else "✗"} ${item.path} ${item.message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.success) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (record.failureCount > 0) {
                AssistChip(
                    onClick = onRetry,
                    label = { Text("重试失败项") },
                    leadingIcon = {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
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

private fun endpointText(
    type: String,
    ref: String,
    path: String,
    deviceNameById: Map<String, String>,
): String {
    val endpoint = when (type) {
        "Local" -> "本地"
        "Device" -> {
            val deviceName = deviceNameById[ref].orEmpty()
            "设备(${deviceName.ifBlank { "?" }})"
        }
        "Network" -> "网络(${ref.ifBlank { "?" }})"
        else -> type
    }
    return "$endpoint:$path"
}
