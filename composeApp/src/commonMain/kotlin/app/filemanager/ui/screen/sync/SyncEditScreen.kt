package app.filemanager.ui.screen.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.SyncConflictPolicy
import app.filemanager.ui.state.main.SyncEndpoint
import app.filemanager.ui.state.main.SyncEndpointType
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.ui.state.main.SyncState
import app.filemanager.ui.state.main.SyncTask
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject

class SyncEditScreen(
    private val taskId: Long? = null,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val revision = syncState.revision
        val snackbarHostState = remember { SnackbarHostState() }

        val editingTask = remember(revision, taskId) {
            taskId?.let { item -> syncState.getTask(item) }
        }
        val template = remember(editingTask) {
            editingTask ?: syncState.newTaskTemplate()
        }

        val endpoints = syncState.availableEndpoints()

        var name by rememberSaveable(taskId) { mutableStateOf(template.name) }
        var enabled by rememberSaveable(taskId) { mutableStateOf(template.enabled) }
        var sourceType by rememberSaveable(taskId) { mutableStateOf(template.sourceType) }
        var sourceRef by rememberSaveable(taskId) { mutableStateOf(template.sourceRef) }
        var sourcePath by rememberSaveable(taskId) { mutableStateOf(template.sourcePath) }
        var targetType by rememberSaveable(taskId) { mutableStateOf(template.targetType) }
        var targetRef by rememberSaveable(taskId) { mutableStateOf(template.targetRef) }
        var targetPath by rememberSaveable(taskId) { mutableStateOf(template.targetPath) }
        var includeSubdirectories by rememberSaveable(taskId) { mutableStateOf(template.includeSubdirectories) }
        var includeEmptyDirectories by rememberSaveable(taskId) { mutableStateOf(template.includeEmptyDirectories) }
        var filterRaw by rememberSaveable(taskId) { mutableStateOf(template.filterRaw) }
        var conflictPolicy by rememberSaveable(taskId) { mutableStateOf(template.conflictPolicy) }
        var scheduleType by rememberSaveable(taskId) { mutableStateOf(template.scheduleType) }
        var intervalMinutesText by rememberSaveable(taskId) {
            mutableStateOf(template.intervalMinutes.takeIf { item -> item > 0 }?.toString() ?: "15")
        }
        var retryLimitText by rememberSaveable(taskId) { mutableStateOf(template.retryLimit.toString()) }
        var timeoutText by rememberSaveable(taskId) { mutableStateOf(template.timeoutSeconds.toString()) }
        var concurrencyText by rememberSaveable(taskId) { mutableStateOf(template.concurrency.toString()) }
        var cron by rememberSaveable(taskId) { mutableStateOf(template.cron) }

        fun labelForType(type: SyncEndpointType): String {
            return when (type) {
                SyncEndpointType.Local -> "本地"
                SyncEndpointType.Device -> "设备"
                SyncEndpointType.Network -> "网络"
            }
        }

        fun optionsFor(type: SyncEndpointType, requireReadable: Boolean): List<SyncEndpoint> {
            return endpoints.filter { item ->
                item.type == type && if (requireReadable) item.canRead else item.canWrite
            }
        }

        fun selectedRefLabel(type: SyncEndpointType, ref: String, requireReadable: Boolean): String {
            if (type == SyncEndpointType.Local) return "本地"
            return optionsFor(type, requireReadable).firstOrNull { item -> item.ref == ref }?.label ?: ""
        }

        val sourceOptions = optionsFor(sourceType, requireReadable = true)
        val targetOptions = optionsFor(targetType, requireReadable = false)

        LaunchedEffect(sourceType, sourceOptions) {
            if (sourceType == SyncEndpointType.Local) {
                sourceRef = ""
            } else if (sourceOptions.none { item -> item.ref == sourceRef }) {
                sourceRef = sourceOptions.firstOrNull()?.ref.orEmpty()
            }
        }
        LaunchedEffect(targetType, targetOptions) {
            if (targetType == SyncEndpointType.Local) {
                targetRef = ""
            } else if (targetOptions.none { item -> item.ref == targetRef }) {
                targetRef = targetOptions.firstOrNull()?.ref.orEmpty()
            }
        }

        val validationError = remember(
            name,
            sourceType,
            sourceRef,
            sourcePath,
            targetType,
            targetRef,
            targetPath,
            revision,
        ) {
            syncState.validateTask(
                name = name,
                sourceType = sourceType,
                sourceRef = sourceRef,
                sourcePath = sourcePath,
                targetType = targetType,
                targetRef = targetRef,
                targetPath = targetPath,
            )
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(if (editingTask == null) "新增同步" else "编辑同步")
                    },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                val retryLimit = retryLimitText.toIntOrNull()?.coerceAtLeast(0) ?: 0
                                val timeout = timeoutText.toIntOrNull()?.coerceAtLeast(1) ?: 600
                                val concurrency = concurrencyText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                                val interval = intervalMinutesText.toLongOrNull()?.coerceAtLeast(1L) ?: 15L

                                val task = SyncTask(
                                    id = template.id,
                                    name = name.trim(),
                                    enabled = enabled,
                                    sourceType = sourceType,
                                    sourceRef = sourceRef,
                                    sourcePath = sourcePath.trim(),
                                    targetType = targetType,
                                    targetRef = targetRef,
                                    targetPath = targetPath.trim(),
                                    includeSubdirectories = includeSubdirectories,
                                    includeEmptyDirectories = includeEmptyDirectories,
                                    filterRaw = filterRaw.trim(),
                                    conflictPolicy = conflictPolicy,
                                    retryLimit = retryLimit,
                                    timeoutSeconds = timeout,
                                    concurrency = concurrency,
                                    scheduleType = scheduleType,
                                    intervalMinutes = interval,
                                    cron = cron.trim(),
                                    createdAt = template.createdAt,
                                )
                                val result = syncState.createOrUpdateTask(task)
                                if (result.isSuccess) {
                                    navigator.pop()
                                }
                            },
                            enabled = validationError == null,
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            GridList(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxWidth(),
                floatingActionButtonPadding = GridListFabPadding,
            ) {
                item {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ElevatedCard(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("基础", style = MaterialTheme.typography.titleMedium)
                                TextField(
                                    value = name,
                                    onValueChange = { item -> name = item },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("任务名称") },
                                    supportingText = {
                                        if (validationError != null) {
                                            Text(validationError)
                                        }
                                    },
                                    isError = validationError != null,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("启用任务")
                                    Switch(checked = enabled, onCheckedChange = { item -> enabled = item })
                                }
                            }
                        }

                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("来源")
                                EditableExposedDropdownMenu(
                                    options = SyncEndpointType.entries.map { labelForType(it) },
                                    value = labelForType(sourceType),
                                    onValueChange = { selected ->
                                        sourceType = SyncEndpointType.entries.firstOrNull { labelForType(it) == selected }
                                            ?: sourceType
                                    },
                                    readOnly = true,
                                    label = { Text("来源类型") },
                                )
                                if (sourceType != SyncEndpointType.Local) {
                                    if (sourceOptions.isEmpty()) {
                                        Text(
                                            text = "暂无可用来源端点（需支持读取）",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        EditableExposedDropdownMenu(
                                            options = sourceOptions.map { item -> item.label },
                                            value = selectedRefLabel(sourceType, sourceRef, requireReadable = true),
                                            onValueChange = { selected ->
                                                sourceRef = sourceOptions.firstOrNull { item -> item.label == selected }
                                                    ?.ref
                                                    .orEmpty()
                                            },
                                            readOnly = true,
                                            label = { Text("来源端点") },
                                        )
                                    }
                                }
                                TextField(
                                    value = sourcePath,
                                    onValueChange = { item -> sourcePath = item },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("来源路径") },
                                )
                            }
                        }

                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("目标")
                                EditableExposedDropdownMenu(
                                    options = SyncEndpointType.entries.map { labelForType(it) },
                                    value = labelForType(targetType),
                                    onValueChange = { selected ->
                                        targetType = SyncEndpointType.entries.firstOrNull { labelForType(it) == selected }
                                            ?: targetType
                                    },
                                    readOnly = true,
                                    label = { Text("目标类型") },
                                )
                                if (targetType != SyncEndpointType.Local) {
                                    if (targetOptions.isEmpty()) {
                                        Text(
                                            text = "暂无可用目标端点（需支持写入）",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        EditableExposedDropdownMenu(
                                            options = targetOptions.map { item -> item.label },
                                            value = selectedRefLabel(targetType, targetRef, requireReadable = false),
                                            onValueChange = { selected ->
                                                targetRef = targetOptions.firstOrNull { item -> item.label == selected }
                                                    ?.ref
                                                    .orEmpty()
                                            },
                                            readOnly = true,
                                            label = { Text("目标端点") },
                                        )
                                    }
                                }
                                TextField(
                                    value = targetPath,
                                    onValueChange = { item -> targetPath = item },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("目标路径") },
                                )
                            }
                        }

                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("策略")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SyncConflictPolicy.entries.forEach { policy ->
                                        FilterChip(
                                            selected = conflictPolicy == policy,
                                            onClick = { conflictPolicy = policy },
                                            label = {
                                                Text(
                                                    when (policy) {
                                                        SyncConflictPolicy.Replace -> "覆盖"
                                                        SyncConflictPolicy.Skip -> "跳过"
                                                        SyncConflictPolicy.Rename -> "重命名"
                                                    }
                                                )
                                            }
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("包含子目录")
                                    Switch(
                                        checked = includeSubdirectories,
                                        onCheckedChange = { item -> includeSubdirectories = item }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("同步空目录")
                                    Switch(
                                        checked = includeEmptyDirectories,
                                        onCheckedChange = { item -> includeEmptyDirectories = item }
                                    )
                                }
                                TextField(
                                    value = filterRaw,
                                    onValueChange = { item -> filterRaw = item },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("过滤规则") },
                                    supportingText = { Text("例如: *.tmp,*.log") }
                                )
                            }
                        }

                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("调度")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = scheduleType == SyncScheduleType.Manual,
                                        onClick = { scheduleType = SyncScheduleType.Manual },
                                        label = { Text("手动") },
                                        leadingIcon = {
                                            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                        }
                                    )
                                    FilterChip(
                                        selected = scheduleType == SyncScheduleType.Interval,
                                        onClick = { scheduleType = SyncScheduleType.Interval },
                                        label = { Text("间隔") },
                                        leadingIcon = {
                                            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                        }
                                    )
                                }
                                if (scheduleType == SyncScheduleType.Interval) {
                                    TextField(
                                        value = intervalMinutesText,
                                        onValueChange = { item -> intervalMinutesText = item },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("间隔分钟") },
                                    )
                                    TextField(
                                        value = cron,
                                        onValueChange = { item -> cron = item },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("Cron(预留)") },
                                    )
                                }
                                TextField(
                                    value = retryLimitText,
                                    onValueChange = { item -> retryLimitText = item },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("重试次数") },
                                )
                                TextField(
                                    value = timeoutText,
                                    onValueChange = { item -> timeoutText = item },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("超时(秒)") },
                                )
                                TextField(
                                    value = concurrencyText,
                                    onValueChange = { item -> concurrencyText = item },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("并发") },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
