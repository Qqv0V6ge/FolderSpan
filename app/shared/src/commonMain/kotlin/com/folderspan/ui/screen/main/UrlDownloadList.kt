package com.folderspan.ui.screen.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.extensions.formatDuration
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.formatSpeed
import com.folderspan.ui.components.filter.FilterOptionChip
import com.folderspan.ui.components.filter.FilterSectionCard
import com.folderspan.ui.components.filter.FilterSheetFrame
import com.folderspan.ui.components.filter.rememberFilterSheetState
import com.folderspan.ui.components.grid.GridListFabPadding
import com.folderspan.ui.components.pagestate.PageErrorState
import com.folderspan.ui.components.pagestate.PageErrorType
import com.folderspan.ui.components.pagestate.PageStateLayout
import com.folderspan.ui.components.pagestate.resolvePageViewState
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.components.status.StatusWidget
import com.folderspan.ui.components.pagestate.LoadMoreOnNearEnd
import com.folderspan.ui.components.pagestate.pageAppendFooter
import com.folderspan.ui.state.file.UrlDownloadHistoryFilter
import com.folderspan.ui.state.file.UrlDownloadItem
import com.folderspan.ui.state.file.UrlDownloadPhase
import com.folderspan.ui.state.file.UrlDownloadStatus
import com.folderspan.ui.state.file.UrlDownloadTransferProgress
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import strings.AppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadTopBar(title: String, onBack: () -> Unit) = DownloadTopBar(title, onBack, {})

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit) {
    TopAppBar(
        modifier = Modifier.testTag("downloadTopBar"),
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        actions = { actions() },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = AppStrings.ui_return)
            }
        },
    )
}

@Composable
internal fun DownloadUnavailable(message: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        StatusWidget(title = message, modifier = Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

internal enum class DownloadBatchAction {
    Start, Resume, Pause, Cancel;

    fun appliesTo(item: UrlDownloadItem): Boolean = when (this) {
        Start -> item.status == UrlDownloadStatus.WaitingToStart
        Resume -> !item.nameConflict && item.status in setOf(
            UrlDownloadStatus.Paused, UrlDownloadStatus.NeedsNetwork, UrlDownloadStatus.NeedsDestination, UrlDownloadStatus.Failed,
        )
        Pause -> item.status in setOf(UrlDownloadStatus.Running, UrlDownloadStatus.Queued)
        Cancel -> item.status !in setOf(
            UrlDownloadStatus.Publishing, UrlDownloadStatus.NeedsVerification, UrlDownloadStatus.Completed, UrlDownloadStatus.Cancelled,
        )
    }

    val label: String get() = when (this) {
        Start -> AppStrings.ui_start
        Resume -> AppStrings.download_manager_resume
        Pause -> AppStrings.download_manager_pause
        Cancel -> AppStrings.ui_cancel_task
    }

    val icon: ImageVector get() = when (this) {
        Start -> Icons.Default.PlayArrow
        Resume -> Icons.Default.PlayCircleOutline
        Pause -> Icons.Default.Pause
        Cancel -> Icons.Default.Close
    }
}

private enum class DownloadFilterStatus {
    Active, Waiting, Attention, Saved, Cancelled;

    val label: String get() = when (this) {
        Active -> AppStrings.download_manager_filter_active
        Waiting -> AppStrings.download_manager_filter_waiting
        Attention -> AppStrings.download_manager_filter_attention
        Saved -> AppStrings.download_manager_completed
        Cancelled -> AppStrings.download_manager_cancelled
    }
}

private val UrlDownloadItem.filterStatus: DownloadFilterStatus get() = status.filterStatus

private val UrlDownloadStatus.filterStatus: DownloadFilterStatus get() = when (this) {
    UrlDownloadStatus.Queued, UrlDownloadStatus.Running, UrlDownloadStatus.Publishing -> DownloadFilterStatus.Active
    UrlDownloadStatus.WaitingToStart, UrlDownloadStatus.Paused -> DownloadFilterStatus.Waiting
    UrlDownloadStatus.Completed -> DownloadFilterStatus.Saved
    UrlDownloadStatus.Cancelled -> DownloadFilterStatus.Cancelled
    else -> DownloadFilterStatus.Attention
}

private data class DownloadListFilter(
    val query: String = "",
    val statuses: Set<DownloadFilterStatus> = emptySet(),
    val protocols: Set<FileProtocol> = emptySet(),
) {
    val count: Int get() = statuses.size + protocols.size + if (query.isBlank()) 0 else 1

    fun matches(item: UrlDownloadItem): Boolean {
        val search = query.trim()
        return (statuses.isEmpty() || item.filterStatus in statuses) &&
            (protocols.isEmpty() || item.protocol in protocols) &&
            (search.isEmpty() || item.fileName.contains(search, ignoreCase = true) ||
                item.targetLabel.contains(search, ignoreCase = true) || item.targetPath.contains(search, ignoreCase = true))
    }
}

internal class DownloadListState(initialTaskId: String? = null) {
    internal var selecting by mutableStateOf(false)
    internal var selected by mutableStateOf(emptySet<String>())
    internal var queueExpanded by mutableStateOf(true)
    internal var historyExpanded by mutableStateOf(true)
    internal var detailId by mutableStateOf(initialTaskId)

    private var filter by mutableStateOf(DownloadListFilter())
    private var focusedId by mutableStateOf(initialTaskId)
    internal val activeFilters: Int get() = filter.count + if (focusedId == null) 0 else 1
    internal val historyFocusedId get() = focusedId
    internal val historyFilter: UrlDownloadHistoryFilter get() = UrlDownloadHistoryFilter(
        filter.query,
        UrlDownloadStatus.entries.filterTo(mutableSetOf()) { status ->
            filter.statuses.isEmpty() || status.filterStatus in filter.statuses
        }.takeUnless { filter.statuses.isEmpty() }.orEmpty(),
        filter.protocols,
    )
    internal fun filtered(tasks: List<UrlDownloadItem>): List<UrlDownloadItem> = tasks.filter { item ->
        (focusedId == null || focusedId == item.id) && filter.matches(item)
    }

    @Composable
    internal fun Filter(onDismiss: () -> Unit) {
        DownloadFilterDialog(filter, onDismiss) {
            filter = it
            focusedId = null
            onDismiss()
        }
    }
}

internal class DownloadTaskAction(val label: String, val onClick: () -> Unit)

internal fun downloadPrimaryAction(
    item: UrlDownloadItem,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onUpdateSource: (() -> Unit)?,
    onOpen: () -> Unit,
): DownloadTaskAction? = when (item.status) {
    UrlDownloadStatus.WaitingToStart -> DownloadTaskAction(AppStrings.ui_start, onStart)
    UrlDownloadStatus.Paused, UrlDownloadStatus.NeedsDestination, UrlDownloadStatus.NeedsNetwork,
    UrlDownloadStatus.Failed -> DownloadTaskAction(
        if (item.nameConflict) AppStrings.download_manager_resolve_conflict else AppStrings.download_manager_resume,
        onStart,
    )
    UrlDownloadStatus.Running, UrlDownloadStatus.Queued -> DownloadTaskAction(AppStrings.download_manager_pause, onPause)
    UrlDownloadStatus.NeedsSource, UrlDownloadStatus.NeedsRestart ->
        onUpdateSource?.let { DownloadTaskAction(AppStrings.download_manager_update_source, it) }
    UrlDownloadStatus.NeedsVerification -> DownloadTaskAction(AppStrings.download_manager_verify, onStart)
    UrlDownloadStatus.Completed -> DownloadTaskAction(AppStrings.ui_open, onOpen)
    UrlDownloadStatus.Publishing, UrlDownloadStatus.Cancelled -> null
}

private val UrlDownloadItem.isHistory: Boolean
    get() = status == UrlDownloadStatus.Completed || status == UrlDownloadStatus.Cancelled

@Composable
internal fun DownloadQueuePage(
    listState: DownloadListState,
    tasks: List<UrlDownloadItem>,
    loading: Boolean,
    loadFailed: Boolean,
    actionFailed: Boolean,
    canSubmitSource: Boolean,
    hasWritableTargets: Boolean,
    onBack: () -> Unit,
    onNew: () -> Unit,
    onReload: () -> Unit,
    onBatch: suspend (DownloadBatchAction, UrlDownloadItem) -> Boolean,
    primaryActionFor: (UrlDownloadItem) -> DownloadTaskAction? = { null },
    progressFor: (UrlDownloadItem) -> UrlDownloadTransferProgress? = { it.progress },
    historyPaging: DownloadHistoryPaging? = null,
    details: @Composable (UrlDownloadItem, DownloadTaskAction?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showFilter by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf<List<UrlDownloadItem>?>(null) }
    val visible = listState.filtered(tasks)
    val detailId = listState.detailId
    val detail = visible.firstOrNull { item ->
        item.id == detailId && (if (item.isHistory) listState.historyExpanded else listState.queueExpanded)
    }.takeUnless { listState.selecting || loading || loadFailed }
    LaunchedEffect(loading, loadFailed, detailId, detail?.id) {
        if (!loading && !loadFailed && detailId != null && detail == null && listState.detailId == detailId) {
            listState.detailId = null
        }
    }
    val selected = visible.filter { it.id in listState.selected }
    val allSelected = visible.isNotEmpty() && selected.size == visible.size
    val canAdd = !listState.selecting && !loading && !loadFailed && canSubmitSource && hasWritableTargets
    val actions = if (listState.selecting) DownloadBatchAction.entries.mapNotNull { action ->
        selected.filter(action::appliesTo).takeIf { it.isNotEmpty() }?.let { action to it }
    } else emptyList()
    fun leaveSelection() {
        listState.selecting = false
        listState.selected = emptySet()
    }
    fun runBatch(action: DownloadBatchAction, items: List<UrlDownloadItem>) {
        if (busy || items.isEmpty()) return
        busy = true
        scope.launch {
            val successes = try {
                items.count { item ->
                    try {
                        onBatch(action, item)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                }
            } finally {
                busy = false
            }
            leaveSelection()
            snackbar.showSnackbar(AppStrings.download_manager_batch_result.format(
                arg0 = successes.toString(), arg1 = (items.size - successes).toString(),
            ))
        }
    }
    AppScaffold(
        topBar = {
            DownloadTopBar(
                title = if (listState.selecting) AppStrings.ui_arg0_items_selected.format(arg0 = selected.size.toString())
                else AppStrings.download_manager_title,
                onBack = {
                    when {
                        listState.selecting -> if (!busy) leaveSelection()
                        detail != null -> listState.detailId = null
                        else -> onBack()
                    }
                },
            ) {
                if (listState.selecting) {
                    TextButton(onClick = {
                        listState.selected = if (allSelected) emptySet() else visible.mapTo(mutableSetOf()) { it.id }
                    }, enabled = visible.isNotEmpty() && !busy) {
                        Text(if (allSelected) AppStrings.ui_deselect_all else AppStrings.ui_select_all)
                    }
                } else {
                    if (detail != null) {
                        IconButton(onClick = { listState.detailId = null }, modifier = Modifier.testTag("closeDownloadDetails")) {
                            Icon(Icons.Default.Close, AppStrings.ui_close)
                        }
                    }
                    IconButton(onClick = { showFilter = true }, enabled = tasks.isNotEmpty()) {
                        BadgedBox(badge = { if (listState.activeFilters > 0) Badge { Text(listState.activeFilters.toString()) } }) {
                            Icon(Icons.Default.FilterList, AppStrings.download_manager_filter)
                        }
                    }
                    IconButton(onClick = {
                        listState.detailId = null
                        listState.selecting = true
                    }, enabled = visible.isNotEmpty() && !busy) {
                        Icon(Icons.Default.Checklist, AppStrings.ui_batch_operation)
                    }
                }
            }
        },
        floatingActionButton = {
            when {
                actions.isNotEmpty() && !busy -> DownloadBatchActions(actions.map { it.first }) { action ->
                    val candidates = actions.first { it.first == action }.second
                    if (action == DownloadBatchAction.Cancel) cancelling = candidates else runBatch(action, candidates)
                }
                canAdd -> ExtendedFloatingActionButton(
                    onClick = onNew,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(AppStrings.download_manager_add) },
                    modifier = Modifier.testTag("newDownload"),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        DownloadTaskList(
            modifier = Modifier.fillMaxSize().padding(insets),
            tasks = visible,
            filtered = listState.activeFilters > 0,
            loading = loading,
            loadFailed = loadFailed,
            actionFailed = actionFailed,
            canSubmitSource = canSubmitSource,
            hasWritableTargets = hasWritableTargets,
            hasFab = canAdd,
            batchActions = actions.size,
            selectionEnabled = !busy,
            listState = listState,
            detail = detail,
            onReload = onReload,
            primaryActionFor = primaryActionFor,
            progressFor = progressFor,
            historyPaging = historyPaging,
            details = details,
        )
    }
    if (showFilter) listState.Filter(onDismiss = { showFilter = false })
    cancelling?.let { items ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            title = { Text(AppStrings.ui_cancel_task) },
            text = { Text(AppStrings.download_manager_batch_cancel_question.format(arg0 = items.size.toString())) },
            confirmButton = { TextButton(onClick = { cancelling = null; runBatch(DownloadBatchAction.Cancel, items) }) { Text(AppStrings.ui_cancel_task) } },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text(AppStrings.ui_close) } },
        )
    }
}

@Composable
private fun DownloadBatchActions(actions: List<DownloadBatchAction>, onAction: (DownloadBatchAction) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.forEachIndexed { index, action ->
            val destructive = action == DownloadBatchAction.Cancel
            val container = if (destructive) colors.errorContainer else colors.primaryContainer
            val content = if (destructive) colors.onErrorContainer else colors.onPrimaryContainer
            val button = Modifier.testTag("download-batch-${action.name.lowercase()}")
            if (index == 0) {
                ExtendedFloatingActionButton(onClick = { onAction(action) }, modifier = button,
                    containerColor = container, contentColor = content,
                    icon = { Icon(action.icon, contentDescription = null) }, text = { Text(action.label) })
            } else {
                FloatingActionButton(onClick = { onAction(action) }, modifier = button,
                    containerColor = container, contentColor = content) {
                    Icon(action.icon, contentDescription = action.label)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadTaskList(
    modifier: Modifier,
    tasks: List<UrlDownloadItem>,
    filtered: Boolean,
    loading: Boolean,
    loadFailed: Boolean,
    actionFailed: Boolean,
    canSubmitSource: Boolean,
    hasWritableTargets: Boolean,
    hasFab: Boolean,
    batchActions: Int,
    selectionEnabled: Boolean,
    listState: DownloadListState,
    detail: UrlDownloadItem?,
    onReload: () -> Unit,
    primaryActionFor: (UrlDownloadItem) -> DownloadTaskAction?,
    progressFor: (UrlDownloadItem) -> UrlDownloadTransferProgress?,
    historyPaging: DownloadHistoryPaging?,
    details: @Composable (UrlDownloadItem, DownloadTaskAction?) -> Unit,
) {
    val viewState = resolvePageViewState(
        isLoading = loading,
        errorState = if (loadFailed) PageErrorState(PageErrorType.General, AppStrings.download_manager_operation_failed) else null,
        isEmpty = tasks.isEmpty(),
    )
    Column(modifier) {
        if (!canSubmitSource || !hasWritableTargets || actionFailed) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!canSubmitSource) DownloadNotice(AppStrings.download_manager_runtime_protected)
                if (!hasWritableTargets) DownloadNotice(AppStrings.download_manager_runtime_no_writable_target)
                if (actionFailed) DownloadNotice(AppStrings.download_manager_operation_failed, error = true)
            }
        }
        PageStateLayout(
            state = viewState,
            modifier = Modifier.weight(1f),
            error = {
                StatusWidget(
                    title = AppStrings.download_manager_operation_failed,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    actionLabel = AppStrings.download_manager_refresh,
                    onAction = onReload,
                ) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                }
            },
            empty = {
                StatusWidget(
                    title = if (filtered) AppStrings.download_manager_filter_no_results else AppStrings.download_manager_empty,
                    supportingText = AppStrings.download_manager_empty_hint.takeIf { !filtered && hasFab },
                    modifier = Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()),
                ) {
                    DownloadVisual(Modifier.size(64.dp)) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(32.dp))
                    }
                }
            },
        ) {
            val (history, queue) = tasks.partition { it.isHistory }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val detailItem = detail.takeIf {
                    calculateWindowSizeClass(maxWidth, maxHeight) >= WindowSizeClass.Expanded
                }
                val listWidth = if (detailItem == null) maxWidth else maxWidth * (2f / 3f)
                val sidePadding = 12.dp
                val spacing = 8.dp
                val contentWidth = listWidth - sidePadding * 2 + spacing
                val queueColumns = (contentWidth / (320.dp + spacing)).toInt().coerceIn(1, queue.size.coerceAtLeast(1))
                val historyColumns = (contentWidth / (500.dp + spacing)).toInt().coerceIn(1, history.size.coerceAtLeast(1))
                val historyCellWidth = contentWidth / historyColumns - spacing
                val fabPadding = when {
                    batchActions >= 3 && maxWidth < 380.dp -> GridListFabPadding + 64.dp
                    batchActions > 0 || hasFab -> GridListFabPadding
                    else -> 0.dp
                }
                fun select(item: UrlDownloadItem) {
                    if (listState.selecting) {
                        val selected = listState.selected
                        listState.selected = if (item.id in selected) selected - item.id else selected + item.id
                    } else {
                        listState.detailId = item.id.takeUnless { it == listState.detailId }
                    }
                }
                val scrollState = rememberLazyListState()
                if (historyPaging != null && listState.historyExpanded) {
                    LoadMoreOnNearEnd(
                        state = scrollState,
                        enabled = historyPaging.hasNext && !historyPaging.loading && !historyPaging.failed,
                        onLoadMore = historyPaging::loadMore,
                    )
                }
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = scrollState,
                        modifier = Modifier.width(listWidth).fillMaxHeight().testTag("downloadTaskList"),
                        contentPadding = PaddingValues(start = sidePadding, end = sidePadding, bottom = fabPadding),
                    ) {
                        downloadSection(
                            "queue-heading", AppStrings.download_manager_queue_section, queue, listState.queueExpanded,
                            queueColumns, listState, selectionEnabled, onToggle = { listState.queueExpanded = !listState.queueExpanded },
                        ) { group ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = spacing),
                                horizontalArrangement = Arrangement.spacedBy(spacing),
                            ) {
                                for (item in group) key(item.id) {
                                    val batchSelected = (item.id in listState.selected).takeIf { listState.selecting }
                                    DownloadQueueCard(
                                        modifier = Modifier.weight(1f),
                                        item = item,
                                        progress = progressFor(item),
                                        detailSelected = detail?.id == item.id,
                                        batchSelected = batchSelected,
                                        enabled = selectionEnabled,
                                        onClick = { select(item) },
                                        action = if (batchSelected == null) primaryActionFor(item) else null,
                                    )
                                }
                                repeat(queueColumns - group.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        downloadSection(
                            "history-heading", AppStrings.download_manager_history_section, history, listState.historyExpanded,
                            historyColumns, listState, selectionEnabled, onToggle = { listState.historyExpanded = !listState.historyExpanded },
                        ) { group ->
                            val first = group.first() == history.first()
                            val last = group.last() == history.last()
                            val top = if (first) 12.dp else 0.dp
                            val bottom = if (last) 12.dp else 0.dp
                            Surface(
                                shape = RoundedCornerShape(top, top, bottom, bottom),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Column {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                                        for (item in group) key(item.id) {
                                            val batchSelected = (item.id in listState.selected).takeIf { listState.selecting }
                                            DownloadHistoryRow(
                                                modifier = Modifier.weight(1f),
                                                item = item,
                                                statusAlongside = historyCellWidth >= 500.dp,
                                                detailSelected = detail?.id == item.id,
                                                batchSelected = batchSelected,
                                                enabled = selectionEnabled,
                                                onClick = { select(item) },
                                                action = if (batchSelected == null) primaryActionFor(item) else null,
                                            )
                                        }
                                        repeat(historyColumns - group.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                    if (!last) HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                }
                            }
                        }
                        if (historyPaging != null && listState.historyExpanded &&
                            (history.isNotEmpty() || historyPaging.loading || historyPaging.failed)
                        ) {
                            pageAppendFooter(historyPaging.appendState, onRetry = historyPaging::loadMore)
                        }
                    }
                    if (detailItem != null) {
                        VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant)
                        Surface(
                            modifier = Modifier.weight(1f).fillMaxHeight().testTag("downloadDetailPane"),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            key(detailItem.id) {
                                Column(
                                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                        .padding(start = 24.dp, top = 20.dp, end = 24.dp, bottom = fabPadding + 16.dp),
                                ) {
                                    details(detailItem, primaryActionFor(detailItem))
                                }
                            }
                        }
                    }
                }
                if (detailItem == null && detail != null) {
                    ModalBottomSheet(
                        onDismissRequest = { listState.detailId = null },
                        modifier = Modifier.testTag("downloadDetailSheet"),
                    ) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
                            details(detail, primaryActionFor(detail))
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.downloadSection(
    key: String,
    title: String,
    tasks: List<UrlDownloadItem>,
    expanded: Boolean,
    columns: Int,
    listState: DownloadListState,
    selectionEnabled: Boolean,
    onToggle: () -> Unit,
    row: @Composable (List<UrlDownloadItem>) -> Unit,
) {
    if (tasks.isEmpty()) return
    item(key = key) {
        val selected = tasks.count { it.id in listState.selected }
        val groupSelection = when {
            !listState.selecting -> null
            selected == 0 -> ToggleableState.Off
            selected == tasks.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
        DownloadSectionHeader(title, tasks.size, expanded, onToggle, groupSelection, selectionEnabled) {
            val ids = tasks.mapTo(mutableSetOf()) { it.id }
            listState.selected = if (groupSelection == ToggleableState.On) listState.selected - ids else listState.selected + ids
        }
    }
    if (!expanded) return
    items(tasks.chunked(columns), key = { "$key:${it.first().id}" }) { row(it) }
}

@Composable
private fun DownloadSectionHeader(
    title: String, count: Int, expanded: Boolean, onToggle: () -> Unit, groupSelection: ToggleableState?,
    selectionEnabled: Boolean, onSelectGroup: () -> Unit,
) {
    val action = if (expanded) AppStrings.download_manager_collapse_group.format(arg0 = title)
    else AppStrings.download_manager_expand_group.format(arg0 = title)
    val chevron = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore
    val allLabel = AppStrings.download_manager_select_group.format(arg0 = title)
    Row(
        modifier = if (groupSelection == null) Modifier.fillMaxWidth().clickable(onClickLabel = action, onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 12.dp) else Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (groupSelection == null) Icon(chevron, contentDescription = null) else {
            TriStateCheckbox(state = groupSelection, onClick = onSelectGroup, enabled = selectionEnabled,
                modifier = Modifier.semantics { contentDescription = allLabel })
        }
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(AppStrings.download_manager_group_count.format(arg0 = count.toString()), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium)
        if (groupSelection != null) {
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onToggle) { Icon(chevron, contentDescription = action) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadFilterDialog(initial: DownloadListFilter, onDismiss: () -> Unit, onApply: (DownloadListFilter) -> Unit) {
    var filter by remember { mutableStateOf(initial) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberFilterSheetState(),
    ) {
        FilterSheetFrame(
            activeFilterCount = filter.count,
            searchQuery = filter.query,
            onSearchQueryChange = { filter = filter.copy(query = it) },
            searchPlaceholder = AppStrings.ui_search_task_name_path,
            onReset = { filter = DownloadListFilter() },
            onApply = { onApply(filter) },
        ) {
            FilterSectionCard(AppStrings.ui_status, Icons.Default.Label) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DownloadFilterStatus.entries.forEach { status ->
                        FilterOptionChip(status in filter.statuses, status.label) {
                            filter = filter.copy(statuses = if (status in filter.statuses) filter.statuses - status else filter.statuses + status)
                        }
                    }
                }
            }
            FilterSectionCard(AppStrings.download_manager_filter_destination, Icons.Default.FolderOpen) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val types = listOf(FileProtocol.Local to AppStrings.ui_local, FileProtocol.Device to AppStrings.copy_destination_device,
                        FileProtocol.Network to AppStrings.ui_network)
                    types.forEach { (protocol, label) ->
                        FilterOptionChip(protocol in filter.protocols, label) {
                            filter = filter.copy(protocols = if (protocol in filter.protocols) filter.protocols - protocol else filter.protocols + protocol)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DownloadNotice(message: String, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = if (error) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (error) colors.onErrorContainer else colors.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (error) Icons.Default.ErrorOutline else Icons.Default.Info, contentDescription = null)
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun DownloadVisual(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center, content = content)
    }
}

private fun Modifier.downloadTaskSelection(
    detailSelected: Boolean,
    batchSelected: Boolean?,
    enabled: Boolean,
    onClick: () -> Unit,
): Modifier = if (batchSelected != null) {
    toggleable(batchSelected, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() })
} else {
    selectable(detailSelected, role = Role.Button, onClick = onClick)
}

@Composable
private fun DownloadQueueCard(
    modifier: Modifier,
    item: UrlDownloadItem,
    progress: UrlDownloadTransferProgress?,
    detailSelected: Boolean,
    batchSelected: Boolean?,
    enabled: Boolean,
    onClick: () -> Unit,
    action: DownloadTaskAction?,
) {
    val colors = MaterialTheme.colorScheme
    val selected = detailSelected || batchSelected == true
    Surface(
        modifier = modifier.testTag("download-row:${item.id}")
            .downloadTaskSelection(detailSelected, batchSelected, enabled, onClick),
        color = if (selected) colors.secondaryContainer else colors.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Column(
            modifier = Modifier.heightIn(min = 100.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (batchSelected != null) Checkbox(checked = batchSelected, onCheckedChange = null)
                DownloadVisual(Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, contentDescription = null, modifier = Modifier.size(20.dp))
                }
                DownloadTaskIdentity(item, Modifier.weight(1f))
                if (action != null) DownloadQuickAction(action)
            }
            if (item.isTransferring) {
                DownloadProgressBar(progress, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DownloadStatus(item)
                    if (progress != null) {
                        val metrics = listOfNotNull(downloadProgressSize(progress), progress.bytesPerSecond?.formatSpeed())
                            .joinToString(" · ")
                        Text(
                            metrics,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                DownloadStatus(item)
                if (item.phase == UrlDownloadPhase.Delivery) {
                    Text(
                        AppStrings.download_manager_source_verified,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadHistoryRow(
    modifier: Modifier,
    item: UrlDownloadItem,
    statusAlongside: Boolean,
    detailSelected: Boolean,
    batchSelected: Boolean?,
    enabled: Boolean,
    onClick: () -> Unit,
    action: DownloadTaskAction?,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.testTag("download-row:${item.id}")
            .downloadTaskSelection(detailSelected, batchSelected, enabled, onClick),
        color = if (detailSelected || batchSelected == true) colors.secondaryContainer else Color.Transparent,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (batchSelected != null) Checkbox(checked = batchSelected, onCheckedChange = null)
            DownloadVisual(Modifier.size(32.dp)) {
                Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                DownloadTaskIdentity(item)
                if (!statusAlongside) DownloadStatus(item)
            }
            if (statusAlongside) DownloadStatus(item)
            if (action != null) DownloadQuickAction(action)
        }
    }
}

@Composable
private fun DownloadTaskIdentity(item: UrlDownloadItem, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(item.fileName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            downloadDestination(item),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DownloadQuickAction(action: DownloadTaskAction) {
    OutlinedButton(
        onClick = action.onClick,
        modifier = Modifier.widthIn(max = 124.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(action.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DownloadStatus(item: UrlDownloadItem) {
    Text(statusText(item), color = downloadStatusColor(item), style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun DownloadTaskDetails(
    item: UrlDownloadItem,
    progress: UrlDownloadTransferProgress?,
    primaryAction: DownloadTaskAction?,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
    onShowRanges: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val canCancel = item.status !in setOf(
        UrlDownloadStatus.Publishing, UrlDownloadStatus.NeedsVerification, UrlDownloadStatus.Completed, UrlDownloadStatus.Cancelled,
    )
    var showMenu by remember(item.id) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("downloadDetails:${item.id}"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, contentDescription = null, tint = colors.onSurfaceVariant)
            Text(
                item.fileName,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (canCancel) {
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = AppStrings.ui_more_actions)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(AppStrings.ui_cancel) },
                            onClick = { showMenu = false; onCancel() },
                        )
                    }
                }
            }
        }
        DownloadTaskProgress(item, progress)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Text(downloadDestination(item), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (primaryAction != null) {
                OutlinedButton(onClick = primaryAction.onClick) { Text(primaryAction.label) }
            }
            if (onShowRanges != null && item.phase == UrlDownloadPhase.Download && item.status in setOf(
                    UrlDownloadStatus.Running, UrlDownloadStatus.Paused, UrlDownloadStatus.NeedsNetwork,
                    UrlDownloadStatus.NeedsSource, UrlDownloadStatus.NeedsRestart,
                )
            ) {
                OutlinedButton(onClick = onShowRanges) { Text(AppStrings.download_manager_segments) }
            }
            if (item.status == UrlDownloadStatus.NeedsRestart) {
                OutlinedButton(onClick = onRestart) { Text(AppStrings.download_manager_restart) }
            }
        }
    }
}

private fun downloadDestination(item: UrlDownloadItem): String =
    listOf(item.targetLabel, item.targetPath).filter(String::isNotBlank).joinToString(" · ")

private fun downloadProgressSize(progress: UrlDownloadTransferProgress): String {
    val size = progress.bytes.formatFileSize()
    return progress.total?.let {
        AppStrings.download_manager_progress_bytes.format(arg0 = size, arg1 = it.formatFileSize())
    } ?: size
}

private val UrlDownloadItem.isTransferring: Boolean
    get() = status == UrlDownloadStatus.Running || status == UrlDownloadStatus.Publishing

@Composable
private fun DownloadProgressBar(progress: UrlDownloadTransferProgress?, modifier: Modifier) {
    val fraction = progress?.fraction
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    if (fraction == null) {
        LinearProgressIndicator(modifier, trackColor = track)
    } else {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = modifier,
            trackColor = track,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun downloadStatusColor(item: UrlDownloadItem): Color {
    val colors = MaterialTheme.colorScheme
    return when (item.status) {
        UrlDownloadStatus.Running, UrlDownloadStatus.Publishing, UrlDownloadStatus.Completed -> colors.primary
        UrlDownloadStatus.NeedsDestination, UrlDownloadStatus.NeedsNetwork, UrlDownloadStatus.NeedsVerification -> colors.tertiary
        UrlDownloadStatus.NeedsRestart, UrlDownloadStatus.NeedsSource, UrlDownloadStatus.Failed -> colors.error
        else -> colors.onSurfaceVariant
    }
}

@Composable
private fun DownloadTaskProgress(item: UrlDownloadItem, progress: UrlDownloadTransferProgress?) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(statusText(item), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = downloadStatusColor(item), style = MaterialTheme.typography.labelLarge)
        if (item.isTransferring) DownloadProgressBar(progress, Modifier.fillMaxWidth())
        val details = buildList {
            if (item.phase == UrlDownloadPhase.Delivery && item.status != UrlDownloadStatus.Completed) {
                add(AppStrings.download_manager_source_verified)
            }
            if (progress != null) {
                add(downloadProgressSize(progress))
                if (item.status == UrlDownloadStatus.Running) {
                    val speed = progress.bytesPerSecond?.formatSpeed()
                    val remaining = progress.remainingMillis?.formatDuration()
                    if (speed != null) {
                        add(if (remaining == null) speed else AppStrings.download_manager_rate_and_remaining.format(
                            arg0 = speed, arg1 = remaining,
                        ))
                    }
                }
                progress.sourceConnections?.let { connections ->
                    add(if (connections > 1) AppStrings.download_manager_parallel_connections.format(arg0 = connections.toString())
                    else AppStrings.download_manager_single_connection)
                }
            }
        }
        if (details.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                details.forEach { detail ->
                    Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun statusText(item: UrlDownloadItem): String = when (item.status) {
    UrlDownloadStatus.WaitingToStart -> AppStrings.download_manager_waiting_to_start
    UrlDownloadStatus.Queued -> AppStrings.download_manager_queued
    UrlDownloadStatus.Running -> if (item.phase == UrlDownloadPhase.Download) AppStrings.download_manager_fetching else AppStrings.download_manager_delivering
    UrlDownloadStatus.Paused -> AppStrings.download_manager_paused
    UrlDownloadStatus.NeedsNetwork -> AppStrings.download_manager_needs_network
    UrlDownloadStatus.NeedsSource -> AppStrings.download_manager_needs_source
    UrlDownloadStatus.NeedsRestart -> AppStrings.download_manager_needs_restart
    UrlDownloadStatus.NeedsDestination -> AppStrings.download_manager_needs_destination
    UrlDownloadStatus.Publishing -> AppStrings.download_manager_publishing
    UrlDownloadStatus.NeedsVerification -> AppStrings.download_manager_needs_verification
    UrlDownloadStatus.Failed -> AppStrings.download_manager_failed
    UrlDownloadStatus.Completed -> AppStrings.download_manager_completed
    UrlDownloadStatus.Cancelled -> AppStrings.download_manager_cancelled
}
