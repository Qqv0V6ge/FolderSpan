package com.folderspan.ui.screen.device

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.folderspan.clipboard.observePasteAvailability
import com.folderspan.clipboard.readClipboardContent
import com.folderspan.clipboard.readClipboardFileBatch
import com.folderspan.clipboard.writeClipboardText
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.formatPercent
import com.folderspan.service.message.*
import com.folderspan.service.message.DeviceAttachmentStatus.*
import com.folderspan.ui.components.dialog.FileShareSelectFilesDialog
import com.folderspan.ui.components.file.rememberFileThumbnail
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.screen.file.share.FileShareScreen
import com.folderspan.ui.screen.task.TaskResultScreen
import com.folderspan.ui.state.file.ExternalFileResourceLeaseRegistry
import com.folderspan.ui.state.file.FileFilterState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.PreparedExternalFileBatch
import com.folderspan.ui.state.file.rememberConversationFilePicker
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.thumbnail.DefaultFileThumbnailLoader
import com.folderspan.ui.thumbnail.isThumbnailEligible
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import strings.AppStrings

internal fun TextFieldValue.pasteAtSelection(text: String): TextFieldValue {
    val start = selection.min
    return TextFieldValue(this.text.replaceRange(start, selection.max, text), TextRange(start + text.length))
}

@Composable
private fun rememberPasteAvailable(): Boolean {
    val focused = LocalWindowInfo.current.isWindowFocused
    var available by remember(focused) { mutableStateOf(false) }
    DisposableEffect(focused) {
        val stop = if (focused) observePasteAvailability { available = it } else null
        onDispose { stop?.invoke() }
    }
    return available
}

@Composable
internal fun ConversationComposer(
    state: DeviceState,
    endpoint: DeviceMessageEndpointIdentity?,
    attachmentEndpoint: DeviceMessageEndpointIdentity?,
    peerName: String,
    onSent: () -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 232.dp,
    pasteAvailable: Boolean = endpoint != null && rememberPasteAvailable(),
) {
    val scope = rememberCoroutineScope()
    val filters = koinInject<FileFilterState>()
    var draft by remember { mutableStateOf(TextFieldValue()) }
    var choosing by remember(endpoint != null) { mutableStateOf(false) }
    var unsupported by remember(endpoint != null) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val selection = remember { mutableStateListOf<FileSimpleInfo>() }
    val leases = remember { mutableMapOf<String, Set<String>>() }

    fun releaseUnused() {
        val unused = leases.filterValues { paths -> selection.none { it.path in paths } }
        unused.keys.forEach { id -> leases.remove(id); ExternalFileResourceLeaseRegistry.releaseProducer(id) }
    }
    DisposableEffect(Unit) {
        onDispose { leases.keys.forEach(ExternalFileResourceLeaseRegistry::releaseProducer) }
    }

    fun addFiles(items: List<FileSimpleInfo>) {
        val valid = items.filter { !it.isDirectory && it.protocol == FileProtocol.Local && !it.isSymbolicLink }
        val combined = (selection + filters.prepareFileSimpleInfos(valid)).distinctBy { it.path }
        if (items.isEmpty() || valid.size != items.size || combined.size > 256) {
            onFeedback(AppStrings.transfer_attachment_selection)
        } else {
            selection.clear()
            selection.addAll(combined)
        }
        releaseUnused()
    }

    fun prepare(read: suspend () -> PreparedExternalFileBatch, paste: Boolean = false) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val batch = withContext(NonCancellable) { read() }
                batch.lease?.let { leases[it.id] = batch.files.map { f -> f.path }.toSet() }
                when {
                    !isActive -> return@launch
                    batch.skipped.isNotEmpty() -> onFeedback(AppStrings.transfer_attachment_selection)
                    batch.files.isEmpty() && paste -> {
                        val text = readClipboardContent()?.texts?.distinct()?.joinToString("\n")
                        if (text.isNullOrEmpty()) onFeedback(AppStrings.transfer_paste_empty)
                        else draft = draft.pasteAtSelection(text)
                    }
                    attachmentEndpoint == null -> unsupported = true
                    else -> addFiles(batch.files)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFeedback(if (paste) AppStrings.transfer_paste_empty else AppStrings.transfer_attachment_selection)
            } finally {
                releaseUnused()
                busy = false
            }
        }
    }

    val picker = rememberConversationFilePicker { prepare(it) }
    if (choosing) {
        FileShareSelectFilesDialog(
            openPath = PathUtils.getHomePath(),
            title = AppStrings.ui_select_file,
            onDismiss = { choosing = false },
            onConfirm = { choosing = false; addFiles(it.files) },
        )
    }
    if (unsupported) UnsupportedAttachmentDialog { unsupported = false }

    fun send() {
        if (busy || endpoint == null) return
        if (selection.isNotEmpty() && attachmentEndpoint == null) {
            unsupported = true
            return
        }
        // Keep the IME session active and send only what was present at the tap.
        val submittedText = draft.text
        busy = true
        scope.launch {
            try {
                if (selection.isNotEmpty()) {
                    state.conversationTransfers.send(checkNotNull(attachmentEndpoint), selection.toList(), leases.keys.toSet())
                    // Once offered, the transfer owns the sources until the recipient finishes.
                    leases.clear()
                    selection.clear()
                    onSent()
                }
                if (submittedText.isNotBlank()) {
                    state.sendDeviceMessage(endpoint, submittedText).getOrThrow()
                    if (draft.text == submittedText) draft = TextFieldValue()
                    onSent()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onFeedback(deviceMessageFailureText(error))
            } finally {
                busy = false
            }
        }
    }

    DeviceMessageComposer(
        value = draft,
        onValueChange = { draft = it },
        online = endpoint != null,
        sending = busy,
        onAttach = {
            try {
                when {
                    attachmentEndpoint == null -> unsupported = true
                    picker == null -> choosing = true
                    else -> picker()
                }
            } catch (_: Exception) {
                onFeedback(AppStrings.transfer_attachment_selection)
            }
        },
        onPaste = if (pasteAvailable) ({ prepare(::readClipboardFileBatch, paste = true) }) else null,
        onSend = ::send,
        modifier = modifier,
        hasAttachments = selection.isNotEmpty(),
    ) {
        if (selection.isNotEmpty()) {
            val thumbnails = rememberAttachmentThumbnails()
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = previewHeight)
                    .semantics { contentDescription = AppStrings.transfer_send_to.format(arg0 = peerName) },
                contentPadding = PaddingValues(start = 12.dp, top = 10.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (selection.size > 1) item {
                    Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            AppStrings.transfer_selected_files.format(arg0 = selection.size.toString()),
                            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                        )
                        Text(selection.sumOf { it.size }.formatFileSize(), style = MaterialTheme.typography.labelLarge)
                    }
                }
                items(selection, key = { it.path }) { file ->
                    AttachmentPreview(
                        file, thumbnails, large = selection.size == 1 && previewHeight >= 172.dp,
                        enabled = !busy, onRemove = { selection.remove(file); releaseUnused() },
                    )
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp))
        }
    }
}

@Composable
private fun rememberAttachmentThumbnails(): DefaultFileThumbnailLoader {
    val files = koinInject<FileState>()
    val thumbnails = remember(files) { DefaultFileThumbnailLoader(files) }
    DisposableEffect(thumbnails) { onDispose { thumbnails.close() } }
    return thumbnails
}

@Composable
private fun AttachmentPreview(
    file: FileSimpleInfo,
    thumbnails: DefaultFileThumbnailLoader,
    large: Boolean,
    enabled: Boolean,
    onRemove: (() -> Unit)? = null,
) {
    val image = rememberFileThumbnail(file, thumbnails, enabled = true, targetSize = if (large) 192.dp else 48.dp)
    val expanded = large && file.isThumbnailEligible()
    if (expanded) {
        // Keep the remove button in place while the thumbnail decodes.
        Box(Modifier.fillMaxWidth().height(106.dp), contentAlignment = Alignment.Center) {
            if (image == null) {
                AttachmentIcon(file.name, Modifier.size(44.dp))
            } else {
                Image(
                    image, contentDescription = file.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.aspectRatio(image.width.toFloat() / image.height).clip(MaterialTheme.shapes.medium),
                )
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!expanded) {
            if (image == null) {
                AttachmentIcon(file.name, Modifier.size(44.dp))
            } else {
                Image(
                    image, contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.small),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(file.size.formatFileSize(), style = MaterialTheme.typography.bodySmall)
        }
        if (onRemove != null) IconButton(enabled = enabled, onClick = onRemove) {
            Icon(Icons.Default.Close, contentDescription = AppStrings.ui_remove)
        }
    }
}

@Composable
private fun UnsupportedAttachmentDialog(onDismiss: () -> Unit) {
    val navigator = LocalAppNavigator.currentOrThrow
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(AppStrings.transfer_attachment_unsupported) },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = {
            TextButton(onClick = { onDismiss(); navigator.push(FileShareScreen) }) { Text(AppStrings.ui_share) }
        },
    )
}

@Composable
internal fun ForwardAttachmentDialog(
    state: DeviceState,
    forwarded: DeviceAttachment,
    onSent: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val transfers = state.conversationTransfers
    val available by transfers.available.collectAsState()
    val names = rememberConversationNames(state, available.map { it.peerDeviceId })
    val thumbnails = rememberAttachmentThumbnails()
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<String?>(null) }
    val recipient = available.firstOrNull { it.peerDeviceId == target }
    var error by remember { mutableStateOf<String?>(null) }
    var selection by remember(forwarded) { mutableStateOf<FileSimpleInfo?>(null) }
    LaunchedEffect(forwarded) {
        try {
            selection = transfers.localFile(forwarded)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = AppStrings.transfer_attachment_missing
        }
    }
    if (available.isEmpty() && !sending) {
        UnsupportedAttachmentDialog(onDismiss)
        return
    }
    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text(AppStrings.transfer_text_forward) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                error?.let { message ->
                    item { Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) }
                }
                if (sending) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                selection?.let { file ->
                    item { AttachmentPreview(file, thumbnails, large = true, enabled = false) }
                }
                item { Text(AppStrings.transfer_text_choose_device, style = MaterialTheme.typography.labelLarge) }
                if (target != null && recipient == null) item {
                    Text(AppStrings.transfer_text_target_lost, color = MaterialTheme.colorScheme.error)
                }
                items(available.distinctBy { it.peerDeviceId }, key = { it.peerDeviceId }) { candidate ->
                    val id = candidate.peerDeviceId
                    TransferRecipient(id, names[id], target == id, enabled = !sending) { target = id }
                }
            }
        },
        dismissButton = { TextButton(enabled = !sending, onClick = onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = {
            Button(enabled = recipient != null && selection != null && !sending, onClick = {
                val destination = recipient ?: return@Button
                val file = selection ?: return@Button
                sending = true
                scope.launch {
                    try {
                        transfers.send(destination, listOf(file), forwarded = forwarded)
                        onSent(destination.peerDeviceId)
                        onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        error = AppStrings.device_message_send_failed
                    } finally {
                        sending = false
                    }
                }
            }) { Text(AppStrings.ui_send) }
        },
    )
}

internal fun attachmentStatusLabel(status: DeviceAttachmentStatus, outgoing: Boolean) = when (status) {
    Waiting -> if (outgoing) AppStrings.transfer_waiting_peer else AppStrings.transfer_waiting_receive
    Viewed -> AppStrings.transfer_attachment_viewed
    Saving -> AppStrings.transfer_attachment_transferring
    Paused -> AppStrings.ui_paused
    Saved -> if (outgoing) AppStrings.transfer_saved_by_peer else AppStrings.ui_saved
    Failed -> AppStrings.ui_failed
    Cancelled -> AppStrings.transfer_attachment_cancelled
    Rejected -> AppStrings.ui_rejected
    Unconfirmed -> AppStrings.device_message_unconfirmed
}

@Composable
internal fun AttachmentIcon(name: String, modifier: Modifier = Modifier) {
    val type = remember(name) {
        when (name.substringAfterLast('.', "").lowercase()) {
            "png", "jpg", "jpeg", "gif", "heic", "avif", "webp", "bmp", "svg", "tif", "tiff" -> Icons.Default.Image
            "pdf" -> Icons.Default.PictureAsPdf
            "zip", "rar", "7z", "tar", "gz" -> Icons.Default.FolderZip
            "mp3", "flac", "wav", "aac" -> Icons.Default.MusicNote
            "mp4", "mov", "mkv", "webm" -> Icons.Default.Videocam
            else -> Icons.Default.Description
        }
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Icon(type, contentDescription = null, modifier = Modifier.padding(8.dp))
    }
}

@Composable
internal fun ConversationAttachmentCard(
    state: DeviceState,
    message: DeviceStoredMessage,
    item: DeviceAttachment,
    onForward: () -> Unit,
    onFeedback: (String) -> Unit,
    highlighted: Boolean = false,
) {
    val navigator = LocalAppNavigator.currentOrThrow
    val tasks = koinInject<TaskState>()
    val transfers = state.conversationTransfers
    val scope = rememberCoroutineScope()
    val outgoing = message.direction == DeviceMessageDirection.Outgoing
    val peer = message.peerDeviceId
    val available by transfers.available.collectAsState()
    val status = transfers.displayStatus(peer, item, outgoing, available)
    val canReceive = !outgoing && status in setOf(Waiting, Viewed)
    val running = status == Saving || status == Paused
    val task = remember(item.taskKey, tasks.revision) { item.taskKey?.let(tasks::getTask) }
    var busy by remember(message.localId) { mutableStateOf(false) }
    var menu by remember(message.localId) { mutableStateOf(false) }
    fun perform(failure: String = AppStrings.transfer_attachment_missing, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFeedback(failure)
            } finally {
                busy = false
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    ConversationBubble(message, highlighted) {
        Column(Modifier.width(376.dp).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AttachmentIcon(item.name, Modifier.size(48.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SelectionContainer {
                        Text(
                            item.name, Modifier.messageMenuTrigger { menu = true },
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!running) {
                            Text(item.size.formatFileSize(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        val label = attachmentStatusLabel(status, outgoing)
                        val tint = when (status) {
                            Failed -> colors.error
                            Saved, Saving, Waiting -> colors.primary
                            else -> colors.onSurfaceVariant
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        ) {
                            if (status == Saved) Icon(Icons.Default.CheckCircle, null, Modifier.size(14.dp), tint = tint)
                            Text(
                                label, Modifier.semantics {
                                    liveRegion = if (status == Failed) LiveRegionMode.Assertive else LiveRegionMode.Polite
                                }, style = MaterialTheme.typography.labelMedium, color = tint,
                            )
                        }
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Default.MoreVert, AppStrings.ui_more_actions)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(AppStrings.transfer_attachment_copy_name) },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                            enabled = !busy,
                            onClick = {
                                menu = false
                                perform(AppStrings.ui_copy_failed) {
                                    onFeedback(if (writeClipboardText(item.name)) AppStrings.ui_copied else AppStrings.ui_copy_failed)
                                }
                            },
                        )
                    }
                }
            }
            if (running) {
                Spacer(Modifier.height(12.dp))
                val bar = Modifier.fillMaxWidth().semantics { contentDescription = AppStrings.transfer_attachment_progress }
                if (item.size > 0L) {
                    LinearProgressIndicator(
                        progress = { (item.bytesTransferred.toFloat() / item.size).coerceIn(0f, 1f) },
                        modifier = bar,
                    )
                } else LinearProgressIndicator(modifier = bar)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        item.bytesTransferred.formatFileSize() + " / " + item.size.formatFileSize(),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (item.size > 0L) {
                        Text(item.bytesTransferred.formatPercent(item.size), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (!outgoing && status == Saved && transfers.isAppDownload(item)) {
                Text(
                    AppStrings.transfer_attachment_app_download,
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (canReceive || item.localPath != null || task != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (canReceive) {
                        Button(enabled = !busy, onClick = { transfers.save(peer, item) }) {
                            Text(AppStrings.ui_save)
                        }
                        TextButton(enabled = !busy, onClick = {
                            perform { transfers.view(peer, item); navigator.popToRoot() }
                        }) { Text(AppStrings.ui_view) }
                        TextButton(enabled = !busy, onClick = {
                            perform { transfers.reject(peer, item) }
                        }) { Text(AppStrings.ui_reject) }
                    }
                    if (item.localPath != null) {
                        OutlinedButton(enabled = !busy, onClick = {
                            perform { FileUtils.openFile(FileAccessPermission.Allowed, transfers.localFile(item).path) }
                        }) { Text(AppStrings.ui_open) }
                        TextButton(enabled = !busy, onClick = onForward) { Text(AppStrings.transfer_text_forward) }
                    }
                    if (task != null) {
                        TextButton(onClick = { navigator.push(TaskResultScreen(task)) }) { Text(AppStrings.ui_task) }
                    }
                }
            }
        }
    }
}
