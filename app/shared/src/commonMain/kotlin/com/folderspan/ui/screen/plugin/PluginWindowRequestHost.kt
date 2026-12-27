package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.folderspan.clipboard.readClipboardContent
import com.folderspan.clipboard.writeClipboardText
import com.folderspan.plugin.PluginSystemExchange
import com.folderspan.plugin.PluginWindowRequest
import com.folderspan.plugin.PluginWindowRequests
import com.folderspan.service.mcp.file.FileConflictPolicy
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import strings.AppStrings

private object SystemExchange : PluginSystemExchange {
    override val textSupported get() = PluginSystemShare.textSupported
    override val fileSupported get() = PluginSystemShare.fileSupported
    override suspend fun readText() = readClipboardContent()?.takeIf { it.filePaths.isEmpty() }?.texts?.firstOrNull()
    override suspend fun writeText(text: String) = writeClipboardText(text)
    override suspend fun shareText(text: String) = PluginSystemShare.shareText(text)
    override suspend fun shareFile(name: String, bytes: ByteArray) = PluginSystemShare.shareFile(name, bytes)
}

@Composable
internal fun PluginWindowRequestHost(controller: PluginWindowRequests, hostId: String) {
    val requests by controller.requests.collectAsState()
    SideEffect { controller.attach(hostId, SystemExchange) }
    requests[hostId]?.let { request ->
        key(request) {
            PluginWindowRequestDialog(request, currentPluginLanguage())
        }
    }
}

@Composable
internal fun PluginWindowRequestDialog(request: PluginWindowRequest, language: String) {
    val scope = rememberCoroutineScope()
    var answer by remember(request) { mutableStateOf(request.initialValue) }
    var selected by remember(request) { mutableStateOf<Int?>(null) }
    var submitting by remember(request) { mutableStateOf(false) }
    val label = when (request.method) {
        "clipboard.readText" -> AppStrings.plugin_perm_clipboard_read
        "clipboard.writeText" -> AppStrings.plugin_perm_clipboard_write
        "share.file", "share.text" -> AppStrings.ui_share
        "tasks.create" -> when {
            request.computation != null -> AppStrings.plugin_compute_start
            request.transfer?.move == true -> AppStrings.ui_move
            else -> AppStrings.ui_copy
        }
        "tasks.resume" -> AppStrings.plugin_transfer_resume
        "tasks.retry" -> AppStrings.plugin_transfer_retry
        "fs.batch.execute" -> AppStrings.plugin_plan_confirm
        else -> AppStrings.plugin_window_dialog
    }
    val explanation = when (request.method) {
        "clipboard.readText" -> AppStrings.plugin_window_clipboard_read
        "clipboard.writeText" -> AppStrings.plugin_window_clipboard_write
        "share.text" -> AppStrings.plugin_window_share_text
        "share.file" -> AppStrings.plugin_window_share_file
        "fs.batch.execute" -> AppStrings.plugin_plan_keep
        "tasks.create", "tasks.resume", "tasks.retry" -> when (request.computation?.background) {
            true -> AppStrings.plugin_compute_independent
            false -> AppStrings.plugin_compute_attached
            null -> AppStrings.plugin_transfer_after_close
        }
        else -> request.title
    }
    val plugin = request.plugin
    AlertDialog(
        onDismissRequest = { if (!submitting) request.dismiss() },
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(plugin.i18n.name(plugin.manifest, language), maxLines = 2, style = MaterialTheme.typography.titleSmall)
                Text(plugin.manifest.id, style = MaterialTheme.typography.labelSmall)
                Text(explanation, style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (request.message.isNotEmpty()) Text(request.message)
                    request.batch?.forEachIndexed { index, item ->
                        val operation = when (item.operation) {
                            "copy" -> AppStrings.ui_copy
                            "move" -> AppStrings.ui_move
                            "createFile" -> AppStrings.ui_create_file
                            else -> AppStrings.plugin_plan_new_directory
                        }
                        Text("${index + 1}. $operation", style = MaterialTheme.typography.titleSmall)
                        item.source?.let { Text(it) }
                        Text(item.destination)
                        if (item.operation == "move" && !item.skipped)
                            Text(AppStrings.plugin_transfer_delete_source, color = MaterialTheme.colorScheme.error)
                        Text(when {
                            item.skipped -> AppStrings.plugin_plan_skipped
                            item.skipConflict -> AppStrings.plugin_transfer_skip
                            else -> AppStrings.plugin_transfer_fail
                        }, style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                    }
                    request.computation?.let { work ->
                        Text(work.title, style = MaterialTheme.typography.titleSmall)
                        Text(AppStrings.plugin_compute_checkpoint + " · " + work.index)
                    }
                    request.transfer?.let { transfer ->
                        if (request.method != "tasks.create") Text(if (transfer.move) AppStrings.ui_move else AppStrings.ui_copy)
                        if (transfer.move) Text(AppStrings.plugin_transfer_delete_source, color = MaterialTheme.colorScheme.error)
                        Text(AppStrings.plugin_transfer_destination, style = MaterialTheme.typography.titleSmall)
                        Text(transfer.directory)
                        Text(when (transfer.conflict) {
                            FileConflictPolicy.Error -> AppStrings.plugin_transfer_fail
                            FileConflictPolicy.Skip -> AppStrings.plugin_transfer_skip
                            FileConflictPolicy.Rename -> AppStrings.plugin_transfer_rename
                            FileConflictPolicy.Overwrite -> AppStrings.plugin_transfer_replace
                        }, color = if (transfer.conflict == FileConflictPolicy.Overwrite) MaterialTheme.colorScheme.error else LocalContentColor.current)
                        Text(AppStrings.plugin_transfer_sources + " (" + transfer.sources.size + ")", style = MaterialTheme.typography.titleSmall)
                        transfer.sources.forEach { Text(it) }
                    }
                    request.fileName?.let {
                        Text(it, style = MaterialTheme.typography.titleSmall)
                        Text("${request.fileSize} B")
                    }
                    if (request.method == "ui.prompt") {
                        OutlinedTextField(
                            value = answer,
                            onValueChange = { if ('\u0000' !in it && it.encodeToByteArray().size <= 4096) answer = it },
                            label = { Text(AppStrings.plugin_window_input) },
                            maxLines = 5,
                            enabled = !submitting,
                        )
                    }
                    if (request.items.isNotEmpty()) Column(Modifier.selectableGroup()) {
                        request.items.forEachIndexed { index, item ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .selectable(selected == index, enabled = !submitting, role = Role.RadioButton,
                                        onClick = { selected = index }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected == index, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(item)
                            }
                        }
                    }
                }
                if (submitting) Text(AppStrings.plugin_window_responding)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !submitting && (request.items.isEmpty() || selected != null),
                onClick = {
                    submitting = true
                    // Web sharing requires the original synchronous browser activation.
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { request.approve(answer, selected) }
                },
            ) { Text(AppStrings.ui_confirm) }
        },
        dismissButton = {
            TextButton(enabled = !submitting, onClick = request::dismiss) { Text(AppStrings.ui_cancel) }
        },
    )
}
