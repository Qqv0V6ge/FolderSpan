package com.folderspan.ui.screen.device

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import strings.AppStrings

// Dynamic color may invert the container tone. The message also contains status and action colors.
internal fun ColorScheme.conversationContainer(): Color {
    val background = secondaryContainer.luminance()
    fun readable(foreground: Color): Boolean {
        val value = foreground.luminance()
        return (maxOf(background, value) + 0.05f) / (minOf(background, value) + 0.05f) >= 4.5f
    }
    return if (readable(onSurface) && readable(onSurfaceVariant) && readable(primary) && readable(error)) {
        secondaryContainer
    } else {
        primary.copy(alpha = 0.16f).compositeOver(surfaceContainerLowest)
    }
}

@Composable
internal fun TransferSheetHeader(
    title: String,
    dismissLabel: String,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onDismiss, enabled = enabled, shapes = IconButtonDefaults.shapes()) {
            Icon(Icons.Default.Close, dismissLabel)
        }
    }
}

@Composable
internal fun ConversationDeviceIcon(icon: ImageVector, online: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = if (online) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (online) colors.onSecondaryContainer else colors.onSurfaceVariant,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.padding(8.dp))
    }
}

@Composable
internal fun ConversationPresence(online: Boolean) {
    val tint = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            if (online) Icons.Default.Circle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null, modifier = Modifier.size(10.dp), tint = tint,
        )
        Text(
            if (online) AppStrings.device_message_online else AppStrings.device_message_offline,
            color = tint, style = MaterialTheme.typography.labelMedium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationHeader(
    name: String,
    icon: ImageVector,
    online: Boolean,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onLatest: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ConversationDeviceIcon(icon, online)
                Column(Modifier.weight(1f)) {
                    Text(
                        name, modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    ConversationPresence(online)
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = AppStrings.ui_return)
            }
        },
        actions = {
            if (onLatest != null) {
                IconButton(onClick = onLatest) { Icon(Icons.Default.ArrowDownward, AppStrings.transfer_latest) }
            }
            IconButton(onClick = onSearch) { Icon(Icons.Default.Search, AppStrings.transfer_search) }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Default.MoreVert, AppStrings.ui_more_options) }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(
                        text = { Text(AppStrings.device_message_delete_conversation) },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, null) },
                        onClick = { more = false; confirming = true },
                    )
                }
            }
        },
    )
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(AppStrings.device_message_delete_confirm_title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(AppStrings.device_message_delete_confirm_body)
                }
            },
            confirmButton = {
                TextButton(onClick = { confirming = false; onDelete() }) {
                    Text(AppStrings.ui_delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(AppStrings.ui_cancel) } },
        )
    }
}

@Composable
internal fun DeviceMessageComposer(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    online: Boolean,
    sending: Boolean,
    onAttach: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    onPaste: (() -> Unit)? = null,
    hasAttachments: Boolean = false,
    preview: @Composable () -> Unit = {},
) {
    if (!online) return
    val bytes = remember(value.text) { value.text.encodeToByteArray().size }
    val tooLarge = bytes > DEVICE_MESSAGE_MAX_BODY_BYTES
    val canSend = if (hasAttachments) !sending && !tooLarge
        else canSendDeviceMessage(value.text, bytes, online, sending)
    val colors = MaterialTheme.colorScheme
    Surface(modifier = modifier, color = colors.surfaceContainerLowest, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(horizontal = 4.dp)) {
            preview()
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(enabled = !sending, onClick = onAttach) {
                    Icon(Icons.Default.AttachFile, AppStrings.transfer_attachment, tint = if (!sending) {
                        colors.primary
                    } else LocalContentColor.current)
                }
                TextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                        if (!event.isCtrlPressed && !event.isMetaPressed) return@onPreviewKeyEvent false
                        when {
                            event.key == Key.Enter -> {
                                if (event.type == KeyEventType.KeyDown && canSend) onSend()
                                true
                            }
                            event.key == Key.V && onPaste != null -> {
                                if (event.type == KeyEventType.KeyDown && !sending) onPaste()
                                true
                            }
                            else -> false
                        }
                    },
                    maxLines = 4,
                    isError = tooLarge,
                    placeholder = { Text(AppStrings.device_message_input_placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent, errorContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent,
                    ),
                )
                if (onPaste != null) {
                    IconButton(onClick = onPaste, enabled = !sending) {
                        Icon(Icons.Default.ContentPaste, AppStrings.ui_paste)
                    }
                }
                FilledIconButton(onClick = onSend, enabled = canSend, shapes = IconButtonDefaults.shapes()) {
                    if (sending) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp).semantics {
                                contentDescription = AppStrings.device_message_sending
                                liveRegion = LiveRegionMode.Polite
                            }, strokeWidth = 2.dp,
                        )
                    } else Icon(Icons.AutoMirrored.Filled.Send, AppStrings.ui_send)
                }
            }
            val hint = when {
                tooLarge -> AppStrings.device_message_body_too_large
                sending && bytes > 64 * 1024 -> AppStrings.device_message_long_transfer
                else -> null
            }
            if (hint != null) {
                Text(
                    text = hint,
                    modifier = Modifier.align(Alignment.End).padding(start = 16.dp, end = 20.dp, bottom = 8.dp)
                        .semantics { if (tooLarge) liveRegion = LiveRegionMode.Assertive },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (tooLarge) colors.error else colors.onSurfaceVariant,
                )
            }
        }
    }
}
