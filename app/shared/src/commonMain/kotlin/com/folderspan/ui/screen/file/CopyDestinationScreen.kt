package com.folderspan.ui.screen.file

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.toIcon
import com.folderspan.extensions.formatFileSize
import com.folderspan.ui.components.file.FileIcon
import com.folderspan.ui.components.dialog.FileWarningOperationDialog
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import strings.AppStrings

class CopyDestinationScreen(
    private val request: CopyDestinationRequest,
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
        val closePage = { navigator.pop(); Unit }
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
            sources = state.sources, busy = submitting, accepted = accepted.map { it.destination }, message = message,
            snackbar = snackbar, onBack = closePage,
            onScroll = state::rememberScroll,
            onToggle = { target ->
                if (selected.any { it.directory.sameLocation(target.directory) }) state.remove(target.directory)
                else runCatching { select(target) }.onFailure { notify(it.message ?: AppStrings.copy_destination_invalid_selection) }
            },
            onBrowse = { target -> navigator.push(CopyDirectoryScreen(request, target.directory.endpoint, target.directory.file, select)) },
            onMore = { navigator.push(CopyMoreLocationsScreen(request, select)) },
            onRetry = request.discovery::retry,
            onRefresh = { runCatching { request.refresh() }.onFailure { notify(it.message ?: AppStrings.ui_target_unavailable) }; Unit },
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
    sources: List<CopyFileSnapshot>,
    busy: Boolean,
    accepted: List<CopyDestination>,
    message: String?,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    onBack: () -> Unit,
    onScroll: (Int, Int) -> Unit,
    onToggle: (CopyDestination) -> Unit,
    onBrowse: (CopyDestination) -> Unit,
    onMore: () -> Unit,
    onRetry: (CopyEndpointIdentity) -> Unit,
    onRefresh: () -> Unit,
    onSubmit: () -> Unit,
) {
    val pending = selected.filterNot { target -> accepted.any { it.directory.sameLocation(target.directory) } }
    val resources = loads.filter { it.endpoint.endpoint.protocol != FileProtocol.Share }
        .distinctBy { it.endpoint }.sortedBy { it.endpoint.endpoint.protocol.ordinal }
    val gridState = rememberLazyStaggeredGridState(controls.firstVisibleItemIndex, controls.firstVisibleItemOffset)
    var addingDirectory by remember { mutableStateOf(false) }
    var showingSources by remember { mutableStateOf(false) }
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged().collect { onScroll(it.first, it.second) }
    }
    AppScaffold(
        topBar = { TopAppBar(
            title = { Text(AppStrings.copy_destination_title) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.copy_destination_back) } },
            actions = {
                BadgedBox(badge = { if (!showingSources) Badge { Text(if (sources.size > 99) "99+" else sources.size.toString()) } }) {
                    IconButton({ showingSources = !showingSources }, modifier = Modifier.testTag("copy-view-sources")) {
                        Icon(if (showingSources) Icons.Default.Close else Icons.Default.Description, AppStrings.copy_destination_view_sources)
                    }
                }
                IconButton(onRefresh, enabled = !busy) { Icon(Icons.Default.Refresh, AppStrings.copy_destination_refresh) }
            },
        ) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(AppStrings.copy_destination_selected.format(count = selected.size.toString()),
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Button(onSubmit, enabled = !busy && pending.isNotEmpty() && pending.none { it.unavailableReason != null },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("copy-submit")) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(AppStrings.ui_copy)
                    }
                }
            }
        },
    ) { padding ->
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Adaptive(280.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize().padding(padding).testTag("copy-target-list"),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp),
            verticalItemSpacing = 16.dp,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("intro", span = StaggeredGridItemSpan.FullLine) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(AppStrings.copy_destination_sources.format(count = sources.size.toString()), style = MaterialTheme.typography.titleMedium)
                        Text(AppStrings.copy_destination_hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box {
                        TextButton({ addingDirectory = true }, enabled = !busy, modifier = Modifier.testTag("copy-add-directory")) {
                            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(AppStrings.copy_destination_add_directory)
                        }
                        DropdownMenu(addingDirectory, { addingDirectory = false }) {
                            resources.mapNotNull { load -> load.destinations.firstOrNull()
                                ?: candidates.firstOrNull { it.directory.endpoint == load.endpoint } }.forEach { target ->
                                DropdownMenuItem(text = { Text(target.connectionName) },
                                    leadingIcon = { Icon(target.directory.endpoint.endpoint.protocol.copyDestinationIcon(), null) },
                                    modifier = Modifier.testTag("copy-browse-${target.directory.endpoint.connectionBinding}"),
                                    onClick = { addingDirectory = false; onBrowse(target) })
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(AppStrings.copy_destination_more) },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                                onClick = { addingDirectory = false; onMore() })
                        }
                    }
                }
            }
            items(resources.filter { load -> (load.loading || load.error != null) && candidates.none { it.directory.endpoint == load.endpoint } }, key = { "load:${it.endpoint.connectionBinding}" }) { load ->
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(load.endpoint.endpoint.protocol.copyDestinationIcon(), null)
                        Text(load.connectionName, style = MaterialTheme.typography.titleMedium)
                        Text(load.error ?: AppStrings.ui_loading, style = MaterialTheme.typography.bodyMedium,
                            color = if (load.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (load.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        else TextButton({ onRetry(load.endpoint) }, enabled = !busy) { Text(AppStrings.copy_destination_retry) }
                    }
                }
            }
            items(candidates.filter { it.directory.endpoint.endpoint.protocol != FileProtocol.Share },
                key = { "${it.directory.endpoint.connectionBinding}:${it.directory.location.path}:${it.directory.location.storageReference?.id}" }) { target ->
                val checked = selected.any { it.directory.sameLocation(target.directory) }
                val submitted = accepted.any { it.directory.sameLocation(target.directory) }
                val isDefault = resources.any { load -> load.destinations.any { it.directory.sameLocation(target.directory) } }
                val load = resources.firstOrNull { it.endpoint == target.directory.endpoint }
                val reason = target.unavailableReason ?: load?.error
                val canToggle = !busy && !submitted && (checked || reason == null)
                val protocol = target.directory.endpoint.endpoint.protocol
                val color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                Surface(shape = MaterialTheme.shapes.large, color = color,
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                        .testTag("copy-target:${target.directory.endpoint.connectionBinding}:${target.directory.location.path}")
                        .toggleable(checked, enabled = canToggle, role = Role.Checkbox, onValueChange = { onToggle(target) })) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(protocol.copyDestinationIcon(), null, Modifier.padding(top = 4.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(when (protocol) {
                                    FileProtocol.Local -> AppStrings.copy_destination_local
                                    FileProtocol.Device -> AppStrings.copy_destination_device
                                    FileProtocol.Network -> AppStrings.copy_destination_network
                                    FileProtocol.Share -> error("Share is not a copy destination")
                                }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(if (isDefault) target.connectionName else target.name.ifBlank { target.connectionName },
                                    style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                            Checkbox(checked, null, enabled = canToggle, modifier = Modifier.sizeIn(minWidth = 24.dp, minHeight = 24.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (isDefault) AppStrings.copy_destination_home_directory else target.connectionName,
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(target.directory.location.path, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 5, overflow = TextOverflow.Ellipsis)
                        }
                        if (submitted) Text(AppStrings.copy_destination_submitted_target, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        else if (reason != null) Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        if (load?.loading == true) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(AppStrings.ui_loading, style = MaterialTheme.typography.bodySmall)
                        } else if (load?.error != null) TextButton({ onRetry(load.endpoint) }, enabled = !busy) { Text(AppStrings.copy_destination_retry) }
                    }
                }
            }
            if (candidates.isEmpty() && resources.none { it.loading || it.error != null }) item("empty", span = StaggeredGridItemSpan.FullLine) {
                Text(AppStrings.copy_destination_no_targets, Modifier.padding(vertical = 16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            message?.let { error -> item("admission-error", span = StaggeredGridItemSpan.FullLine) {
                Text(error, Modifier.fillMaxWidth().padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            } }
        }
    }
    if (showingSources) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
        val files = remember(sources) { sources.map { it.file } }
        ModalBottomSheet(onDismissRequest = { showingSources = false }, sheetState = sheetState) {
            Column(Modifier.fillMaxWidth().testTag("copy-source-sheet")) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(AppStrings.copy_destination_source_files, style = MaterialTheme.typography.titleLarge)
                        Text(AppStrings.copy_destination_sources.format(count = files.size.toString()), style = MaterialTheme.typography.bodyMedium)
                    }
                    IconButton({ showingSources = false }, modifier = Modifier.testTag("copy-close-sources")) { Icon(Icons.Default.Close, AppStrings.ui_close) }
                }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("copy-source-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(files) { file ->
                        ListItem(headlineContent = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { FileIcon(file) },
                            supportingContent = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(file.path, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    file.protocol.toIcon()
                                    Text(if (file.isDirectory) AppStrings.ui_folder else file.size.formatFileSize(), style = MaterialTheme.typography.bodySmall)
                                }
                            } })
                    }
                }
            }
        }
    }
}

private fun FileProtocol.copyDestinationIcon(): ImageVector = when (this) {
    FileProtocol.Local -> Icons.Default.Computer
    FileProtocol.Device -> Icons.Default.Smartphone
    FileProtocol.Network -> Icons.Default.Cloud
    FileProtocol.Share -> Icons.Default.FolderOpen
}
