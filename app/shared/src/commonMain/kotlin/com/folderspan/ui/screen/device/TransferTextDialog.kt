package com.folderspan.ui.screen.device

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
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
import com.folderspan.openUrl
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.ui.components.combinedClickableWithContextClick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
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
internal fun TransferRecipient(
    name: String?,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.conversationContainer() else Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(selected = selected, enabled = enabled, onClick = null)
            Text(name?.takeIf(String::isNotBlank) ?: AppStrings.ui_unknown_device,
                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        }
    }
}
