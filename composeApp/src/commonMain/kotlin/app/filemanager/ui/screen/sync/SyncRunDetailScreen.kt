package app.filemanager.ui.screen.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.timestampToYMDHM
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.SyncEndpointType
import app.filemanager.ui.state.main.SyncRunRecord
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.ui.state.main.SyncState
import app.filemanager.ui.state.main.SyncTask
import app.filemanager.utils.executeAsListAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class SyncRunDetailScreen(
    private val taskId: Long,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val deviceState = koinInject<DeviceState>()
        val database = koinInject<FileManagerDatabase>()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        val task = syncState.getTask(taskId)
        val records = syncState.recordsFor(taskId)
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
            val dbDevices = database.deviceQueries.queryByIds(taskDeviceIds).executeAsListAwait()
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
        ) { paddingValues ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(vertical = 8.dp),
                verticalSpacing = 10.dp,
                horizontalSpacing = 10.dp,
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
                        SyncTaskSummaryCard(task, deviceNameById)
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
    }
}

@Composable
private fun SyncTaskSummaryCard(task: SyncTask, deviceNameById: Map<String, String>) {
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
                text = "来源：${endpointText(task.sourceType.name, task.sourceRef, task.sourcePath, deviceNameById)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "目标：${endpointText(task.targetType.name, task.targetRef, task.targetPath, deviceNameById)}",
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
                text = "开始 ${record.startedAt.timestampToYMDHM()} · 结束 ${record.endedAt.timestampToYMDHM()}",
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

private fun statusLabel(status: app.filemanager.ui.state.main.SyncRunStatus): String {
    return when (status) {
        app.filemanager.ui.state.main.SyncRunStatus.Idle -> "空闲"
        app.filemanager.ui.state.main.SyncRunStatus.Queued -> "排队中"
        app.filemanager.ui.state.main.SyncRunStatus.Running -> "执行中"
        app.filemanager.ui.state.main.SyncRunStatus.Success -> "成功"
        app.filemanager.ui.state.main.SyncRunStatus.PartialSuccess -> "部分成功"
        app.filemanager.ui.state.main.SyncRunStatus.Failure -> "失败"
        app.filemanager.ui.state.main.SyncRunStatus.Canceled -> "已取消"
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
