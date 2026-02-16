package app.filemanager.ui.screen.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.Local
import app.filemanager.data.main.network.buildProtocolId
import app.filemanager.db.FileManagerDatabase
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.network.NetworkEditSectionTitle
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.ui.state.main.SyncConflictPolicy
import app.filemanager.ui.state.main.SyncEndpoint
import app.filemanager.ui.state.main.SyncEndpointType
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.ui.state.main.SyncState
import app.filemanager.ui.state.main.SyncTask
import app.filemanager.utils.executeAsListAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class SyncEditScreen(
    private val taskId: Long? = null,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val deviceState = koinInject<DeviceState>()
        val networkState = koinInject<NetworkState>()
        val database = koinInject<FileManagerDatabase>()
        val coroutineScope = rememberCoroutineScope()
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
        var showSourcePathSelector by remember { mutableStateOf(false) }
        var selectedSourcePath by remember { mutableStateOf(sourcePath) }
        var showTargetPathSelector by remember { mutableStateOf(false) }
        var selectedTargetPath by remember { mutableStateOf(targetPath) }
        var persistedDeviceNameById by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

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

        val connectedDeviceNameById = deviceState.devices.associate { item -> item.id to item.name }
        val deviceNameById = persistedDeviceNameById + connectedDeviceNameById

        fun savedEndpointLabel(type: SyncEndpointType, ref: String): String {
            return when (type) {
                SyncEndpointType.Local -> "本地"
                SyncEndpointType.Device -> {
                    val name = deviceNameById[ref]
                    if (name.isNullOrBlank()) "设备（$ref）" else "$name（离线）"
                }

                SyncEndpointType.Network -> "已保存网络端点（当前不可用）"
            }
        }

        fun withSavedEndpoint(
            type: SyncEndpointType,
            options: List<SyncEndpoint>,
            currentRef: String,
        ): List<SyncEndpoint> {
            if (type == SyncEndpointType.Local || currentRef.isBlank()) return options
            if (options.any { item -> item.ref == currentRef }) return options
            return listOf(
                SyncEndpoint(
                    type = type,
                    ref = currentRef,
                    label = savedEndpointLabel(type, currentRef),
                    canRead = true,
                    canWrite = true,
                )
            ) + options
        }

        fun selectedRefLabel(type: SyncEndpointType, ref: String, options: List<SyncEndpoint>): String {
            if (type == SyncEndpointType.Local) return "本地"
            return options.firstOrNull { item -> item.ref == ref }?.label
                ?: if (ref.isNotBlank()) savedEndpointLabel(type, ref) else ""
        }

        val sourceOptions = optionsFor(sourceType, requireReadable = true)
        val targetOptions = optionsFor(targetType, requireReadable = false)
        val sourceDisplayOptions = withSavedEndpoint(sourceType, sourceOptions, sourceRef)
        val targetDisplayOptions = withSavedEndpoint(targetType, targetOptions, targetRef)
        val sourceSelectorDesk = when (sourceType) {
            SyncEndpointType.Local -> Local()
            SyncEndpointType.Device -> deviceState.devices.firstOrNull { item -> item.id == sourceRef }
            SyncEndpointType.Network -> networkState.networks.firstOrNull { item -> item.buildProtocolId() == sourceRef }
        }
        val targetSelectorDesk = when (targetType) {
            SyncEndpointType.Local -> Local()
            SyncEndpointType.Device -> deviceState.devices.firstOrNull { item -> item.id == targetRef }
            SyncEndpointType.Network -> networkState.networks.firstOrNull { item -> item.buildProtocolId() == targetRef }
        }

        val taskDeviceIds = remember(sourceType, sourceRef, targetType, targetRef) {
            buildSet {
                if (sourceType == SyncEndpointType.Device && sourceRef.isNotBlank()) {
                    add(sourceRef)
                }
                if (targetType == SyncEndpointType.Device && targetRef.isNotBlank()) {
                    add(targetRef)
                }
            }
        }
        LaunchedEffect(taskDeviceIds) {
            if (taskDeviceIds.isEmpty()) {
                persistedDeviceNameById = emptyMap()
                return@LaunchedEffect
            }
            val dbDevices = database.deviceQueries.queryByIds(taskDeviceIds).executeAsListAwait()
            persistedDeviceNameById = dbDevices.associate { item -> item.id to item.name }
        }

        LaunchedEffect(sourceType, sourceOptions) {
            if (sourceType == SyncEndpointType.Local) {
                sourceRef = ""
            } else if (sourceOptions.any { item -> item.ref == sourceRef }) {
                // keep current selection
            } else if (
                editingTask != null &&
                sourceType == editingTask.sourceType &&
                sourceRef == editingTask.sourceRef
            ) {
                // keep persisted endpoint for edit mode (may be offline)
            } else {
                sourceRef = sourceOptions.firstOrNull()?.ref.orEmpty()
            }
        }
        LaunchedEffect(targetType, targetOptions) {
            if (targetType == SyncEndpointType.Local) {
                targetRef = ""
            } else if (targetOptions.any { item -> item.ref == targetRef }) {
                // keep current selection
            } else if (
                editingTask != null &&
                targetType == editingTask.targetType &&
                targetRef == editingTask.targetRef
            ) {
                // keep persisted endpoint for edit mode (may be offline)
            } else {
                targetRef = targetOptions.firstOrNull()?.ref.orEmpty()
            }
        }

        val strictEndpointValidation = editingTask == null

        val validationError = remember(
            name,
            sourceType,
            sourceRef,
            sourcePath,
            targetType,
            targetRef,
            targetPath,
            revision,
            strictEndpointValidation,
        ) {
            syncState.validateTask(
                name = name,
                sourceType = sourceType,
                sourceRef = sourceRef,
                sourcePath = sourcePath,
                targetType = targetType,
                targetRef = targetRef,
                targetPath = targetPath,
                strictEndpointAvailability = strictEndpointValidation,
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
                    }
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    text = { Text("保存") },
                    icon = { Icon(Icons.Default.Check, contentDescription = null) },
                    onClick = {
                        if (validationError != null) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(validationError)
                            }
                            return@ExtendedFloatingActionButton
                        }
                        coroutineScope.launch {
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
                            } else {
                                snackbarHostState.showSnackbar(
                                    result.exceptionOrNull()?.message ?: "保存失败"
                                )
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
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalSpacing = 16.dp,
                horizontalSpacing = 16.dp,
                floatingActionButtonPadding = GridListFabPadding,
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle("基础")
                }
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { item -> name = item },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("任务名称") },
                        supportingText = {
                            if (validationError != null) {
                                Text(validationError, color = MaterialTheme.colorScheme.error)
                            }
                        },
                        isError = validationError != null,
                        singleLine = true,
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("启用任务")
                        Switch(checked = enabled, onCheckedChange = { item -> enabled = item })
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle("来源")
                }
                item {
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
                }
                if (sourceType != SyncEndpointType.Local) {
                    item {
                        EditableExposedDropdownMenu(
                            options = sourceDisplayOptions.map { item -> item.label },
                            value = selectedRefLabel(sourceType, sourceRef, sourceDisplayOptions),
                            onValueChange = { selected ->
                                sourceRef = sourceDisplayOptions.firstOrNull { item -> item.label == selected }
                                    ?.ref
                                    .orEmpty()
                            },
                            readOnly = true,
                            label = { Text("来源端点") },
                        )
                    }
                    if (sourceOptions.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                text = "暂无可用来源端点（需支持读取）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = sourcePath,
                        onValueChange = { item -> sourcePath = item },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("来源路径") },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    if (sourceType != SyncEndpointType.Local && sourceRef.isBlank()) {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("请先选择来源端点")
                                        }
                                        return@IconButton
                                    }
                                    val sourceDesk = sourceSelectorDesk
                                    if (sourceDesk == null) {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("来源端点不可用，无法选择路径")
                                        }
                                        return@IconButton
                                    }
                                    selectedSourcePath = sourcePath.ifBlank { sourceDesk.pathSeparator }
                                    showSourcePathSelector = true
                                }
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = "选择来源路径")
                            }
                        },
                        singleLine = true,
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle("目标")
                }
                item {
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
                }
                if (targetType != SyncEndpointType.Local) {
                    item {
                        EditableExposedDropdownMenu(
                            options = targetDisplayOptions.map { item -> item.label },
                            value = selectedRefLabel(targetType, targetRef, targetDisplayOptions),
                            onValueChange = { selected ->
                                targetRef = targetDisplayOptions.firstOrNull { item -> item.label == selected }
                                    ?.ref
                                    .orEmpty()
                            },
                            readOnly = true,
                            label = { Text("目标端点") },
                        )
                    }
                    if (targetOptions.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                text = "暂无可用目标端点（需支持写入）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = targetPath,
                        onValueChange = { item -> targetPath = item },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("目标路径") },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    if (targetType != SyncEndpointType.Local && targetRef.isBlank()) {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("请先选择目标端点")
                                        }
                                        return@IconButton
                                    }
                                    val targetDesk = targetSelectorDesk
                                    if (targetDesk == null) {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("目标端点不可用，无法选择路径")
                                        }
                                        return@IconButton
                                    }
                                    selectedTargetPath = targetPath.ifBlank { targetDesk.pathSeparator }
                                    showTargetPathSelector = true
                                }
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = "选择目标路径")
                            }
                        },
                        singleLine = true,
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle("策略")
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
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
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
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
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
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
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = filterRaw,
                        onValueChange = { item -> filterRaw = item },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("过滤规则") },
                        minLines = 3,
                        maxLines = 8,
                        supportingText = { Text("每行一个规则，例如: *.tmp\n*.log") }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    NetworkEditSectionTitle("调度")
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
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
                }
                if (scheduleType == SyncScheduleType.Interval) {
                    item {
                        OutlinedTextField(
                            value = intervalMinutesText,
                            onValueChange = { item -> intervalMinutesText = item },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("间隔分钟") },
                            singleLine = true,
                        )
                    }
                    item {
                        OutlinedTextField(
                            value = cron,
                            onValueChange = { item -> cron = item },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Cron(预留)") },
                            singleLine = true,
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = retryLimitText,
                        onValueChange = { item -> retryLimitText = item },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("重试次数") },
                        singleLine = true,
                    )
                }
                item {
                    OutlinedTextField(
                        value = timeoutText,
                        onValueChange = { item -> timeoutText = item },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("超时(秒)") },
                        singleLine = true,
                    )
                }
                item {
                    OutlinedTextField(
                        value = concurrencyText,
                        onValueChange = { item -> concurrencyText = item },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("并发") },
                        singleLine = true,
                    )
                }
            }
        }

        if (showSourcePathSelector && sourceSelectorDesk != null) {
            AlertDialog(
                onDismissRequest = { showSourcePathSelector = false },
                title = { Text("选择来源路径") },
                text = {
                    FileSelector(
                        deskType = sourceSelectorDesk,
                        openPath = selectedSourcePath.ifBlank { sourceSelectorDesk.pathSeparator },
                        isSingleSelection = true,
                        onFilesSelected = { files ->
                            files.lastOrNull()?.let { selected ->
                                selectedSourcePath = selected.path
                            }
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            sourcePath = selectedSourcePath
                            showSourcePathSelector = false
                        },
                        enabled = selectedSourcePath.isNotBlank(),
                    ) {
                        Text("完成")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSourcePathSelector = false }) {
                        Text("取消")
                    }
                }
            )
        }

        if (showTargetPathSelector && targetSelectorDesk != null) {
            AlertDialog(
                onDismissRequest = { showTargetPathSelector = false },
                title = { Text("选择目标路径") },
                text = {
                    FileSelector(
                        deskType = targetSelectorDesk,
                        openPath = selectedTargetPath.ifBlank { targetSelectorDesk.pathSeparator },
                        isSingleSelection = true,
                        onFilesSelected = { files ->
                            files.lastOrNull()?.let { selected ->
                                selectedTargetPath = selected.path
                            }
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            targetPath = selectedTargetPath
                            showTargetPathSelector = false
                        },
                        enabled = selectedTargetPath.isNotBlank(),
                    ) {
                        Text("完成")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showTargetPathSelector = false }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}
