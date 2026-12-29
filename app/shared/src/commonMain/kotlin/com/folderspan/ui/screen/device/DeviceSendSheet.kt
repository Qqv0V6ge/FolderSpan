package com.folderspan.ui.screen.device

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.clipboard.readClipboardContent
import com.folderspan.clipboard.readClipboardFileBatch
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceType
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.getIcon
import com.folderspan.runtime.RuntimeServiceFailures
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.ui.components.dialog.FileShareSelectFilesDialog
import com.folderspan.ui.components.layout.groupedListItemShape
import com.folderspan.ui.screen.file.share.canSelectDeviceShare
import com.folderspan.ui.screen.file.share.submitDeviceShareBatch
import com.folderspan.ui.state.file.*
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.*
import org.koin.compose.koinInject
import strings.AppStrings

@Composable
internal fun DeviceSendSheet(
    onDismiss: () -> Unit,
    onSent: (String) -> Unit,
    target: SocketDevice? = null,
    initialText: String = "",
    initialFiles: List<FileSimpleInfo> = emptyList(),
    title: String = AppStrings.transfer_send_content,
) {
    val state = koinInject<DeviceState>()
    val shares = koinInject<FileShareState>()
    val filters = koinInject<FileFilterState>()
    val endpoints by state.deviceMessageLiveEndpoints.collectAsState()
    val connected = endpoints.sortedBy { it.connectionId }.distinctBy { it.peerDeviceId }.associateBy { it.peerDeviceId }
    val devices = state.socketDevices.sortedByDescending { it.canShareTextOnce() }.distinctBy { it.id }
    val nearby = devices.filter { it.canShareTextOnce() && it.id !in connected }.associateBy { it.id }
    val types = devices.associate { it.id to it.type }
    val names = rememberConversationNames(state, connected.keys + types.keys)
    val serviceFailures by RuntimeServiceFailures.state.collectAsState()
    val initialHidden = target?.let { shares.shareToDevices[it.id]?.first }
        ?: SettingsUtils.easyFileShare.getDeviceHideFile()
    DeviceSendEditor(
        initialText = initialText, title = title, connected = connected.keys, nearby = nearby.keys,
        names = names, types = types, target = target, initialFiles = initialFiles, initialHidden = initialHidden,
        fileTargets = types.keys, fileStatuses = shares.sendFile.toMap(), onCancelShare = state::cancelShare,
        onDismiss = onDismiss, onSent = onSent,
        oneTimeAvailable = SettingsUtils.fileShare.isEnabled() && "file-sharing" !in serviceFailures,
        prepareFiles = filters::prepareFileSimpleInfos,
        shareFiles = { ids, files, hidden, resources ->
            val live = state.socketDevices.filter { it.id in ids && canSelectDeviceShare(shares.sendFile[it.id]) }
            val targets = live.map { it.id }.toSet()
            val independent = initialFiles.isEmpty() || resources.isNotEmpty() || files.any { it !in shares.files }
            submitDeviceShareBatch(
                targets, live, files, hidden, shares,
                temporaryResources = if (independent) resources else null, onShare = state::share,
            )
            targets
        },
    ) { id, body ->
        val endpoint = connected[id]
        if (endpoint != null) state.sendDeviceMessage(endpoint, body).getOrThrow()
        else state.textShares.send(nearby.getValue(id), body)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceSendEditor(
    initialText: String,
    title: String,
    connected: Set<String>,
    nearby: Set<String>,
    names: Map<String, String>,
    onDismiss: () -> Unit,
    onSent: (String) -> Unit,
    oneTimeAvailable: Boolean = true,
    target: SocketDevice? = null,
    initialFiles: List<FileSimpleInfo> = emptyList(),
    initialHidden: Boolean = false,
    types: Map<String, DeviceType> = emptyMap(),
    fileTargets: Set<String> = emptySet(),
    fileStatuses: Map<String, FileShareStatus> = emptyMap(),
    onCancelShare: (String) -> Unit = {},
    prepareFiles: (List<FileSimpleInfo>) -> List<FileSimpleInfo> = { it },
    pasteFiles: suspend () -> PreparedExternalFileBatch = ::readClipboardFileBatch,
    pasteText: suspend () -> String? = { readClipboardContent()?.texts?.joinToString("\n") },
    shareFiles: (Set<String>, List<FileSimpleInfo>, Boolean, Set<String>) -> Set<String> = { _, _, _, _ -> emptySet() },
    send: suspend (String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length))) }
    var files by remember { mutableStateOf(normalizeShareListDropFiles(initialFiles)) }
    var hidden by remember { mutableStateOf(initialHidden) }
    var selecting by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOfNotNull(target?.id)) }
    val sentText = remember { mutableStateMapOf<String, Unit>() }
    val sentFiles = remember { mutableStateMapOf<String, Unit>() }
    val failures = remember { mutableStateMapOf<String, String>() }
    val leases = remember { mutableMapOf<String, Set<String>>() }
    DisposableEffect(Unit) {
        onDispose { leases.keys.forEach(ExternalFileResourceLeaseRegistry::releaseProducer) }
    }

    fun changeText(value: TextFieldValue) {
        if (text.text != value.text) {
            sentText.clear()
            failures.clear()
            feedback = null
        }
        text = value
    }
    fun changeFiles(next: List<FileSimpleInfo>) {
        files = normalizeShareListDropFiles(next)
        if (files.size <= 3) expanded = false
        val paths = files.map { it.path }.toSet()
        leases.filterValues { it.none(paths::contains) }.keys.forEach {
            leases.remove(it)
            ExternalFileResourceLeaseRegistry.releaseProducer(it)
        }
        sentFiles.clear()
        failures.clear()
        feedback = null
    }
    fun paste() {
        if (pasting || sending) return
        pasting = true
        scope.launch {
            try {
                val batch = withContext(NonCancellable) { pasteFiles() }
                val lease = batch.lease
                try {
                    ensureActive()
                    when {
                        batch.files.isNotEmpty() -> {
                            val added = prepareFiles(batch.files)
                            changeFiles(files + added)
                            if (lease != null) leases[lease.id] = added.map { it.path }.toSet()
                            if (batch.skipped.isNotEmpty()) feedback = AppStrings.ui_clipboard_file_paste_partial_arg0_arg1
                                .format(arg0 = added.size.toString(), arg1 = batch.skipped.size.toString())
                        }
                        batch.skipped.isNotEmpty() -> feedback = AppStrings.ui_clipboard_file_paste_all_skipped
                        else -> {
                            val value = pasteText()
                            if (value.isNullOrEmpty()) feedback = AppStrings.transfer_paste_empty
                            else changeText(text.pasteAtSelection(value))
                        }
                    }
                } finally {
                    if (lease != null && lease.id !in leases) ExternalFileResourceLeaseRegistry.releaseProducer(lease.id)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = AppStrings.transfer_paste_failed
            } finally {
                pasting = false
            }
        }
    }

    val busy = sending || pasting
    val hasText = text.text.isNotBlank()
    val hasFiles = files.isNotEmpty()
    val tooLarge = remember(text.text) { text.text.encodeToByteArray().size > DEVICE_MESSAGE_MAX_BODY_BYTES }
    val recipients = connected + nearby + fileTargets
    val visible = (recipients + selected + sentText.keys + sentFiles.keys).sortedByDescending { it == target?.id }
    fun recipientName(id: String) = (names[id] ?: target?.takeIf { it.id == id }?.name)?.takeIf(String::isNotBlank)
    val recipient = selected.singleOrNull()?.let(::recipientName)
    fun done(id: String) = (hasText || hasFiles) && (!hasText || id in sentText) && (!hasFiles || id in sentFiles)
    fun unavailable(id: String): String? = when {
        id !in recipients -> AppStrings.device_message_offline
        !oneTimeAvailable && (id in nearby || hasFiles) -> AppStrings.transfer_text_service_unavailable
        hasText && id !in connected && id !in nearby -> AppStrings.transfer_files_only
        hasFiles && id !in fileTargets -> AppStrings.transfer_choose_file_target
        hasFiles && !canSelectDeviceShare(fileStatuses[id]) -> AppStrings.transfer_file_pending
        else -> null
    }
    val selectable = recipients.filterTo(mutableSetOf()) { !done(it) && unavailable(it) == null }
    val ready = !busy && !tooLarge && (hasText || hasFiles) && selected.isNotEmpty() && selectable.containsAll(selected)
    val error = when {
        tooLarge -> AppStrings.device_message_body_too_large
        !recipients.containsAll(selected) -> AppStrings.transfer_text_target_lost
        recipients.isEmpty() -> AppStrings.transfer_text_empty
        else -> feedback
    }
    fun submit() {
        if (!ready || sending) return
        val targets = selected
        val body = text.text
        val snapshot = files
        sending = true
        failures.clear()
        feedback = null
        scope.launch {
            try {
                if (hasText) coroutineScope {
                    for (id in targets - sentText.keys) launch {
                        try {
                            send(id, body)
                            sentText[id] = Unit
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            failures[id] = when {
                                error is DeviceMessageTransferException && error.deliveryUncertain -> AppStrings.device_message_unconfirmed
                                id in nearby -> AppStrings.transfer_text_declined
                                else -> deviceMessageFailureText(error)
                            }
                        }
                    }
                }
                // Keep the two approvals separate. Never offer files after that recipient declined the text.
                val remaining = targets - failures.keys - sentFiles.keys
                if (snapshot.isNotEmpty() && remaining.isNotEmpty()) {
                    val accepted = shareFiles(remaining, snapshot, hidden, leases.keys.toSet())
                    accepted.forEach { sentFiles[it] = Unit }
                    (remaining - accepted).forEach { failures[it] = AppStrings.transfer_text_target_lost }
                }
                selected = targets.filterNotTo(mutableSetOf(), ::done)
                if (selected.isEmpty()) onSent(when {
                    hasFiles && hasText -> AppStrings.transfer_mixed_submitted
                    hasFiles -> AppStrings.transfer_files_submitted
                    else -> AppStrings.device_message_delivered
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = AppStrings.ui_sending_not_completed_please_try_again
            } finally {
                sending = false
            }
        }
    }

    if (selecting) FileShareSelectFilesDialog(
        openPath = PathUtils.getHomePath(),
        onDismiss = { selecting = false },
        onConfirm = { changeFiles(files + it.files); selecting = false },
    )
    val colors = MaterialTheme.colorScheme
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = { it != SheetValue.Hidden || !sending },
    )
    ModalBottomSheet(
        onDismissRequest = { if (!sending) onDismiss() }, sheetState = sheet,
        sheetMaxWidth = 960.dp, containerColor = colors.surfaceContainerLow, dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            TransferSheetHeader(
                title = if (recipient == null) title else AppStrings.transfer_send_to.format(arg0 = recipient),
                dismissLabel = AppStrings.ui_exit_device_selection,
                onDismiss = onDismiss,
                enabled = !sending,
            )
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false).padding(top = 8.dp)) {
                val widthClass = calculateWindowSizeClass(maxWidth, maxHeight)
                val short = maxHeight < 320.dp
                val wide = visible.isNotEmpty() && (widthClass >= WindowSizeClass.Expanded ||
                    (short && widthClass == WindowSizeClass.Medium))
                fun LazyListScope.contentItems() {
                    item {
                        SendContentField(
                            value = text, onValueChange = ::changeText, busy = busy, compact = short,
                            hasFiles = hasFiles, tooLarge = tooLarge, onPaste = ::paste, onAdd = { selecting = true },
                            onClear = { changeText(TextFieldValue()); changeFiles(emptyList()) }, onSubmit = ::submit,
                        )
                    }
                    if (hasFiles) {
                        item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(AppStrings.transfer_selected_files.format(arg0 = files.size.toString()),
                                    Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                                if (files.size > 3) {
                                    IconButton(onClick = { expanded = !expanded }) {
                                        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            if (expanded) AppStrings.device_message_show_less else AppStrings.device_message_show_more)
                                    }
                                }
                                FilterChip(selected = hidden, onClick = { hidden = !hidden }, enabled = !busy,
                                    label = { Text(AppStrings.ui_hidden_files) },
                                    leadingIcon = if (hidden) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }) else null)
                            }
                        }
                        val shown = if (expanded) files else files.take(3)
                        itemsIndexed(shown, key = { _, file -> "file:" + file.path }) { index, file ->
                            Surface(
                                shape = groupedListItemShape(index, shown.size),
                                color = colors.surfaceContainerLowest,
                            ) {
                                SendFileRow(file, !busy) { changeFiles(files - file) }
                            }
                        }
                    }
                    if (error != null) item {
                        Text(error, Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                            color = colors.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
                fun LazyListScope.targetItems() {
                    if (visible.isNotEmpty()) item {
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                AppStrings.transfer_text_choose_device, Modifier.weight(1f).semantics { heading() },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (selectable.size > 1) TextButton(
                                enabled = !busy,
                                onClick = { selected = toggleAllVisibleDeviceIds(selectable, selected) },
                            ) { Text(if (hasAllVisibleDevicesSelected(selectable, selected)) AppStrings.ui_deselect_all else AppStrings.ui_select_all) }
                        }
                    }
                    if (hasText && hasFiles && selected.any { it in nearby }) {
                        item {
                            Text(
                                AppStrings.transfer_mixed_approval, Modifier.padding(bottom = 8.dp),
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    itemsIndexed(visible, key = { _, id -> "device:" + id }) { index, id ->
                        val blocked = unavailable(id)
                        val status = when {
                            done(id) -> if (hasFiles) AppStrings.transfer_files_submitted else AppStrings.device_message_delivered
                            id in failures -> failures.getValue(id)
                            blocked != null -> blocked
                            sending && id in selected -> if (id in nearby) AppStrings.ui_waiting_receive else AppStrings.ui_sending
                            id in connected -> AppStrings.ui_connected
                            id in nearby -> AppStrings.transfer_quick_once
                            else -> AppStrings.transfer_files_only
                        }
                        SendRecipientRow(
                            shape = groupedListItemShape(index, visible.size),
                            name = recipientName(id),
                            type = types[id], status = status, error = id in failures || (blocked != null && !done(id)),
                            selected = id in selected, enabled = !busy && (id in selectable || id in selected),
                            cancel = if (!busy && fileStatuses[id] == FileShareStatus.WAITING) ({ onCancelShare(id) }) else null,
                        ) {
                            selected = if (id in selected) selected - id else selected + id
                            failures.remove(id)
                        }
                    }
                }
                val spacing = Arrangement.spacedBy(4.dp)
                if (wide) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        LazyColumn(Modifier.weight(1.1f), verticalArrangement = spacing) { contentItems() }
                        LazyColumn(Modifier.weight(1f), verticalArrangement = spacing) { targetItems() }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp),
                        verticalArrangement = spacing,
                    ) { contentItems(); targetItems() }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (selected.size > 1) {
                    Text(
                        AppStrings.transfer_selected_count.format(count = selected.size.toString()),
                        Modifier.weight(1f).padding(start = 4.dp), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                TextButton(onClick = onDismiss, enabled = !sending, shapes = ButtonDefaults.shapes()) {
                    Text(AppStrings.ui_cancel)
                }
                Button(
                    onClick = ::submit,
                    enabled = ready,
                    modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 48.dp),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (sending) AppStrings.device_message_sending else AppStrings.ui_send)
                }
            }
        }
    }
}

@Composable
private fun SendContentField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    busy: Boolean,
    compact: Boolean,
    hasFiles: Boolean,
    tooLarge: Boolean,
    onPaste: () -> Unit,
    onAdd: () -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLowest) {
        Column {
            TextField(
                value, { if (!busy) onValueChange(it) },
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent {
                    if (!it.isCtrlPressed && !it.isMetaPressed) return@onPreviewKeyEvent false
                    val action = when (it.key) {
                        Key.Enter -> onSubmit
                        Key.V -> onPaste
                        else -> return@onPreviewKeyEvent false
                    }
                    if (it.type == KeyEventType.KeyDown && !busy) action()
                    true
                },
                minLines = if (compact) 1 else 3, maxLines = if (compact) 2 else 5, isError = tooLarge,
                placeholder = { Text(AppStrings.transfer_quick_hint, style = MaterialTheme.typography.bodyMedium) },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    errorIndicatorColor = Color.Transparent, errorContainerColor = Color.Transparent,
                ),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onAdd, enabled = !busy) {
                    Icon(Icons.Default.AttachFile, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(AppStrings.ui_file)
                }
                TextButton(onClick = onPaste, enabled = !busy) {
                    Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(AppStrings.ui_paste)
                }
                TextButton(onClick = onClear, enabled = !busy && (value.text.isNotEmpty() || hasFiles)) {
                    Icon(Icons.Default.Clear, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(AppStrings.ui_clear)
                }
            }
        }
    }
}

@Composable
private fun SendFileRow(file: FileSimpleInfo, enabled: Boolean, remove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(if (file.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
            null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (!file.isDirectory) Text(file.size.formatFileSize(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = remove, enabled = enabled) { Icon(Icons.Default.Close, AppStrings.ui_remove) }
    }
}

@Composable
private fun SendRecipientRow(
    shape: Shape,
    name: String?,
    type: DeviceType?,
    status: String,
    error: Boolean,
    selected: Boolean,
    enabled: Boolean,
    cancel: (() -> Unit)?,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = shape,
        color = if (selected) colors.conversationContainer() else colors.surfaceContainerLowest,
        contentColor = colors.onSurface,
    ) {
        Row(
            Modifier.fillMaxWidth().toggleable(selected, enabled = enabled, role = Role.Checkbox) { onSelect() }
                .padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(type?.getIcon() ?: Icons.Default.Devices, null,
                tint = if (selected) colors.primary else colors.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(start = 16.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name?.takeIf(String::isNotBlank) ?: AppStrings.ui_unknown_device,
                    style = if (selected) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    status, style = MaterialTheme.typography.bodyMedium,
                    color = if (error) colors.error else colors.onSurfaceVariant,
                    modifier = if (error) Modifier.semantics { liveRegion = LiveRegionMode.Assertive } else Modifier,
                )
            }
            if (cancel != null) IconButton(onClick = cancel) { Icon(Icons.Default.Close, AppStrings.ui_cancel_connection) }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
            }
        }
    }
}
