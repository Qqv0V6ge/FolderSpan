package com.folderspan.ui.screen.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import com.folderspan.ui.components.dialog.PathSelectorDialog
import com.folderspan.ui.components.file.FileSelectorFeatureKeys
import com.folderspan.ui.components.fields.PasswordOutlinedTextField
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.components.showLatestSnackbar
import com.folderspan.ui.components.list.groupedListItemShape
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.clipboard.parseStandaloneHttpUrl
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.http.clipboard.ClipboardByteRange
import com.folderspan.service.http.clipboard.DEFAULT_DOWNLOAD_CONNECTIONS
import com.folderspan.service.http.clipboard.DownloadConnectionResult
import com.folderspan.service.http.clipboard.DownloadRequestOptions
import com.folderspan.service.http.clipboard.ImportedDownloadRequest
import com.folderspan.service.http.clipboard.MAX_DOWNLOAD_CONNECTIONS
import com.folderspan.service.http.clipboard.parseDownloadRequestHeaders
import com.folderspan.service.http.clipboard.parseRawDownloadRequest
import com.folderspan.extensions.formatFileSize
import com.folderspan.service.http.clipboard.sanitizeClipboardDownloadFileName
import com.folderspan.ui.state.file.CopyDestination
import com.folderspan.data.file.FileProtocol
import com.folderspan.ui.state.file.DownloadConflictMode
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.UrlDownloadItem
import com.folderspan.ui.state.file.UrlDownloadManager
import com.folderspan.ui.state.file.UrlDownloadStatus
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.ui.state.main.MainState
import io.ktor.http.Url
import io.ktor.http.decodeURLPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings
import kotlin.uuid.Uuid
import kotlin.math.roundToInt

fun parseDownloadShareLink(input: String): String? = parseStandaloneHttpUrl(input)

fun MainState.openUrlDownloadManager() {
    requestOpenScreen(UrlDownloadManagerScreen())
}

fun MainState.openUrlDownloadDraft(input: String): Boolean {
    val url = parseDownloadShareLink(input) ?: return false
    requestOpenScreen(UrlDownloadManagerScreen(url))
    return true
}

internal class UrlDownloadManagerScreen(
    private val initialUrl: String? = null,
    private val initialTaskId: String? = null,
) : AppScreenRoute {
    override val routeKey = when {
        initialUrl != null -> "UrlDownloadDraft:${Uuid.random()}"
        initialTaskId != null -> "UrlDownloadTask:$initialTaskId"
        else -> super.routeKey
    }
    override val requiresSoftwareConsent: Boolean = true

    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val fileState = koinInject<FileState>()
        val generation = WebUiAttachment.sessionGeneration
        val manager = remember(fileState, generation, WebUiAttachment.hasSession) { fileState.urlDownloadManager }
        if (manager == null) {
            AppScaffold(topBar = { DownloadTopBar(AppStrings.download_manager_title) { navigator.pop() } }) { insets ->
                DownloadUnavailable(
                    message = if (WebUiAttachment.hasSession) AppStrings.download_manager_runtime_upgrade
                    else AppStrings.download_manager_runtime_login,
                    modifier = Modifier.padding(insets),
                )
            }
            return
        }
        key(manager) { DownloadContent(fileState, manager) }
    }

    @Composable
    private fun DownloadContent(fileState: FileState, manager: UrlDownloadManager) {
        val navigator = LocalAppNavigator.currentOrThrow
        var tasks by remember { mutableStateOf(emptyList<UrlDownloadItem>()) }
        var editing by remember { mutableStateOf(initialUrl != null) }
        var sharedUrl by remember { mutableStateOf(initialUrl) }
        var sourceTask by remember { mutableStateOf<UrlDownloadItem?>(null) }
        var rangeTask by remember { mutableStateOf<UrlDownloadItem?>(null) }
        var restartTask by remember { mutableStateOf<UrlDownloadItem?>(null) }
        var conflictTask by remember { mutableStateOf<UrlDownloadItem?>(null) }
        var failure by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        var loadFailed by remember { mutableStateOf(false) }
        var reload by remember { mutableStateOf(0) }
        val scope = rememberCoroutineScope()
        val listState = remember { DownloadListState(initialTaskId) }
        val history = rememberDownloadHistory(manager, listState.historyFilter, listState.historyFocusedId, reload)
        LaunchedEffect(manager, reload) {
            loading = true
            loadFailed = !tryDownloadAction {
                manager.restore()
                manager.tasks.collect { loaded ->
                    tasks = loaded
                    loading = false
                }
            }
            if (loadFailed) tasks = emptyList()
            loading = false
        }
        fun run(action: suspend () -> Boolean) {
            scope.launch { failure = !tryDownloadAction { check(action()) } }
        }

        fun closeDraft() {
            editing = false
            sharedUrl = null
        }
        fun openDestination(item: UrlDownloadItem) {
            run {
                manager.openLocation(item.id)
                navigator.popToRoot()
                true
            }
        }
        fun primaryActionFor(item: UrlDownloadItem) = downloadPrimaryAction(
            item,
            onStart = {
                if (item.nameConflict) conflictTask = item
                else run { manager.startOrResume(item.id, item.status, keepBoth = false) }
            },
            onPause = { run { manager.pause(item.id) } },
            onUpdateSource = if (manager.canSubmitSource) ({ sourceTask = item }) else null,
            onOpen = { openDestination(item) },
        )
        if (editing) {
            DownloadDraft(
                modifier = Modifier,
                targetPicker = { dismiss, selected -> DownloadTargetPicker(fileState, manager, dismiss, selected) },
                onSubmit = { url, name, target, start, requestId, options, mode ->
                    manager.enqueue(
                        url, name, target, start, requestId, options.cookie, options.authorization,
                        options.connections, options.headers, mode,
                    )
                },
                conflictModes = manager::conflictModes,
                supportsRequestOptions = manager.supportsRequestOptions,
                onTestConnection = if (manager.supportsSourceProbe) manager::testConnection else null,
                maximumConnections = manager.maximumConnections,
                destinationLabel = manager::destinationLabel,
                onDismiss = ::closeDraft,
                initialUrl = sharedUrl.orEmpty(),
            )
        } else {
            DownloadQueuePage(
                listState = listState,
                tasks = (tasks + history?.items.orEmpty()).distinctBy { it.id },
                loading = loading || (tasks.isEmpty() && history?.initialLoading == true) ||
                    (listState.historyFocusedId != null && history?.initialLoading == true),
                loadFailed = loadFailed || (tasks.isEmpty() && history?.items.isNullOrEmpty() && history?.failed == true),
                actionFailed = failure,
                canSubmitSource = manager.canSubmitSource,
                hasWritableTargets = manager.hasWritableTargets,
                onBack = { navigator.pop() },
                onNew = { editing = true },
                onReload = { reload++ },
                onBatch = { action, item ->
                    when (action) {
                        DownloadBatchAction.Start, DownloadBatchAction.Resume ->
                            manager.startOrResume(item.id, item.status, keepBoth = false)
                        DownloadBatchAction.Pause -> manager.pause(item.id)
                        DownloadBatchAction.Cancel -> manager.cancel(item.id)
                    }
                },
                primaryActionFor = ::primaryActionFor,
                progressFor = { it.progress ?: manager.progress(it.id) },
                historyPaging = history,
            ) { item, primaryAction ->
                DownloadTaskDetails(
                    item, item.progress ?: manager.progress(item.id),
                    primaryAction = primaryAction,
                    onCancel = { run { manager.cancel(item.id) } },
                    onRestart = { restartTask = item },
                    onShowRanges = if (manager.supportsConfirmedRanges) ({ rangeTask = item }) else null,
                )
            }
        }
        rangeTask?.let { item ->
            DownloadRanges(
                id = item.id,
                fileName = item.fileName,
                load = { manager.confirmedRanges(item.id) },
                onDismiss = { rangeTask = null },
            )
        }
        sourceTask?.let { item ->
            DownloadUpdateLink(manager.supportsRequestOptions, manager.maximumConnections, onDismiss = { sourceTask = null }) { url, options ->
                if (manager.updateSource(item.id, url, options.cookie, options.authorization, options.connections, options.headers)) {
                    if (item.status == UrlDownloadStatus.NeedsSource) manager.startOrResume(item.id, item.status, keepBoth = false)
                    sourceTask = null
                    true
                } else false
            }
        }
        conflictTask?.let { item ->
            DownloadConflictDialog(
                fileName = item.fileName,
                allowOverwrite = DownloadConflictMode.Overwrite in manager.conflictModes(item.protocol),
                onDismiss = { conflictTask = null },
                onConfirm = { mode ->
                    conflictTask = null
                    run { manager.resolveNameConflict(item.id, mode) }
                },
            )
        }
        restartTask?.let { item ->
            AlertDialog(
                onDismissRequest = { restartTask = null },
                title = { Text(AppStrings.download_manager_restart) },
                text = { Text(AppStrings.download_manager_restart_question) },
                confirmButton = {
                    TextButton(onClick = { restartTask = null; run { manager.restart(item.id) } }) {
                        Text(AppStrings.download_manager_restart)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { restartTask = null }) { Text(AppStrings.ui_cancel) }
                },
            )
        }
    }
}

@Composable
internal fun DownloadRanges(
    id: String,
    fileName: String,
    load: suspend () -> List<ClipboardByteRange>,
    onDismiss: () -> Unit,
) {
    var ranges by remember(id) { mutableStateOf<List<ClipboardByteRange>?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        failed = !tryDownloadAction { ranges = load() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.download_manager_segments) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val confirmed = ranges
                when {
                    failed -> DownloadNotice(AppStrings.download_manager_operation_failed, error = true)
                    confirmed == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    confirmed.isEmpty() -> Text(AppStrings.download_manager_no_segments)
                    else -> {
                        Text(AppStrings.download_manager_segment_summary.format(
                            arg0 = confirmed.size.toString(), arg1 = confirmed.sumOf(ClipboardByteRange::length).formatFileSize(),
                        ), style = MaterialTheme.typography.bodySmall)
                        LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                            itemsIndexed(confirmed, key = { _, it -> it.index }) { index, range ->
                                ListItem(
                                    headlineContent = { Text(range.length.formatFileSize()) },
                                    supportingContent = {
                                        Text(AppStrings.download_manager_segment_interval.format(
                                            arg0 = range.first.formatFileSize(), arg1 = range.last.formatFileSize(),
                                        ))
                                    },
                                    leadingContent = {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier.clip(groupedListItemShape(index, confirmed.size)),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_close) } },
    )
}

@Composable
internal fun DownloadDraft(
    modifier: Modifier,
    targetPicker: @Composable (() -> Unit, (CopyDestination) -> Unit) -> Unit,
    onSubmit: suspend (String, String, CopyDestination, Boolean, String, DownloadRequestOptions, DownloadConflictMode) -> Unit,
    onDismiss: () -> Unit,
    initialUrl: String = "",
    destinationLabel: (CopyDestination) -> String = { it.connectionName },
    conflictModes: (FileProtocol) -> List<DownloadConflictMode> = {
        listOf(DownloadConflictMode.KeepBoth, DownloadConflictMode.Ask, DownloadConflictMode.Overwrite)
    },
    supportsRequestOptions: Boolean = true,
    maximumConnections: Int = MAX_DOWNLOAD_CONNECTIONS,
    onTestConnection: (suspend (String, DownloadRequestOptions) -> DownloadConnectionResult)? = null,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var fileName by remember { mutableStateOf(suggestedFileName(initialUrl)) }
    var selected by remember { mutableStateOf<CopyDestination?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var importingRequest by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var preferredMode by remember { mutableStateOf(DownloadConflictMode.KeepBoth) }
    val requestFields = remember(maximumConnections) { DownloadRequestFieldsState(maximumConnections) }
    val scope = rememberCoroutineScope()
    val validUrl = parseStandaloneHttpUrl(url)
    val linkError = AppStrings.ui_link_address_invalid.takeIf { url.isNotBlank() && validUrl == null }
    val options = requestFields.options(supportsRequestOptions)
    val modes = selected?.let { conflictModes(it.directory.location.protocol) }.orEmpty()
    val mode = preferredMode.takeIf { it in modes } ?: modes.firstOrNull()
    val suggestedName = remember(validUrl) { suggestedFileName(validUrl.orEmpty()) }
    val resolvedFileName = fileName.ifBlank { suggestedName }
    val requestIds = remember(validUrl, resolvedFileName, selected, mode, requestFields.connections, requestFields.cookie,
        requestFields.token, requestFields.headers) { mutableMapOf<Boolean, String>() }
    val nameValid = resolvedFileName.isNotBlank() && sanitizeClipboardDownloadFileName(resolvedFileName) == resolvedFileName
    val connectionSnackbar = remember { SnackbarHostState() }
    var connectionCheck by remember(validUrl, options?.connections, options?.cookie, options?.authorization, options?.headers) {
        mutableStateOf<(suspend () -> DownloadConnectionResult)?>(null)
    }
    var testingConnection by remember(connectionCheck) { mutableStateOf(connectionCheck != null) }
    LaunchedEffect(connectionCheck) {
        val check = connectionCheck ?: return@LaunchedEffect
        val result = try {
            check()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            testingConnection = false
        }
        val status = result?.let { AppStrings.download_manager_connection_status.format(arg0 = it.status.toString()) }
        val size = result?.size?.formatFileSize()
        val message = when {
            status == null -> AppStrings.download_manager_connection_failed
            size != null -> AppStrings.download_manager_connection_size.format(arg0 = status, arg1 = size)
            else -> status
        }
        connectionSnackbar.showLatestSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    fun changeUrl(changed: String) {
        if (fileName.isBlank() || fileName == suggestedFileName(url)) fileName = suggestedFileName(changed)
        url = changed
    }
    fun testConnection() {
        val probe = onTestConnection ?: return
        val link = validUrl ?: return
        val request = options ?: return
        connectionCheck = { probe(link, request) }
    }
    fun submit(start: Boolean) {
        val link = validUrl ?: return
        val target = selected ?: return
        val request = options ?: return
        val conflictMode = mode ?: return
        if (!nameValid) return
        fileName = resolvedFileName
        val requestId = requestIds.getOrPut(start) { Uuid.random().toHexString() }
        saving = true
        scope.launch {
            try {
                failure = !tryDownloadAction { onSubmit(link, resolvedFileName, target, start, requestId, request, conflictMode) }
                if (!failure) onDismiss()
            } finally {
                saving = false
            }
        }
    }
    val linkField: @Composable (Modifier) -> Unit = { fieldModifier ->
            OutlinedTextField(
                url, ::changeUrl,
                modifier = fieldModifier.testTag("downloadUrl"),
                label = { Text(AppStrings.ui_link_address) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = linkError != null,
                supportingText = linkError?.let { message -> { Text(message) } },
                enabled = !saving,
            )
    }
    val nameField: @Composable (Modifier) -> Unit = { fieldModifier ->
            OutlinedTextField(
                fileName, { fileName = it },
                modifier = fieldModifier.testTag("downloadFileName").onFocusChanged { focus ->
                    if (!focus.hasFocus && fileName.isBlank()) fileName = suggestedName
                },
                label = { Text(AppStrings.download_manager_file_name) },
                placeholder = suggestedName.takeIf(String::isNotEmpty)?.let { name -> { Text(name) } },
                singleLine = true,
                isError = fileName.isNotBlank() && !nameValid,
                enabled = !saving,
            )
    }
    val enabled = !saving && validUrl != null && nameValid && mode != null && options != null
    AppScaffold(
        modifier = modifier.fillMaxSize().imePadding(),
        topBar = {
            DownloadTopBar(AppStrings.download_manager_add, onDismiss) {
                if (supportsRequestOptions) {
                    IconButton(
                        onClick = { importingRequest = true },
                        enabled = !saving,
                        modifier = Modifier.testTag("downloadImportRequest"),
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = AppStrings.download_manager_import_request)
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(connectionSnackbar, Modifier.testTag("downloadConnectionSnackbar")) },
        bottomBar = {
            DownloadDraftBottomBar(
                saving = saving,
                canSubmit = enabled,
                canTest = !saving && !testingConnection && validUrl != null && options != null,
                testing = testingConnection,
                onTest = if (onTestConnection != null) ::testConnection else null,
                onDownloadLater = { submit(false) },
                onDownloadNow = { submit(true) },
            )
        },
    ) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
            val wide = calculateWindowSizeClass(maxWidth, maxHeight) >= WindowSizeClass.Expanded
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
            ) {
                DownloadFormSection(AppStrings.download_manager_source_section, Icons.Default.Link, topPadding = 0.dp) {
                    if (wide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            linkField(Modifier.weight(2f))
                            nameField(Modifier.weight(1f))
                        }
                    } else {
                        linkField(Modifier.fillMaxWidth())
                        nameField(Modifier.fillMaxWidth())
                    }
                }
                DownloadFormSection(AppStrings.download_manager_destination_section, Icons.Default.FolderOpen) {
                    val target = selected
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        if (target != null) Column {
                            Text(destinationLabel(target), style = MaterialTheme.typography.titleSmall)
                            Text(target.directory.location.path, style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedButton(
                            onClick = { choosing = true }, enabled = !saving, modifier = Modifier.testTag("downloadTarget"),
                        ) {
                            Text(if (target == null) AppStrings.download_manager_select_target else AppStrings.download_manager_change_target)
                        }
                    }
                    if (mode != null) {
                        DownloadConflictOptions(
                            available = modes,
                            selected = mode,
                            enabled = !saving,
                            onSelect = { preferredMode = it },
                        )
                    }
                }
                DownloadFormSection(AppStrings.download_manager_request_options, Icons.Default.Tune) {
                    DownloadRequestFields(requestFields, supportsRequestOptions, maximumConnections, wide, enabled = !saving)
                    if (options == null) DownloadNotice(AppStrings.download_manager_invalid_request_options, error = true)
                }
                if (failure) DownloadNotice(AppStrings.download_manager_operation_failed, error = true)
            }
        }
    }
    if (importingRequest) {
        ImportDownloadRequestDialog(onDismiss = { importingRequest = false }) { imported ->
            changeUrl(imported.url)
            requestFields.import(imported.options)
            connectionCheck = null
            importingRequest = false
            failure = false
        }
    }
    if (choosing) {
        targetPicker({ choosing = false }) { target ->
            selected = target
            val available = conflictModes(target.directory.location.protocol)
            if (preferredMode !in available) preferredMode = available.first()
            choosing = false
            failure = false
        }
    }
}

@Composable
private fun ImportDownloadRequestDialog(
    onDismiss: () -> Unit,
    onImport: (ImportedDownloadRequest) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val request = remember(text) { runCatching { parseRawDownloadRequest(text) }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.download_manager_import_request) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AppStrings.download_manager_import_request_help)
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 32_768) text = it },
                    modifier = Modifier.fillMaxWidth().testTag("rawDownloadRequestText"),
                    label = { Text(AppStrings.download_manager_raw_request) },
                    minLines = 4,
                    maxLines = 8,
                    isError = text.isNotBlank() && request == null,
                )
            }
        },
        confirmButton = {
            Button(onClick = { request?.let(onImport) }, enabled = request != null) {
                Text(AppStrings.download_manager_apply_request)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_cancel) } },
    )
}

@Composable
private fun DownloadDraftBottomBar(
    saving: Boolean,
    canSubmit: Boolean,
    canTest: Boolean,
    testing: Boolean,
    onTest: (() -> Unit)?,
    onDownloadLater: () -> Unit,
    onDownloadNow: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (saving || testing) LinearProgressIndicator(Modifier.fillMaxWidth())
        BottomAppBar(
            modifier = Modifier.testTag("downloadBottomBar"),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            actions = {
                if (onTest != null) {
                    TextButton(
                        onClick = onTest,
                        enabled = canTest,
                        modifier = Modifier.testTag("downloadTestConnection"),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text(if (testing) AppStrings.ui_testing else AppStrings.download_manager_test_connection)
                    }
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = onDownloadLater,
                    enabled = canSubmit,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text(AppStrings.download_manager_start_later, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.width(8.dp))
            },
            floatingActionButton = {
                val colors = MaterialTheme.colorScheme
                val containerColor = if (canSubmit) BottomAppBarDefaults.bottomAppBarFabColor else colors.surfaceVariant
                FloatingActionButton(
                    onClick = { if (canSubmit) onDownloadNow() },
                    modifier = if (canSubmit) Modifier else Modifier.semantics { disabled() },
                    containerColor = containerColor,
                    contentColor = if (canSubmit) contentColorFor(containerColor) else colors.onSurface.copy(alpha = 0.38f),
                    elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation(),
                ) {
                    Icon(Icons.Default.Download, contentDescription = AppStrings.download_manager_start_now)
                }
            },
        )
    }
}

@Composable
private fun DownloadFormSection(
    title: String,
    icon: ImageVector,
    topPadding: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = topPadding, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        content()
    }
}

@Composable
internal fun DownloadConflictDialog(
    fileName: String,
    allowOverwrite: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (DownloadConflictMode) -> Unit,
) {
    var mode by remember(fileName) { mutableStateOf(DownloadConflictMode.KeepBoth) }
    val modes = if (allowOverwrite) listOf(DownloadConflictMode.KeepBoth, DownloadConflictMode.Overwrite)
        else listOf(DownloadConflictMode.KeepBoth)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.download_manager_resolve_conflict) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                DownloadConflictOptions(modes, mode, enabled = true, onSelect = { mode = it }, showHeading = false)
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(mode) }) { Text(AppStrings.download_manager_resume) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(AppStrings.ui_cancel) }
        },
    )
}

@Composable
private fun DownloadConflictOptions(
    available: List<DownloadConflictMode>,
    selected: DownloadConflictMode,
    enabled: Boolean,
    onSelect: (DownloadConflictMode) -> Unit,
    showHeading: Boolean = true,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (showHeading) {
            Text(
                AppStrings.download_manager_conflict_heading,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (mode in DownloadConflictMode.entries) {
                val label = when (mode) {
                    DownloadConflictMode.KeepBoth -> AppStrings.download_manager_keep_both_action
                    DownloadConflictMode.Ask -> AppStrings.download_manager_conflict_ask
                    DownloadConflictMode.Overwrite -> AppStrings.download_manager_conflict_overwrite
                }
                if (!showHeading && mode == DownloadConflictMode.Ask) continue
                FilterChip(
                    selected = selected == mode,
                    onClick = { onSelect(mode) },
                    enabled = enabled && mode in available,
                    label = { Text(label) },
                    leadingIcon = if (selected == mode) ({
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    }) else null,
                    modifier = Modifier.testTag("downloadConflict${mode.name}"),
                )
            }
        }
        val description = when (selected) {
            DownloadConflictMode.KeepBoth -> AppStrings.download_manager_conflict_keep_help
            DownloadConflictMode.Ask -> AppStrings.download_manager_conflict_ask_help
            DownloadConflictMode.Overwrite -> AppStrings.download_manager_conflict_overwrite_help
        }
        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (DownloadConflictMode.Overwrite !in available) {
            Text(
                AppStrings.download_manager_conflict_overwrite_unavailable,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private class DownloadRequestFieldsState(maximumConnections: Int) {
    var connections by mutableStateOf(DEFAULT_DOWNLOAD_CONNECTIONS.coerceAtMost(maximumConnections))
    var token by mutableStateOf("")
    var cookie by mutableStateOf("")
    var headers by mutableStateOf("")
    private var importedAuthorization = ""

    fun import(options: DownloadRequestOptions) {
        cookie = options.cookie
        token = options.authorization
        importedAuthorization = token
        headers = options.headers.entries.joinToString("\n") { (name, value) -> "$name: $value" }
    }

    fun options(advanced: Boolean): DownloadRequestOptions? = runCatching {
        val credential = token.trim()
        val authorization = if (credential.isNotEmpty() && credential != importedAuthorization && credential.none(Char::isWhitespace)) {
            "Bearer $credential"
        } else credential
        DownloadRequestOptions(
            connections = if (advanced) connections else DEFAULT_DOWNLOAD_CONNECTIONS,
            cookie = cookie.trim(),
            authorization = authorization,
            headers = if (advanced) parseDownloadRequestHeaders(headers) else emptyMap(),
        )
    }.getOrNull()
}

@Composable
private fun DownloadRequestFields(
    state: DownloadRequestFieldsState, advanced: Boolean, maximumConnections: Int, wide: Boolean, enabled: Boolean,
) {
    val tokenLabel = AppStrings.download_manager_token
    val cookieLabel = AppStrings.download_manager_cookie
    val tokenField: @Composable (Modifier) -> Unit = { modifier ->
        PasswordOutlinedTextField(
            value = state.token,
            onValueChange = { state.token = it },
            label = { Text(tokenLabel) },
            modifier = modifier.testTag("downloadToken"),
            supportingText = { Text(AppStrings.download_manager_token_hint) },
            enabled = enabled,
            showDescription = AppStrings.download_manager_show_credential.format(arg0 = tokenLabel),
            hideDescription = AppStrings.download_manager_hide_credential.format(arg0 = tokenLabel),
        )
    }
    val cookieField: @Composable (Modifier) -> Unit = { modifier ->
        PasswordOutlinedTextField(
            value = state.cookie,
            onValueChange = { state.cookie = it },
            label = { Text(cookieLabel) },
            modifier = modifier.testTag("downloadCookie"),
            enabled = enabled,
            showDescription = AppStrings.download_manager_show_credential.format(arg0 = cookieLabel),
            hideDescription = AppStrings.download_manager_hide_credential.format(arg0 = cookieLabel),
        )
    }
    if (advanced) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(AppStrings.download_manager_connections, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(state.connections.toString(), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            }
            if (maximumConnections > 1) {
                val label = AppStrings.download_manager_connections
                Slider(
                    value = state.connections.toFloat(),
                    onValueChange = { state.connections = it.roundToInt() },
                    modifier = Modifier.fillMaxWidth().testTag("downloadConnections")
                        .semantics { contentDescription = label },
                    valueRange = 1f..maximumConnections.toFloat(),
                    steps = maximumConnections - 2,
                    enabled = enabled,
                )
            }
        }
    } else Text(AppStrings.download_manager_request_options_upgrade, style = MaterialTheme.typography.bodySmall)
    if (wide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            tokenField(Modifier.weight(1f))
            cookieField(Modifier.weight(1f))
        }
    } else {
        tokenField(Modifier.fillMaxWidth())
        cookieField(Modifier.fillMaxWidth())
    }
    if (advanced) {
        OutlinedTextField(state.headers, { state.headers = it }, Modifier.fillMaxWidth().testTag("downloadHeaders"),
            label = { Text(AppStrings.download_manager_headers) }, minLines = 2, maxLines = 5, enabled = enabled,
            supportingText = { Text(AppStrings.download_manager_headers_hint) })
    }
}

@Composable
private fun DownloadTargetPicker(
    fileState: FileState,
    manager: UrlDownloadManager,
    onDismiss: () -> Unit,
    onSelected: (CopyDestination) -> Unit,
) {
    val discovery = remember(fileState) { fileState.createDownloadDestinationDiscovery() }
    val loads by discovery.loads.collectAsState()
    val scope = rememberCoroutineScope()
    var browsing by remember { mutableStateOf<CopyDestination?>(null) }
    var error by remember { mutableStateOf(false) }
    var resolving by remember { mutableStateOf(false) }
    DisposableEffect(discovery) { onDispose { discovery.close() } }

    val choice = browsing
    val desk = choice?.let { discovery.destinationDesk(it.directory.endpoint) }
    if (choice != null && desk != null && manager.supportsTarget(desk) && !resolving) {
        PathSelectorDialog(
            deskType = desk,
            openPath = choice.directory.location.path,
            initialDirectory = choice.directory.file,
            featureKey = FileSelectorFeatureKeys.URL_DOWNLOAD_TARGET,
            onDismiss = { browsing = null },
            onConfirm = { directory ->
                if (directory != null) {
                    resolving = true
                    scope.launch {
                        try {
                            error = !tryDownloadAction {
                                onSelected(discovery.resolveWritableDirectory(choice.directory.endpoint, directory))
                            }
                            if (error) browsing = null
                        } finally {
                            resolving = false
                        }
                    }
                }
            },
        )
    } else {
        DownloadTargetPickerDialog(onDismiss) {
            val targetOptionCount = loads.sumOf { load ->
                if (load.loading || load.destinations.isEmpty()) 1 else load.destinations.size
            }
            var targetOptionIndex = 0
            if (error || choice != null && desk == null) item {
                DownloadNotice(AppStrings.download_manager_target_unavailable, error = true)
            }
            if (resolving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            items(loads, key = { it.endpoint.connectionBinding }) { load ->
                val availableDesk = discovery.destinationDesk(load.endpoint)
                val supported = availableDesk != null && manager.supportsTarget(availableDesk)
                if (load.loading || load.destinations.isEmpty()) {
                    DownloadTargetOption(
                        name = load.connectionName,
                        supportingText = AppStrings.download_manager_target_unavailable.takeIf { load.error != null },
                        enabled = !load.loading,
                        onClick = { discovery.retry(load.endpoint) },
                        shape = groupedListItemShape(targetOptionIndex++, targetOptionCount),
                    )
                }
                load.destinations.forEach { target ->
                    val detail = if (!supported) AppStrings.download_manager_unsupported_target
                    else target.unavailableReason ?: target.directory.location.path
                    DownloadTargetOption(
                        name = manager.destinationLabel(target),
                        supportingText = detail,
                        enabled = supported && !resolving,
                        onClick = { browsing = target; error = false },
                        shape = groupedListItemShape(targetOptionIndex++, targetOptionCount),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadTargetPickerDialog(onDismiss: () -> Unit, destinations: LazyListScope.() -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.download_manager_select_target) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
                content = destinations,
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_cancel) } },
    )
}

@Composable
internal fun DownloadTargetOption(
    name: String,
    supportingText: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    shape: Shape = MaterialTheme.shapes.medium,
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = enabled, shape = shape, color = colors.surfaceContainerHigh) {
        ListItem(
            headlineContent = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = supportingText?.takeIf { it.isNotBlank() }?.let { detail ->
                { Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            },
            leadingContent = { Icon(Icons.Default.FolderOpen, contentDescription = null, tint = colors.primary) },
            trailingContent = if (enabled) {
                { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
            } else null,
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun DownloadUpdateLink(
    supportsRequestOptions: Boolean,
    maximumConnections: Int,
    onDismiss: () -> Unit,
    onConfirm: suspend (String, DownloadRequestOptions) -> Boolean,
) {
    var url by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val link = parseStandaloneHttpUrl(url)
    val fields = remember(maximumConnections) { DownloadRequestFieldsState(maximumConnections) }
    val options = fields.options(supportsRequestOptions)
    AlertDialog(
        onDismissRequest = { if (!pending) onDismiss() },
        title = { Text(AppStrings.download_manager_update_source) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text(AppStrings.ui_link_address) },
                    singleLine = true, enabled = !pending)
                DownloadRequestFields(fields, supportsRequestOptions, maximumConnections, wide = false, enabled = !pending)
                if (options == null) DownloadNotice(AppStrings.download_manager_invalid_request_options, error = true)
                if (failure) DownloadNotice(AppStrings.download_manager_operation_failed, error = true)
            }
        },
        confirmButton = {
            TextButton(enabled = link != null && options != null && !pending, onClick = {
                if (link != null && options != null) {
                    pending = true
                    scope.launch {
                        try { failure = !tryDownloadAction { check(onConfirm(link, options)) } }
                        finally { pending = false }
                    }
                }
            }) { Text(AppStrings.ui_save) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !pending) { Text(AppStrings.ui_cancel) } },
    )
}

private fun suggestedFileName(input: String): String {
    val link = parseStandaloneHttpUrl(input) ?: return ""
    val address = Url(link)
    val segment = address.encodedPath.trimEnd('/').substringAfterLast('/')
    return runCatching { sanitizeClipboardDownloadFileName(segment.decodeURLPart()) }.getOrNull()
        ?: sanitizeClipboardDownloadFileName(address.host).orEmpty()
}

private suspend fun tryDownloadAction(action: suspend () -> Unit): Boolean = try {
    action()
    true
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    false
}
