package com.folderspan.ui.screen.device

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.PlatformType
import com.folderspan.clipboard.parseStandaloneHttpUrl
import com.folderspan.clipboard.writeClipboardText
import com.folderspan.data.main.device.DeviceType
import com.folderspan.extensions.formatFileSize
import com.folderspan.openUrl
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.ui.components.combinedClickableWithContextClick
import com.folderspan.ui.state.main.DeviceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

internal fun Modifier.messageMenuTrigger(openMenu: () -> Unit): Modifier =
    combinedClickableWithContextClick(onClick = openMenu, onLongClick = openMenu)
        .semantics { onClick(label = AppStrings.ui_more_actions, action = null) }

@Composable
internal fun TransferTextActions(
    body: String,
    onForward: () -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
    details: String = "",
    openLink: (String) -> Unit = ::openUrl,
    copyText: suspend (String) -> Boolean = ::writeClipboardText,
) {
    val scope = rememberCoroutineScope()
    val link = remember(body) { parseStandaloneHttpUrl(body) }
    var menu by remember(body) { mutableStateOf(false) }
    var expanded by remember(body) { mutableStateOf(false) }
    var clipped by remember(body) { mutableStateOf(false) }
    fun copyBody() {
        menu = false
        scope.launch {
            val copied = try {
                copyText(body)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            onFeedback(if (copied) AppStrings.ui_copied else AppStrings.ui_copy_failed)
        }
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (link != null) {
            IconButton(onClick = {
                try {
                    openLink(link)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    onFeedback(AppStrings.ui_operation_failed)
                }
            }) {
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew, AppStrings.transfer_text_open_link,
                    Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Column(Modifier.weight(1f, fill = false)) {
            Box {
                SelectionContainer {
                    Text(
                        body,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .messageMenuTrigger { menu = true }
                            .padding(start = if (link == null) 16.dp else 0.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (link == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        textDecoration = if (link == null) null else TextDecoration.Underline,
                        maxLines = if (expanded) Int.MAX_VALUE else 8,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow },
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (details.isNotEmpty()) {
                        Text(
                            details, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(AppStrings.device_message_copy) },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                        onClick = ::copyBody,
                    )
                    DropdownMenuItem(
                        text = { Text(AppStrings.transfer_text_forward) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Forward, null) },
                        onClick = { menu = false; onForward() },
                    )
                }
            }
            if (expanded || clipped || shouldCollapseDeviceMessageBody(body)) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) AppStrings.device_message_show_less else AppStrings.device_message_show_more)
                }
            }
        }
    }
}

internal fun SocketDevice.canShareTextOnce(): Boolean =
    PlatformType != DeviceType.JS && transportType == DeviceTransportType.Session

@Composable
internal fun TransferTextDialog(
    onDismiss: () -> Unit,
    onSent: () -> Unit,
    initialText: String = "",
    title: String = AppStrings.transfer_text_send,
) {
    val state = koinInject<DeviceState>()
    val endpoints by state.deviceMessageLiveEndpoints.collectAsState()
    val connected = endpoints.sortedBy { it.connectionId }.distinctBy { it.peerDeviceId }.associateBy { it.peerDeviceId }
    val nearby = state.socketDevices.filter { it.canShareTextOnce() && it.id !in connected }.associateBy { it.id }
    val names = rememberConversationNames(state, connected.keys + nearby.keys)
    TransferTextEditor(
        initialText, title, connected.keys, nearby.keys, names, onDismiss, onSent,
    ) { id, body ->
        val endpoint = connected[id]
        if (endpoint != null) state.sendDeviceMessage(endpoint, body).getOrThrow()
        else state.textShares.send(nearby.getValue(id), body)
    }
}

@Composable
internal fun IncomingTextShareDialog() {
    val requests by koinInject<DeviceState>().textShares.pending.collectAsState()
    val request = requests.firstOrNull() ?: return
    AlertDialog(
        onDismissRequest = { request.respond(false) },
        title = { Text(AppStrings.ui_receive_text_share) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(request.name, style = MaterialTheme.typography.titleMedium)
                Text(request.id, style = MaterialTheme.typography.bodySmall)
                Text(AppStrings.transfer_text_once_prompt.format(size = request.size.toLong().formatFileSize()))
            }
        },
        confirmButton = { Button(onClick = { request.respond(true) }) { Text(AppStrings.ui_receive) } },
        dismissButton = { TextButton(onClick = { request.respond(false) }) { Text(AppStrings.ui_reject) } },
    )
}

@Composable
internal fun TransferRecipient(
    id: String,
    name: String?,
    selected: Boolean,
    enabled: Boolean,
    multiple: Boolean = false,
    status: String? = null,
    onSelect: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.conversationContainer() else Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .then(
                    if (multiple) Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox) { onSelect() }
                    else Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (multiple) Checkbox(checked = selected, enabled = enabled, onCheckedChange = null)
            else RadioButton(selected = selected, enabled = enabled, onClick = null)
            Column(Modifier.weight(1f)) {
                val label = name?.takeIf(String::isNotBlank) ?: id
                Text(label, style = MaterialTheme.typography.titleSmall)
                if (status != null) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (label != id) {
                    Text(
                        id, maxLines = if (selected) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TransferTextEditor(
    initialText: String,
    title: String,
    connected: Set<String>,
    nearby: Set<String>,
    names: Map<String, String>,
    onDismiss: () -> Unit,
    onSent: () -> Unit,
    send: suspend (String, String) -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var sending by remember { mutableStateOf(false) }
    val delivered = remember { mutableStateMapOf<String, Unit>() }
    val failures = remember { mutableStateMapOf<String, String>() }
    val bytes = remember(text) { text.encodeToByteArray().size }
    val scope = rememberCoroutineScope()
    val recipients = connected + nearby
    val selectable = recipients - delivered.keys
    val lost = !recipients.containsAll(selected)
    val error = when {
        lost -> AppStrings.transfer_text_target_lost
        recipients.isEmpty() -> AppStrings.transfer_text_empty
        bytes > DEVICE_MESSAGE_MAX_BODY_BYTES -> AppStrings.device_message_body_too_large
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; failures.clear(); delivered.clear() },
                    enabled = !sending,
                    minLines = 2,
                    shape = MaterialTheme.shapes.medium,
                    maxLines = 6,
                    isError = bytes > DEVICE_MESSAGE_MAX_BODY_BYTES,
                    placeholder = { Text(AppStrings.device_message_input_placeholder) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        error, Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (recipients.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(AppStrings.transfer_text_choose_device, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        if (selectable.size > 1) {
                            TextButton(enabled = !sending, onClick = { selected = toggleAllVisibleDeviceIds(selectable, selected) }) {
                                Text(if (hasAllVisibleDevicesSelected(selectable, selected)) AppStrings.ui_deselect_all else AppStrings.ui_select_all)
                            }
                        }
                    }
                }
                for (id in recipients + selected + delivered.keys) {
                    val status = failures[id] ?: when {
                        id in delivered -> AppStrings.device_message_delivered
                        id !in recipients -> AppStrings.device_message_offline
                        sending && id in selected -> if (id in nearby) AppStrings.ui_waiting_receive else AppStrings.device_message_sending
                        id in nearby -> AppStrings.transfer_text_once
                        else -> AppStrings.ui_connected
                    }
                    TransferRecipient(id, names[id], id in selected, enabled = !sending && id !in delivered,
                        multiple = true, status = status) {
                        selected = if (id in selected) selected - id else selected + id
                        failures.remove(id)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canSendDeviceMessage(text, bytes, selected.isNotEmpty() && !lost, sending),
                onClick = {
                    if (sending || selected.isEmpty() || lost) return@Button
                    val targets = selected
                    val body = text
                    sending = true
                    failures.clear()
                    scope.launch {
                        try {
                            coroutineScope {
                                targets.forEach { id ->
                                    launch {
                                        try {
                                            send(id, body)
                                            delivered[id] = Unit
                                            selected = selected - id
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            failures[id] = if (error is DeviceMessageTransferException && error.deliveryUncertain) {
                                                AppStrings.device_message_unconfirmed
                                            } else if (id in nearby) AppStrings.transfer_text_declined
                                            else deviceMessageFailureText(error)
                                        }
                                    }
                                }
                            }
                            if (selected.isEmpty()) onSent()
                        } finally {
                            sending = false
                        }
                    }
                },
            ) {
                Text(if (sending) AppStrings.device_message_sending else AppStrings.ui_send)
            }
        },
        dismissButton = {
            TextButton(enabled = !sending, onClick = onDismiss) { Text(AppStrings.ui_cancel) }
        },
    )
}
