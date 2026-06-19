package app.filemanager.ui.screen.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.db.FileManagerDatabase
import app.filemanager.ui.components.filter.FilterOptionChip
import app.filemanager.ui.components.filter.FilterSectionCard
import app.filemanager.ui.components.filter.FilterSheetFrame
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.model.StringMapUiState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.*
import app.filemanager.utils.executeAsListAwait
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private val SyncTaskIdSetSaver = listSaver<Set<Long>, Long>(
    save = { ids -> ids.toList() },
    restore = { values -> values.toSet() }
)

object SyncManageScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val syncState = koinInject<SyncState>()
        val deviceState = koinInject<DeviceState>()
        val database = koinInject<FileManagerDatabase>()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val filterSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        var selectionMode by rememberSaveable { mutableStateOf(false) }
        var selectedTaskIds by rememberSaveable(stateSaver = SyncTaskIdSetSaver) {
            mutableStateOf(emptySet())
        }

        var filterDialogOpen by rememberSaveable { mutableStateOf(false) }
        var filterQuery by rememberSaveable { mutableStateOf("") }
        var filterQueryDraft by rememberSaveable { mutableStateOf("") }
        var filterByName by rememberSaveable { mutableStateOf(true) }
        var filterByPath by rememberSaveable { mutableStateOf(true) }
        var enabledFilter by rememberSaveable { mutableStateOf(SyncEnabledFilter.All) }
        var statusFilter by rememberSaveable { mutableStateOf(SyncStatusFilter.All) }
        var scheduleFilter by rememberSaveable { mutableStateOf(SyncScheduleFilter.All) }
        var sourceTypeFilter by rememberSaveable { mutableStateOf(SyncEndpointFilter.All) }
        var targetTypeFilter by rememberSaveable { mutableStateOf(SyncEndpointFilter.All) }
        var sortOption by rememberSaveable { mutableStateOf(SyncSortOption.UpdatedAt) }
        var sortDirection by rememberSaveable { mutableStateOf(SyncSortDirection.Desc) }

        val tasks = syncState.tasks.toList()
        val connectedDeviceNameById = deviceState.devices.associate { item -> item.id to item.name }
        var persistedDeviceNameById by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        val taskDeviceIds = remember(tasks) {
            buildSet {
                tasks.forEach { task ->
                    if (task.sourceType == SyncEndpointType.Device && task.sourceRef.isNotBlank()) {
                        add(task.sourceRef)
                    }
                    if (task.targetType == SyncEndpointType.Device && task.targetRef.isNotBlank()) {
                        add(task.targetRef)
                    }
                }
            }
        }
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
        val normalizedQuery = remember(filterQuery) { filterQuery.trim() }
        val filteredTasks by remember(
            tasks,
            normalizedQuery,
            filterByName,
            filterByPath,
            enabledFilter,
            statusFilter,
            scheduleFilter,
            sourceTypeFilter,
            targetTypeFilter,
        ) {
            derivedStateOf {
                tasks.filter { task ->
                    val enabledMatched = when (enabledFilter) {
                        SyncEnabledFilter.All -> true
                        SyncEnabledFilter.Enabled -> task.scheduleType == SyncScheduleType.Interval && task.enabled
                        SyncEnabledFilter.Disabled -> task.scheduleType == SyncScheduleType.Interval && !task.enabled
                    }

                    val statusMatched = statusFilter.matches(task.lastStatus)
                    val scheduleMatched = scheduleFilter.matches(task.scheduleType)
                    val sourceTypeMatched = sourceTypeFilter.matches(task.sourceType)
                    val targetTypeMatched = targetTypeFilter.matches(task.targetType)

                    val queryMatched = if (normalizedQuery.isBlank()) {
                        true
                    } else {
                        val nameMatched = filterByName &&
                                task.name.contains(normalizedQuery, ignoreCase = true)
                        val pathMatched = filterByPath && (
                                task.sourcePath.contains(normalizedQuery, ignoreCase = true) ||
                                        task.targetPath.contains(normalizedQuery, ignoreCase = true) ||
                                        task.sourceRef.contains(normalizedQuery, ignoreCase = true) ||
                                        task.targetRef.contains(normalizedQuery, ignoreCase = true)
                                )
                        nameMatched || pathMatched
                    }

                    enabledMatched && statusMatched && scheduleMatched &&
                            sourceTypeMatched && targetTypeMatched && queryMatched
                }
            }
        }

        val displayTasks by remember(filteredTasks, sortOption, sortDirection) {
            derivedStateOf { sortSyncTasks(filteredTasks, sortOption, sortDirection) }
        }
        val visibleTaskIds by remember(displayTasks) {
            derivedStateOf { displayTasks.mapTo(mutableSetOf()) { item -> item.id } }
        }
        val selectedTasks by remember(displayTasks, selectedTaskIds) {
            derivedStateOf { displayTasks.filter { item -> item.id in selectedTaskIds } }
        }
        val showBatchActions by remember(selectionMode, selectedTasks) {
            derivedStateOf { selectionMode && selectedTasks.isNotEmpty() }
        }
        val showAddAction by remember(selectionMode) { derivedStateOf { !selectionMode } }
        val allVisibleSelected by remember(displayTasks, selectedTaskIds) {
            derivedStateOf {
                displayTasks.isNotEmpty() && selectedTaskIds.size == displayTasks.size
            }
        }
        val activeFilterCount = remember(
            normalizedQuery,
            filterByName,
            filterByPath,
            enabledFilter,
            statusFilter,
            scheduleFilter,
            sourceTypeFilter,
            targetTypeFilter,
            sortOption,
            sortDirection,
        ) {
            (if (normalizedQuery.isBlank()) 0 else 1) +
                (if (filterByName && filterByPath) 0 else 1) +
                (if (enabledFilter == SyncEnabledFilter.All) 0 else 1) +
                (if (statusFilter == SyncStatusFilter.All) 0 else 1) +
                (if (scheduleFilter == SyncScheduleFilter.All) 0 else 1) +
                (if (sourceTypeFilter == SyncEndpointFilter.All) 0 else 1) +
                (if (targetTypeFilter == SyncEndpointFilter.All) 0 else 1) +
                (if (sortOption == SyncSortOption.UpdatedAt) 0 else 1) +
                (if (sortDirection == SyncSortDirection.Desc) 0 else 1)
        }
        val hasActiveFilter = activeFilterCount > 0

        LaunchedEffect(visibleTaskIds, selectionMode) {
            if (!selectionMode) return@LaunchedEffect

            selectedTaskIds = selectedTaskIds.intersect(visibleTaskIds)
            if (visibleTaskIds.isEmpty()) {
                selectionMode = false
                selectedTaskIds = emptySet()
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (selectionMode) {
                            Text("已选 ${selectedTaskIds.size} 项")
                        } else {
                            Text("同步管理")
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectionMode) {
                                selectionMode = false
                                selectedTaskIds = emptySet()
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
                        if (!selectionMode) {
                            if (hasActiveFilter) {
                                FilledTonalIconButton(onClick = {
                                    filterQueryDraft = filterQuery
                                    filterDialogOpen = true
                                }) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = "搜索与筛选同步任务，当前${activeFilterCount}个条件"
                                    )
                                }
                            } else {
                                IconButton(onClick = {
                                    filterQueryDraft = filterQuery
                                    filterDialogOpen = true
                                }) {
                                    Icon(Icons.Default.Search, contentDescription = "搜索与筛选同步任务")
                                }
                            }
                        }
                        if (!selectionMode && displayTasks.isNotEmpty()) {
                            IconButton(onClick = {
                                selectionMode = true
                                selectedTaskIds = emptySet()
                            }) {
                                Icon(Icons.Default.Checklist, contentDescription = "批量操作")
                            }
                        }
                        if (selectionMode && displayTasks.isNotEmpty()) {
                            TextButton(onClick = {
                                selectedTaskIds = if (allVisibleSelected) {
                                    emptySet()
                                } else {
                                    displayTasks.map { item -> item.id }.toSet()
                                }
                            }) {
                                Text(if (allVisibleSelected) "取消全选" else "全选")
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                when {
                    showBatchActions -> {
                        val selectedScheduledTasks = selectedTasks.filter { item ->
                            item.scheduleType == SyncScheduleType.Interval
                        }
                        val enableSelected = selectedScheduledTasks.any { item -> !item.enabled }
                        SyncBatchActionsFab(
                            showAutoToggle = selectedScheduledTasks.isNotEmpty(),
                            enableSelected = enableSelected,
                            onBatchRun = {
                                val targets = selectedTasks.toList()
                                targets.forEach { task ->
                                    syncState.runNow(task.id)
                                }
                                scope.launch {
                                    snackbarHostState.showSnackbar("已开始执行 ${targets.size} 个任务")
                                }
                            },
                            onBatchToggleEnabled = {
                                val targets = selectedScheduledTasks
                                if (targets.isEmpty()) return@SyncBatchActionsFab
                                val nextEnabled = targets.any { task -> !task.enabled }
                                targets.forEach { task ->
                                    syncState.updateEnabled(task.id, nextEnabled)
                                }
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (nextEnabled) {
                                            "已开启 ${targets.size} 个任务的定时执行"
                                        } else {
                                            "已关闭 ${targets.size} 个任务的定时执行"
                                        }
                                    )
                                }
                            },
                            onBatchDelete = {
                                val targets = selectedTasks.toList()
                                if (targets.isEmpty()) return@SyncBatchActionsFab
                                scope.launch {
                                    val snackbarResult = snackbarHostState.showSnackbar(
                                        message = "确认删除 ${targets.size} 个任务？",
                                        actionLabel = "删除",
                                        withDismissAction = true,
                                    )
                                    if (snackbarResult == SnackbarResult.ActionPerformed) {
                                        targets.forEach { task ->
                                            syncState.deleteTask(task.id)
                                        }
                                        selectionMode = false
                                        selectedTaskIds = emptySet()
                                        snackbarHostState.showSnackbar("已删除 ${targets.size} 个任务")
                                    }
                                }
                            }
                        )
                    }

                    showAddAction -> {
                        ExtendedFloatingActionButton(
                            onClick = { navigator.push(SyncEditScreen()) },
                            icon = { Icon(Icons.Default.Add, contentDescription = null) },
                            text = { Text("新增任务") },
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                errorState = if (displayTasks.isEmpty()) {
                    if (tasks.isEmpty()) {
                        GridListErrorState.EmptyData("暂无同步任务")
                    } else {
                        GridListErrorState.EmptyData("没有匹配的同步任务")
                    }
                } else {
                    null
                },
                floatingActionButtonPadding = if (showBatchActions || showAddAction) {
                    GridListFabPadding
                } else {
                    0.dp
                }
            ) {
                items(displayTasks, key = { item -> item.id }) { task ->
                    SyncTaskCard(
                        task = task,
                        deviceNameByIdUiState = StringMapUiState(deviceNameById),
                        selectionMode = selectionMode,
                        isSelected = task.id in selectedTaskIds,
                        onSelectionToggle = {
                            selectedTaskIds = if (task.id in selectedTaskIds) {
                                selectedTaskIds - task.id
                            } else {
                                selectedTaskIds + task.id
                            }
                        },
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
                                    if (nextEnabled) "已开启定时执行" else "已关闭定时执行"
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

        if (filterDialogOpen) {
            SyncFilterSheet(
                sheetState = filterSheetState,
                activeFilterCount = activeFilterCount,
                filterQuery = filterQueryDraft,
                onFilterQueryChange = { filterQueryDraft = it },
                filterByName = filterByName,
                onFilterByNameChange = { value ->
                    if (value || filterByPath) {
                        filterByName = value
                    }
                },
                filterByPath = filterByPath,
                onFilterByPathChange = { value ->
                    if (value || filterByName) {
                        filterByPath = value
                    }
                },
                enabledFilter = enabledFilter,
                onEnabledFilterChange = { enabledFilter = it },
                statusFilter = statusFilter,
                onStatusFilterChange = { statusFilter = it },
                scheduleFilter = scheduleFilter,
                onScheduleFilterChange = { scheduleFilter = it },
                sourceTypeFilter = sourceTypeFilter,
                onSourceTypeFilterChange = { sourceTypeFilter = it },
                targetTypeFilter = targetTypeFilter,
                onTargetTypeFilterChange = { targetTypeFilter = it },
                sortOption = sortOption,
                onSortOptionChange = { sortOption = it },
                sortDirection = sortDirection,
                onSortDirectionChange = { sortDirection = it },
                onApply = {
                    filterQuery = filterQueryDraft.trim()
                    filterDialogOpen = false
                },
                onDismissRequest = { filterDialogOpen = false },
                onReset = {
                    filterQuery = ""
                    filterQueryDraft = ""
                    filterByName = true
                    filterByPath = true
                    enabledFilter = SyncEnabledFilter.All
                    statusFilter = SyncStatusFilter.All
                    scheduleFilter = SyncScheduleFilter.All
                    sourceTypeFilter = SyncEndpointFilter.All
                    targetTypeFilter = SyncEndpointFilter.All
                    sortOption = SyncSortOption.UpdatedAt
                    sortDirection = SyncSortDirection.Desc
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncTaskCard(
    task: SyncTask,
    deviceNameByIdUiState: StringMapUiState,
    selectionMode: Boolean,
    isSelected: Boolean,
    onSelectionToggle: () -> Unit,
    onClick: () -> Unit,
    onViewDetail: () -> Unit,
    onRun: () -> Unit,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val statusText = statusLabel(task.lastStatus)
    val showStatus = task.lastStatus != SyncRunStatus.Idle
    val scheduleText = when (task.scheduleType) {
        SyncScheduleType.Manual -> "手动执行"
        SyncScheduleType.Interval -> "每 ${task.intervalMinutes} 分钟"
    }
    val autoStateText = when (task.scheduleType) {
        SyncScheduleType.Manual -> null
        SyncScheduleType.Interval -> if (task.enabled) "定时已开启" else "定时已关闭"
    }
    val sourceLabel = endpointText(task.sourceType.name, task.sourceRef, task.sourcePath, deviceNameByIdUiState.items)
    val targetLabel = endpointText(task.targetType.name, task.targetRef, task.targetPath, deviceNameByIdUiState.items)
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
    val autoStateTint = if (task.enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = if (selectionMode) onSelectionToggle else onClick),
        colors = ListItemDefaults.colors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
            supportingColor = if (isSelected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        ),
        leadingContent = if (selectionMode) {
            {
                Icon(
                    imageVector = if (isSelected) {
                        Icons.Default.CheckCircle
                    } else {
                        Icons.Default.RadioButtonUnchecked
                    },
                    contentDescription = if (isSelected) "取消选择" else "选择任务",
                    tint = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .size(20.dp)
                        .clickable(onClick = onSelectionToggle)
                )
            }
        } else {
            null
        },
        headlineContent = {
            Text(
                text = task.name.ifBlank { "未命名同步" },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        overlineContent = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showStatus) {
                    SyncMetaLabel(text = statusText, color = statusTint)
                }
                SyncMetaLabel(
                    text = scheduleText,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (autoStateText != null) {
                    SyncMetaLabel(text = autoStateText, color = autoStateTint)
                }
            }
        },
        supportingContent = {
            Text(
                text = "$sourceLabel → $targetLabel",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            if (!selectionMode) {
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
                            if (task.scheduleType == SyncScheduleType.Interval) {
                                DropdownMenuItem(
                                    text = { Text(if (task.enabled) "关闭定时执行" else "开启定时执行") },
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
                            }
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
    )
}

@Composable
private fun SyncMetaLabel(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncBatchActionsFab(
    showAutoToggle: Boolean,
    enableSelected: Boolean,
    onBatchRun: () -> Unit,
    onBatchToggleEnabled: () -> Unit,
    onBatchDelete: () -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(8.dp)
    ) {
        FloatingActionButton(onClick = onBatchRun) {
            Icon(Icons.Default.PlayArrow, contentDescription = "批量运行")
        }
        if (showAutoToggle) {
            ExtendedFloatingActionButton(
                onClick = onBatchToggleEnabled,
                icon = {
                    Icon(
                        if (enableSelected) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = null
                    )
                },
                text = {
                    Text(if (enableSelected) "开启定时执行" else "关闭定时执行")
                }
            )
        }
        ExtendedFloatingActionButton(
            onClick = onBatchDelete,
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
            icon = { Icon(Icons.Default.Delete, contentDescription = "批量删除") },
            text = { Text("批量删除") }
        )
    }
}


@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SyncFilterSheet(
    sheetState: SheetState,
    activeFilterCount: Int,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    filterByName: Boolean,
    onFilterByNameChange: (Boolean) -> Unit,
    filterByPath: Boolean,
    onFilterByPathChange: (Boolean) -> Unit,
    enabledFilter: SyncEnabledFilter,
    onEnabledFilterChange: (SyncEnabledFilter) -> Unit,
    statusFilter: SyncStatusFilter,
    onStatusFilterChange: (SyncStatusFilter) -> Unit,
    scheduleFilter: SyncScheduleFilter,
    onScheduleFilterChange: (SyncScheduleFilter) -> Unit,
    sourceTypeFilter: SyncEndpointFilter,
    onSourceTypeFilterChange: (SyncEndpointFilter) -> Unit,
    targetTypeFilter: SyncEndpointFilter,
    onTargetTypeFilterChange: (SyncEndpointFilter) -> Unit,
    sortOption: SyncSortOption,
    onSortOptionChange: (SyncSortOption) -> Unit,
    sortDirection: SyncSortDirection,
    onSortDirectionChange: (SyncSortDirection) -> Unit,
    onApply: () -> Unit,
    onDismissRequest: () -> Unit,
    onReset: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
    ) {
        FilterSheetFrame(
            activeFilterCount = activeFilterCount,
            searchQuery = filterQuery,
            onSearchQueryChange = onFilterQueryChange,
            searchPlaceholder = "搜索任务名称或路径",
            onReset = onReset,
            onApply = onApply,
        ) {
            FilterSectionCard(
                title = "匹配字段",
                icon = Icons.Default.Search,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterOptionChip(
                        selected = filterByName,
                        label = "名称",
                        onClick = { onFilterByNameChange(!filterByName) }
                    )
                    FilterOptionChip(
                        selected = filterByPath,
                        label = "路径",
                        onClick = { onFilterByPathChange(!filterByPath) }
                    )
                }
            }

            FilterSectionCard(
                title = "来源类型",
                icon = Icons.Default.Storage,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncEndpointFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = option == sourceTypeFilter,
                            label = option.label,
                            onClick = { onSourceTypeFilterChange(option) }
                        )
                    }
                }
            }

            FilterSectionCard(
                title = "目标类型",
                icon = Icons.Default.Storage,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncEndpointFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = option == targetTypeFilter,
                            label = option.label,
                            onClick = { onTargetTypeFilterChange(option) }
                        )
                    }
                }
            }

            FilterSectionCard(
                title = "定时执行",
                icon = Icons.Default.Schedule,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncEnabledFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = option == enabledFilter,
                            label = option.label,
                            onClick = { onEnabledFilterChange(option) }
                        )
                    }
                }
            }

            FilterSectionCard(
                title = "运行状态",
                icon = Icons.Default.Schedule,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncStatusFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = option == statusFilter,
                            label = option.label,
                            onClick = { onStatusFilterChange(option) }
                        )
                    }
                }
            }

            FilterSectionCard(
                title = "调度方式",
                icon = Icons.Default.Schedule,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncScheduleFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = option == scheduleFilter,
                            label = option.label,
                            onClick = { onScheduleFilterChange(option) }
                        )
                    }
                }
            }

            FilterSectionCard(
                title = "排序字段",
                icon = Icons.AutoMirrored.Default.Sort,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncSortOption.entries.forEach { option ->
                        FilterOptionChip(
                            selected = option == sortOption,
                            label = option.label,
                            onClick = { onSortOptionChange(option) }
                        )
                    }
                }
            }

            FilterSectionCard(
                title = "排序方向",
                icon = Icons.AutoMirrored.Default.Sort,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncSortDirection.entries.forEach { option ->
                        FilterOptionChip(
                            selected = option == sortDirection,
                            label = option.label,
                            onClick = { onSortDirectionChange(option) }
                        )
                    }
                }
            }
        }
    }
}
private enum class SyncEnabledFilter(val label: String) {
    All("全部"),
    Enabled("已开启"),
    Disabled("已关闭")
}

private enum class SyncStatusFilter(val label: String) {
    All("全部"),
    Running("执行中"),
    Success("成功"),
    Failure("失败")
}

private enum class SyncScheduleFilter(val label: String) {
    All("全部"),
    Manual("手动"),
    Interval("定时")
}

private enum class SyncEndpointFilter(val label: String, val endpointType: SyncEndpointType?) {
    All("全部", null),
    Local("本地", SyncEndpointType.Local),
    Device("设备", SyncEndpointType.Device),
    Network("网络", SyncEndpointType.Network),
}

private enum class SyncSortOption(val label: String) {
    UpdatedAt("更新时间"),
    Name("名称"),
    Status("状态"),
}

private enum class SyncSortDirection(val label: String) {
    Asc("升序"),
    Desc("降序"),
}

private fun SyncStatusFilter.matches(status: SyncRunStatus): Boolean {
    return when (this) {
        SyncStatusFilter.All -> true
        SyncStatusFilter.Running -> {
            status == SyncRunStatus.Running || status == SyncRunStatus.Queued
        }

        SyncStatusFilter.Success -> status == SyncRunStatus.Success
        SyncStatusFilter.Failure -> {
            status == SyncRunStatus.Failure ||
                    status == SyncRunStatus.PartialSuccess ||
                    status == SyncRunStatus.Canceled
        }
    }
}

private fun SyncScheduleFilter.matches(scheduleType: SyncScheduleType): Boolean {
    return when (this) {
        SyncScheduleFilter.All -> true
        SyncScheduleFilter.Manual -> scheduleType == SyncScheduleType.Manual
        SyncScheduleFilter.Interval -> scheduleType == SyncScheduleType.Interval
    }
}

private fun SyncEndpointFilter.matches(type: SyncEndpointType): Boolean {
    return endpointType == null || endpointType == type
}

private fun sortSyncTasks(
    tasks: List<SyncTask>,
    sortOption: SyncSortOption,
    sortDirection: SyncSortDirection,
): List<SyncTask> {
    val sorted = when (sortOption) {
        SyncSortOption.UpdatedAt -> tasks.sortedBy { task -> task.updatedAt }
        SyncSortOption.Name -> tasks.sortedWith(
            compareBy<SyncTask> { task -> task.name.lowercase() }
                .thenByDescending { task -> task.updatedAt }
        )

        SyncSortOption.Status -> tasks.sortedWith(
            compareBy<SyncTask> { task -> statusSortRank(task.lastStatus) }
                .thenBy { task -> task.name.lowercase() }
                .thenByDescending { task -> task.updatedAt }
        )
    }

    return when (sortDirection) {
        SyncSortDirection.Asc -> sorted
        SyncSortDirection.Desc -> sorted.asReversed()
    }
}

private fun statusSortRank(status: SyncRunStatus): Int {
    return when (status) {
        SyncRunStatus.Running -> 0
        SyncRunStatus.Queued -> 1
        SyncRunStatus.Failure -> 2
        SyncRunStatus.PartialSuccess -> 3
        SyncRunStatus.Success -> 4
        SyncRunStatus.Idle -> 5
        SyncRunStatus.Canceled -> 6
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
