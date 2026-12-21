package com.folderspan.ui.screen.device

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.folderspan.clipboard.ClipboardContent
import com.folderspan.clipboard.ClipboardTextOpenBus
import com.folderspan.clipboard.parseStandaloneHttpUrl
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.flow.first
import strings.AppStrings

@Composable
internal fun ExternalTransferText(
    onOpen: (ClipboardContent) -> Unit,
    onDownload: (String) -> Unit,
    onSent: (String) -> Unit,
) {
    var pending by remember { mutableStateOf<ClipboardContent?>(null) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        ClipboardTextOpenBus.events.collect { content ->
            pending = content
            // A second share must not replace the text currently being edited.
            snapshotFlow { pending }.first { it == null }
        }
    }
    val content = pending ?: return
    val text = content.texts.single()
    if (editing) {
        DeviceSendSheet(
            initialText = text,
            onDismiss = { pending = null; editing = false },
            onSent = { pending = null; editing = false; onSent(it) },
        )
    } else {
        ExternalTextChoiceDialog(
            text = text,
            onSend = { if (SettingsUtils.ensureSoftwareConsent()) editing = true },
            onOpen = { pending = null; onOpen(content) },
            onDownload = { link -> pending = null; onDownload(link) },
            onCancel = { pending = null },
        )
    }
}

@Composable
internal fun ExternalTextChoiceDialog(
    text: String,
    onSend: () -> Unit,
    onOpen: () -> Unit,
    onDownload: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val link = remember(text) { parseStandaloneHttpUrl(text) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(AppStrings.transfer_text_external) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(text, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
                if (link != null) {
                    TextButton(onClick = { onDownload(link) }, modifier = Modifier.fillMaxWidth()) {
                        Text(AppStrings.transfer_text_download_link)
                    }
                }
                TextButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
                    Text(AppStrings.transfer_text_continue_open)
                }
            }
        },
        confirmButton = {
            Button(onClick = onSend) { Text(AppStrings.transfer_text_send_original) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(AppStrings.ui_cancel) }
        },
    )
}
