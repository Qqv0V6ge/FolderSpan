package com.folderspan.ui.screen.file

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.ui.components.filter.FilterOptionChip
import com.folderspan.ui.components.dialog.FileWarningOperationDialog
import com.folderspan.ui.components.pagestate.PageStateLayout
import com.folderspan.ui.components.pagestate.PageViewState
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.file.*
import com.folderspan.ui.state.main.Notification
import com.folderspan.ui.state.main.NotificationState
import com.folderspan.ui.state.main.NotificationDisplayOptions
import org.koin.compose.koinInject
import kotlin.time.Clock
import com.folderspan.utils.WindowPaneMode
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import strings.AppStrings

/** Only hosts which can create a real independent window provide this action. */
val LocalCopyDestinationWindow = staticCompositionLocalOf<((CopyDestinationRequest) -> Unit)?> { null }

/** Host coordinates relative to the content pane; null means no separating display feature. */
data class CopyDestinationSeparation(val start: Dp, val width: Dp) {
    init { require(start >= 0.dp && width >= 0.dp) }
}
val LocalCopyDestinationSeparation = staticCompositionLocalOf<CopyDestinationSeparation?> { null }

internal fun copyDestinationPaneMode(width: Dp, height: Dp, separation: CopyDestinationSeparation?): WindowPaneMode {
    if (calculateWindowSizeClass(width, height) == WindowSizeClass.Compact) return WindowPaneMode.SinglePane
    if (separation != null && (separation.start < 280.dp || width - separation.start - separation.width < 240.dp)) {
        return WindowPaneMode.SinglePane
    }
    return WindowPaneMode.TwoPane
}

class CopyDestinationScreen(
    private val request: CopyDestinationRequest,
    private val onClose: (() -> Unit)? = null,
) : AppScreenRoute, AutoCloseable {
    private val addedDirectories = mutableStateListOf<CopyDestination>().apply { addAll(request.state.selected.value) }
    private var accepted by mutableStateOf<List<CopyDestinationReceipt>>(emptyList())
    private var message by mutableStateOf<String?>(null)
    override val routeKey = "CopyDestination:${request.state.requestId}"
    override fun close() = request.close()

    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val state = request.state
        val controls by state.controls.collectAsState()
        val selected by state.selected.collectAsState()
        val loads by request.discovery.loads.collectAsState()
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var submitting by remember { mutableStateOf(false) }
        val notifications = koinInject<NotificationState>()
        LaunchedEffect(loads) {
            selected.forEach { target ->
                val load = loads.firstOrNull { it.endpoint == target.directory.endpoint }
                if (load == null || load.error != null) {
                    state.updateAvailability(target.directory, load?.error ?: AppStrings.ui_target_endpoint_unavailable)
                } else if (!load.loading && target.unavailableReason != null) {
                    try {
                        request.resolveDirectory(target.directory.endpoint, target.directory.file)
                        state.updateAvailability(target.directory, null)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { state.updateAvailability(target.directory, error.message ?: AppStrings.ui_target_unavailable) }
                }
            }
        }
        val openWindow = LocalCopyDestinationWindow.current
        val closePage = { if (onClose != null) onClose.invoke() else navigator.pop(); Unit }
        val notify: (String) -> Unit = { text -> scope.launch { snackbar.showSnackbar(text) }; Unit }
        val select: (CopyDestination) -> Unit = { destination ->
            val result = state.select(destination)
            if (result == CopyDestinationSelectionResult.Added && addedDirectories.none { it.directory.sameLocation(destination.directory) }) addedDirectories.add(destination)
            if (result != CopyDestinationSelectionResult.Added && result != CopyDestinationSelectionResult.AlreadySelected) {
                error(AppStrings.copy_destination_invalid_selection)
            }
        }
        val warning by request.operationState.isWarningOperationDialog.collectAsState()
        if (warning) {
            FileWarningOperationDialog(request.operationState.files.filter { it.isConflict },
                onOperationTypeChange = { operation, type ->
                    val index = request.operationState.files.indexOf(operation)
                    if (index >= 0) request.operationState.files[index] = operation.withCopy(type = type)
                }, onConfirm = { request.operationState.updateWarningOperationDialog(false) },
                onCancel = { request.operationState.files.clear(); request.operationState.updateWarningOperationDialog(false) })
        }
        CopyDestinationPage(
            controls = controls, loads = loads, selected = selected,
            candidates = state.visibleDestinations((selected + loads.flatMap { it.destinations } + addedDirectories).fold(emptyList()) { known, target ->
                if (known.any { it.directory.sameLocation(target.directory) }) known else known + target
            }),
            sourceCount = state.sources.size, busy = submitting, accepted = accepted.map { it.destination }, message = message,
            snackbar = snackbar, onBack = closePage,
            onQuery = state::setQuery, onType = state::toggleType, onGroup = state::setGroupExpanded,
            onAllExpanded = state::setAllExpanded, onShowSelected = state::showSelected, onScroll = state::rememberScroll,
            onToggle = { target ->
                if (selected.any { it.directory.sameLocation(target.directory) }) state.remove(target.directory)
                else runCatching { select(target) }.onFailure { notify(it.message ?: AppStrings.copy_destination_invalid_selection) }
            },
            onRemove = { state.remove(it.directory) },
            onBrowse = { target -> navigator.push(CopyDirectoryScreen(request, target.directory.endpoint, target.directory.file, select)) },
            onMore = { navigator.push(CopyMoreLocationsScreen(request, select)) },
            onRetry = request.discovery::retry,
            onRefresh = { runCatching { request.refresh() }.onFailure { notify(it.message ?: AppStrings.ui_target_unavailable) }; Unit },
            onNewWindow = openWindow?.let { open -> { runCatching { open(request.fork()) }.onFailure { notify(it.message ?: AppStrings.ui_target_unavailable) }; Unit } },
            onSubmit = {
                if (!submitting) {
                    submitting = true
                    scope.launch {
                        try {
                            val result = request.submit()
                            accepted = result.accepted
                            if (result.fullyAccepted) {
                                // Submission transfers ownership to Tasks; it does not mean the copy has finished.
                                notifications.upsert(Notification(
                                    id = Clock.System.now().toEpochMilliseconds(), title = AppStrings.copy_destination_title,
                                    message = AppStrings.copy_destination_submitted.format(count = result.accepted.size.toString()),
                                    displayOptions = NotificationDisplayOptions(showInBanner = true, sendSystemNotification = false),
                                ))
                                closePage()
                            } else {
                                message = AppStrings.copy_destination_partial.format(accepted = result.accepted.size.toString(), remaining = result.remaining.size.toString()) +
                                    result.error?.let { "\n$it" }.orEmpty()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            message = error.message ?: AppStrings.ui_file_copy_failed
                        } finally { submitting = false }
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CopyDestinationPage(
    controls: CopyDestinationControls,
    loads: List<CopyDestinationLoad>,
    selected: List<CopyDestination>,
    candidates: List<CopyDestination>,
    sourceCount: Int,
    busy: Boolean,
    accepted: List<CopyDestination>,
    message: String?,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onType: (FileProtocol) -> Unit,
    onGroup: (FileProtocol, Boolean) -> Unit,
    onAllExpanded: (Boolean) -> Unit,
    onShowSelected: (Boolean) -> Unit,
    onScroll: (Int, Int) -> Unit,
    onToggle: (CopyDestination) -> Unit,
    onRemove: (CopyDestination) -> Unit,
    onBrowse: (CopyDestination) -> Unit,
    onMore: () -> Unit,
    onRetry: (CopyEndpointIdentity) -> Unit,
    onRefresh: () -> Unit,
    onNewWindow: (() -> Unit)? = null,
    onSubmit: () -> Unit,
) {
    val pending = selected.filterNot { target -> accepted.any { it.directory.sameLocation(target.directory) } }
    val listState = rememberLazyListState(controls.firstVisibleItemIndex, controls.firstVisibleItemOffset)
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged().collect { onScroll(it.first, it.second) }
    }
    AppScaffold(
        topBar = { CopyControlPane { TopAppBar(
            title = { Column {
                Text(AppStrings.copy_destination_title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(AppStrings.copy_destination_sources.format(count = sourceCount.toString()), style = MaterialTheme.typography.bodySmall)
            } },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.copy_destination_back) } },
            actions = {
                if (onNewWindow != null) IconButton(onNewWindow, enabled = !busy) { Icon(Icons.Default.OpenInNew, AppStrings.copy_destination_new_window) }
                IconButton(onRefresh, enabled = !busy) { Icon(Icons.Default.Refresh, AppStrings.copy_destination_refresh) }
            },
        ) } },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { CopyControlPane { Surface(tonalElevation = 2.dp) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ onShowSelected(!controls.showSelected) }, Modifier.testTag("copy-view-selected")) {
                    Text(AppStrings.copy_destination_selected.format(count = selected.size.toString()))
                    Text(" · " + if (controls.showSelected) AppStrings.copy_destination_view_all else AppStrings.copy_destination_view_selected)
                }
                Button(onSubmit, enabled = !busy && pending.isNotEmpty() && pending.none { it.unavailableReason != null }, modifier = Modifier.testTag("copy-submit")) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(AppStrings.copy_destination_submit.format(count = pending.size.toString()))
                }
            }
        } } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            CopyControlPane {
            OutlinedTextField(controls.query, onQuery, enabled = !busy, singleLine = true,
                label = { Text(AppStrings.copy_destination_search) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("copy-search"))
            }
            CopyControlPane {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FileProtocol.entries.forEach { type ->
                    FilterOptionChip(selected = type in controls.types, label = type.copyDestinationLabel(), onClick = { onType(type) })
                }
                TextButton({ onAllExpanded(controls.expandedGroups.isEmpty()) }) { Text(if (controls.expandedGroups.isEmpty()) AppStrings.copy_destination_expand else AppStrings.copy_destination_collapse) }
                TextButton(onMore, enabled = !busy) { Text(AppStrings.copy_destination_more) }
            }
            }
            if (message != null) Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val contentWidth = maxWidth
                val separation = LocalCopyDestinationSeparation.current
                val twoPanes = copyDestinationPaneMode(maxWidth, maxHeight, separation) == WindowPaneMode.TwoPane
                Row(Modifier.fillMaxSize()) {
                    // A narrow pane uses the side with usable width when a host reports a separating feature.
                    val leading = separation?.let { if (twoPanes) it.start else if (it.start < contentWidth - it.start - it.width) 0.dp else it.start }.takeIf { it != null }
                    val listModifier = if (twoPanes && separation != null) Modifier.width(separation.start) else if (!twoPanes && separation != null) {
                        if (leading == 0.dp) Modifier.padding(start = separation.start + separation.width).weight(1f) else Modifier.width(separation.start)
                    } else Modifier.weight(if (twoPanes) 1.6f else 1f)
                    if (controls.showSelected && !twoPanes) {
                        CopySelectedList(selected, accepted, busy, onRemove, listModifier)
                    } else {
                        val pageState = when {
                            candidates.isNotEmpty() || loads.any { it.error != null } -> PageViewState.Content
                            loads.any { it.loading } -> PageViewState.Loading
                            controls.query.isNotBlank() || controls.types.isNotEmpty() -> PageViewState.Empty(AppStrings.copy_destination_no_matches)
                            else -> PageViewState.Empty(AppStrings.copy_destination_no_targets)
                        }
                        PageStateLayout(pageState, listModifier.fillMaxHeight()) {
                            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("copy-target-list")) {
                                FileProtocol.entries.forEach { type ->
                                    val matching = candidates.filter { it.directory.endpoint.endpoint.protocol == type }
                                    val typeLoads = loads.filter { it.endpoint.endpoint.protocol == type }
                                    if (matching.isNotEmpty() || typeLoads.any { it.loading || it.error != null } && (controls.types.isEmpty() || type in controls.types)) {
                                        item("group:$type") {
                                            ListItem(headlineContent = { Text(type.copyDestinationLabel(), style = MaterialTheme.typography.titleSmall) },
                                                supportingContent = { Text(AppStrings.copy_destination_group_count.format(matches = matching.size.toString(), selected = selected.count { it.directory.endpoint.endpoint.protocol == type }.toString())) },
                                                trailingContent = { Text(if (type in controls.expandedGroups) "−" else "+") },
                                                modifier = Modifier.clickable { onGroup(type, type !in controls.expandedGroups) })
                                        }
                                        if (type in controls.expandedGroups) {
                                            items(typeLoads.filter { it.loading || it.error != null }, key = { "load:${it.endpoint.connectionBinding}" }) { load ->
                                                ListItem(headlineContent = { Text(load.connectionName) }, supportingContent = { Text(load.error ?: AppStrings.ui_loading) },
                                                    trailingContent = { if (load.loading) CircularProgressIndicator(Modifier.size(24.dp)) else TextButton({ onRetry(load.endpoint) }) { Text(AppStrings.copy_destination_retry) } })
                                            }
                                            items(matching, key = { "${it.directory.endpoint.connectionBinding}:${it.directory.location.path}:${it.directory.location.storageReference?.id}" }) { target ->
                                                val isAccepted = accepted.any { it.directory.sameLocation(target.directory) }
                                                CopyDestinationRow(target, selected.any { it.directory.sameLocation(target.directory) }, isAccepted,
                                                    enabled = !busy && !isAccepted, onToggle = { onToggle(target) }, onBrowse = { onBrowse(target) })
                                            }
                                        }
                                    }
                                }
                                if (candidates.isNotEmpty() && candidates.none { it.unavailableReason == null }) item("readonly") { Text(AppStrings.copy_destination_no_writable, Modifier.padding(16.dp)) }
                            }
                        }
                    }
                    if (twoPanes) {
                        if (separation != null) Spacer(Modifier.width(separation.width)) else VerticalDivider()
                        CopySelectedList(selected, accepted, busy, onRemove, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CopyControlPane(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val separation = LocalCopyDestinationSeparation.current
        val pane = when {
            separation == null -> Modifier.fillMaxWidth()
            separation.start >= 280.dp -> Modifier.width(minOf(separation.start, maxWidth))
            else -> Modifier.fillMaxWidth().padding(start = minOf(separation.start + separation.width, maxWidth))
        }
        Box(pane) { content() }
    }
}

@Composable
private fun CopyDestinationRow(target: CopyDestination, selected: Boolean, accepted: Boolean, enabled: Boolean, onToggle: () -> Unit, onBrowse: () -> Unit) {
    val canSelect = enabled && target.unavailableReason == null && target.directory.isDirectory && target.directory.endpoint.endpoint.protocol != FileProtocol.Share
    ListItem(
        headlineContent = { Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Column {
            Text(target.connectionName + " · " + target.directory.location.path, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (accepted) Text(AppStrings.copy_destination_submitted_target, color = MaterialTheme.colorScheme.primary)
            else target.unavailableReason?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 3) }
        } },
        leadingContent = { Checkbox(selected, null, enabled = canSelect) },
        trailingContent = { IconButton(onBrowse, enabled = enabled && target.directory.endpoint.endpoint.protocol != FileProtocol.Share) { Icon(Icons.Default.FolderOpen, AppStrings.copy_destination_directory) } },
        modifier = Modifier.fillMaxWidth().toggleable(selected, enabled = canSelect, role = Role.Checkbox, onValueChange = { onToggle() }),
    )
}

@Composable
private fun CopySelectedList(selected: List<CopyDestination>, accepted: List<CopyDestination>, busy: Boolean, onRemove: (CopyDestination) -> Unit, modifier: Modifier) {
    PageStateLayout(if (selected.isEmpty()) PageViewState.Empty(AppStrings.copy_destination_none_selected) else PageViewState.Content, modifier.fillMaxHeight()) {
        LazyColumn(Modifier.fillMaxSize().testTag("copy-selected-list")) {
            item { Text(AppStrings.copy_destination_view_selected, Modifier.padding(16.dp), style = MaterialTheme.typography.titleSmall) }
            items(selected, key = { "${it.directory.endpoint.connectionBinding}:${it.directory.location.path}" }) { target ->
                val submitted = accepted.any { it.directory.sameLocation(target.directory) }
                ListItem(headlineContent = { Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Column { Text(target.directory.location.path, maxLines = 3, overflow = TextOverflow.Ellipsis); Text(if (submitted) AppStrings.copy_destination_submitted_target else target.unavailableReason ?: target.connectionName) } },
                    trailingContent = { IconButton({ onRemove(target) }, enabled = !busy && !submitted) { Icon(Icons.Default.Close, AppStrings.copy_destination_remove) } })
            }
        }
    }
}

private fun FileProtocol.copyDestinationLabel(): String = when (this) {
    FileProtocol.Local -> AppStrings.copy_destination_local
    FileProtocol.Device -> AppStrings.copy_destination_device
    FileProtocol.Share -> AppStrings.copy_destination_share
    FileProtocol.Network -> AppStrings.copy_destination_network
}
