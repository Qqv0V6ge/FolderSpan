package com.folderspan.ui.screen.file

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
            sourceCount = state.sources.size, busy = submitting, accepted = accepted.map { it.destination }, message = message,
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
    sourceCount: Int,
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
    val listState = rememberLazyListState(controls.firstVisibleItemIndex, controls.firstVisibleItemOffset)
    var addingDirectory by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged().collect { onScroll(it.first, it.second) }
    }
    AppScaffold(
        topBar = { TopAppBar(
            title = { Text(AppStrings.copy_destination_title) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.copy_destination_back) } },
            actions = { IconButton(onRefresh, enabled = !busy) { Icon(Icons.Default.Refresh, AppStrings.copy_destination_refresh) } },
        ) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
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
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(state = listState, modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().testTag("copy-target-list"),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item("intro") {
                    Text(AppStrings.copy_destination_sources.format(count = sourceCount.toString()),
                        style = MaterialTheme.typography.titleMedium)
                    Text(AppStrings.copy_destination_hint, Modifier.padding(top = 8.dp, bottom = 16.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(resources.filter { load -> (load.loading || load.error != null) && candidates.none { it.directory.endpoint == load.endpoint } }, key = { "load:${it.endpoint.connectionBinding}" }) { load ->
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        ListItem(headlineContent = { Text(load.connectionName) },
                            leadingContent = { Icon(load.endpoint.endpoint.protocol.copyDestinationIcon(), null) },
                            supportingContent = { Text(load.error ?: AppStrings.ui_loading, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                if (load.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                else TextButton({ onRetry(load.endpoint) }, enabled = !busy) { Text(AppStrings.copy_destination_retry) }
                            }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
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
                    val color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                    ListItem(
                        headlineContent = { Text(if (isDefault) target.connectionName else target.name.ifBlank { target.connectionName }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (isDefault) target.directory.location.path else target.connectionName + " · " + target.directory.location.path,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (submitted) Text(AppStrings.copy_destination_submitted_target, color = MaterialTheme.colorScheme.primary)
                            else reason?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        } },
                        leadingContent = { Icon(if (isDefault) target.directory.endpoint.endpoint.protocol.copyDestinationIcon() else Icons.Default.FolderOpen, null) },
                        trailingContent = { Row(verticalAlignment = Alignment.CenterVertically) {
                            if (load?.loading == true) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else if (load?.error != null) IconButton({ onRetry(load.endpoint) }, enabled = !busy) {
                                Icon(Icons.Default.Refresh, AppStrings.copy_destination_retry)
                            }
                            Checkbox(checked, null, enabled = canToggle)
                        } },
                        colors = ListItemDefaults.colors(containerColor = color),
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                            .toggleable(checked, enabled = canToggle, role = Role.Checkbox, onValueChange = { onToggle(target) }),
                    )
                }
                if (candidates.isEmpty() && resources.none { it.loading || it.error != null }) item("empty") {
                    Text(AppStrings.copy_destination_no_targets, Modifier.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item("add-directory") {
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
                message?.let { error -> item("admission-error") {
                    Text(error, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                } }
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
