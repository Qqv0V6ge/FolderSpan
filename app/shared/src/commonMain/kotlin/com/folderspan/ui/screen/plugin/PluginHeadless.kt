package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.clipboard.writeClipboardText
import com.folderspan.service.webui.WebUiAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import strings.AppStrings
import kotlin.time.Clock

@Composable
internal fun rememberPluginHeadlessEntry(): (() -> Unit)? {
    val generation = WebUiAttachment.sessionGeneration
    val target = WebUiAttachment.target ?: return null
    if (!WebUiAttachment.isAttached || !WebUiAttachment.hasSession || !WebUiAttachment.connected ||
        WebUiAttachment.stale || WebUiAttachment.sessionToken.isBlank()) return null
    val client = remember(generation, target) {
        PluginHeadlessClient(current = {
            WebUiAttachment.isAttached && WebUiAttachment.hasSession && WebUiAttachment.connected &&
                !WebUiAttachment.stale && WebUiAttachment.sessionGeneration == generation &&
                WebUiAttachment.target === target && WebUiAttachment.sessionToken.isNotBlank()
        })
    }
    var host by remember(client) { mutableStateOf<PluginHeadlessHost?>(null) }
    var open by remember(client) { mutableStateOf(false) }
    LaunchedEffect(client) { host = client.probe() }
    val current = host ?: return null
    if (open) key(client) { PluginHeadlessDialog(current, client) { open = false } }
    return { open = true }
}

private data class Draft(
    val path: String = "", val plugin: String = "", val command: String = "", val payload: String = "{}",
    val read: Boolean = false, val write: Boolean = false, val directory: String = "", val hosts: String = "",
    val trigger: String = "manual", val at: String = "", val fileName: String = "", val validity: String = "3600",
) {
    fun request(host: PluginHeadlessHost): PluginHeadlessRequest {
        fun absolute(path: String) = path.startsWith('/') || Regex("^[A-Za-z]:[/\\\\]").containsMatchIn(path)
        require(absolute(path) && plugin.isNotBlank() && command.isNotBlank()) { AppStrings.plugin_headless_invalid_package }
        val body = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull()
        require(body != null && pluginHeadlessPayloadAllowed(body) && body.toString().encodeToByteArray().size <= host.resources.maxPayloadBytes) {
            AppStrings.plugin_headless_invalid_payload
        }
        val seconds = validity.toIntOrNull()
        require(seconds != null && seconds in 60..86400) { AppStrings.plugin_headless_invalid_validity }
        require(!read && !write || absolute(directory)) { AppStrings.plugin_headless_invalid_directory }
        val timestamp = if (trigger == "timer") at.toLongOrNull() else null
        if (trigger == "timer") {
            val now = Clock.System.now().epochSeconds
            require(timestamp != null && timestamp > now && timestamp < now + seconds) { AppStrings.plugin_headless_invalid_time }
        }
        if (trigger == "file.created") require(read && fileName.isNotBlank() && fileName !in setOf(".", "..") &&
            fileName.none { it == '/' || it == '\\' }) { AppStrings.plugin_headless_invalid_file }
        return PluginHeadlessRequest(
            host.hostId, path, plugin.trim(), command.trim(), body, read, write,
            hosts.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(), trigger, seconds,
            directory.takeIf { read || write }, timestamp, fileName.takeIf { trigger == "file.created" },
        )
    }
}

private enum class Page { History, Edit, Review, Control, Proof }

@Composable
private fun PluginHeadlessDialog(host: PluginHeadlessHost, client: PluginHeadlessClient, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    DisposableEffect(client) { onDispose { client.discardPreview() } }
    var page by remember { mutableStateOf(Page.History) }
    var draft by remember { mutableStateOf(Draft()) }
    var plan by remember { mutableStateOf<PluginHeadlessPlan?>(null) }
    var runs by remember { mutableStateOf(emptyList<PluginHeadlessRun>()) }
    var action by remember { mutableStateOf(PluginHeadlessAction.Stop) }
    var selected by remember { mutableStateOf<PluginHeadlessRun?>(null) }
    var proof by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var needsRecheck by remember { mutableStateOf(false) }
    var online by remember { mutableStateOf(host.onlineAvailable) }
    var shown by remember { mutableStateOf(10) }
    val scroll = rememberScrollState()
    LaunchedEffect(page, error, message) { scroll.scrollTo(0) }

    fun show(next: Page) {
        page = next
        message = null
        error = null
        if (next != Page.Review) plan = null
        if (next != Page.Proof) proof = ""
    }
    fun work(failure: String, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        error = null
        scope.launch {
            try { operation() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error = failure }
            finally { busy = false }
        }
    }
    fun refresh() = work(AppStrings.plugin_headless_logs_error) {
        runs = client.logs()
        needsRecheck = false
    }
    fun mutate(operation: suspend () -> String) {
        show(Page.History)
        needsRecheck = true
        runs = emptyList()
        work(AppStrings.plugin_headless_unknown) {
            message = operation()
            runs = client.logs()
            needsRecheck = false
        }
    }
    LaunchedEffect(client) { refresh() }
    AlertDialog(
        modifier = Modifier.testTag("plugin-headless-dialog"),
        onDismissRequest = close,
        title = { Text(AppStrings.plugin_headless_title) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
                message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                Detail(AppStrings.plugin_headless_host, host.hostId)
                when (page) {
                    Page.History -> {
                        Text(AppStrings.plugin_headless_boundary)
                        Detail(AppStrings.plugin_headless_fingerprint, host.evidenceKeySha256)
                        TextButton(enabled = !busy, onClick = {
                            work(AppStrings.ui_copy_failed) {
                                check(writeClipboardText(host.evidenceKeySha256))
                                message = AppStrings.ui_copied
                            }
                        }) { Text(AppStrings.plugin_headless_copy_fingerprint) }
                        Button(onClick = { show(Page.Edit) }, enabled = !busy && !needsRecheck,
                            modifier = Modifier.fillMaxWidth().testTag("plugin-headless-new")) {
                            Text(AppStrings.plugin_headless_new)
                        }
                        OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(AppStrings.plugin_headless_recheck)
                        }
                        if (runs.isEmpty() && !busy && error == null) Text(AppStrings.plugin_headless_empty)
                        runs.take(shown).forEach { run ->
                            key(run.runId) {
                                RunRow(run, !busy && !needsRecheck, onControl = {
                                    action = it
                                    selected = run
                                    show(Page.Control)
                                }, onProof = {
                                    work(AppStrings.plugin_headless_proof_error) {
                                        proof = client.evidence(run)
                                        show(Page.Proof)
                                    }
                                })
                            }
                        }
                        if (shown < runs.size) TextButton(onClick = { shown += 10 }) {
                            Text(AppStrings.plugin_headless_more)
                        }
                        if (online) TextButton(onClick = {
                            action = PluginHeadlessAction.Logout
                            selected = null
                            show(Page.Control)
                        }, enabled = !busy) { Text(AppStrings.plugin_headless_logout) }
                    }
                    Page.Edit -> {
                        Limits(host.resources)
                        RequestForm(draft, !busy) { draft = it }
                        Button(enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("plugin-headless-preview"),
                            onClick = {
                                val request = try { draft.request(host) } catch (failure: IllegalArgumentException) {
                                    error = failure.message
                                    return@Button
                                }
                                work(AppStrings.plugin_headless_preview_error) {
                                    plan = client.preview(request)
                                    show(Page.Review)
                                }
                            }) { Text(AppStrings.plugin_headless_preview) }
                    }
                    Page.Review -> plan?.let { review ->
                        Text(AppStrings.plugin_headless_review)
                        Detail(AppStrings.plugin_headless_plugin, review.pluginId + " · " + review.version)
                        Detail(AppStrings.plugin_headless_command, review.commandId)
                        Detail(AppStrings.plugin_headless_licensing, review.licensingMode)
                        Detail(AppStrings.plugin_headless_signer, review.signerFingerprint)
                        Detail(AppStrings.plugin_headless_digest, review.packageDigest)
                        Detail(AppStrings.plugin_headless_path, draft.path)
                        Detail(AppStrings.plugin_headless_trigger, triggerLabel(draft.trigger))
                        if (draft.trigger == "timer") Detail(AppStrings.plugin_headless_time, draft.at)
                        if (draft.trigger == "file.created") Detail(AppStrings.plugin_headless_file, draft.fileName)
                        if (draft.read || draft.write) {
                            Detail(AppStrings.plugin_headless_directory, draft.directory)
                            Text(listOfNotNull(AppStrings.plugin_headless_read.takeIf { draft.read },
                                AppStrings.plugin_headless_write.takeIf { draft.write }).joinToString(" · "))
                        }
                        Detail(AppStrings.plugin_headless_scope, review.scope.toString())
                        Limits(review.limits)
                        Detail(AppStrings.plugin_headless_plan, review.planId + "\n" + review.planDigest)
                        Detail(AppStrings.plugin_headless_expires, review.expiresAt.toString())
                        review.authorizedUntil?.let { Detail(AppStrings.plugin_headless_authorized_until, it.toString()) }
                        Button(enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("plugin-headless-confirm"),
                            onClick = {
                                mutate {
                                    val runId = client.confirm(review)
                                    draft = Draft()
                                    AppStrings.plugin_headless_submitted.format(arg0 = runId)
                                }
                            }) { Text(AppStrings.plugin_headless_confirm) }
                    }
                    Page.Control -> {
                        Text(action.description())
                        selected?.let { Detail(it.pluginId + " · " + it.commandId, it.runId) }
                        Button(enabled = !busy, onClick = {
                            mutate {
                                client.control(action, selected?.runId)
                                if (action == PluginHeadlessAction.Logout) online = false
                                AppStrings.plugin_headless_updated
                            }
                        }) { Text(action.label()) }
                    }
                    Page.Proof -> {
                        Text(AppStrings.plugin_headless_proof_help)
                        Detail(AppStrings.plugin_headless_fingerprint, host.evidenceKeySha256)
                        Button(enabled = !busy, onClick = {
                            work(AppStrings.ui_copy_failed) {
                                check(writeClipboardText(proof))
                                message = AppStrings.ui_copied
                            }
                        }) { Text(AppStrings.plugin_headless_copy_proof) }
                        SelectionContainer { Text(proof, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(AppStrings.ui_close) } },
        dismissButton = {
            if (page != Page.History) TextButton(enabled = !busy, onClick = {
                client.discardPreview()
                show(if (page == Page.Review) Page.Edit else Page.History)
            }) { Text(AppStrings.plugin_back) }
        },
    )
}

@Composable
private fun Detail(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Limits(limits: PluginHeadlessLimits) {
    Text(AppStrings.plugin_headless_limits.format(arg0 = limits.maxRuntimeSeconds.toString(),
        arg1 = limits.maxPayloadBytes.toString(), arg2 = limits.maxConcurrent.toString()))
    if (limits.maxQueue != null && limits.maxMemoryBytes != null && limits.maxCalls != null && limits.maxIoBytes != null)
        Text(AppStrings.plugin_headless_resources.format(arg0 = limits.maxQueue.toString(), arg1 = limits.maxMemoryBytes.toString(),
            arg2 = limits.maxCalls.toString(), arg3 = limits.maxIoBytes.toString()))
}

@Composable
private fun RequestForm(value: Draft, enabled: Boolean, onChange: (Draft) -> Unit) {
    @Composable
    fun field(label: String, text: String, lines: Int = 1, update: (String) -> Draft) {
        OutlinedTextField(value = text, enabled = enabled, modifier = Modifier.fillMaxWidth(),
            onValueChange = { onChange(update(it)) }, label = { Text(label) }, singleLine = lines == 1, maxLines = lines)
    }
    field(AppStrings.plugin_headless_path, value.path) { value.copy(path = it) }
    field(AppStrings.plugin_headless_plugin, value.plugin) { value.copy(plugin = it) }
    field(AppStrings.plugin_headless_command, value.command) { value.copy(command = it) }
    field(AppStrings.plugin_headless_payload, value.payload, 5) { value.copy(payload = it) }
    Text(AppStrings.plugin_headless_authority)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(enabled = enabled, selected = value.read, onClick = { onChange(value.copy(read = !value.read)) },
            label = { Text(AppStrings.plugin_headless_read) })
        FilterChip(enabled = enabled, selected = value.write, onClick = { onChange(value.copy(write = !value.write)) },
            label = { Text(AppStrings.plugin_headless_write) })
    }
    if (value.read || value.write) field(AppStrings.plugin_headless_directory, value.directory) { value.copy(directory = it) }
    field(AppStrings.plugin_headless_hosts, value.hosts) { value.copy(hosts = it) }
    field(AppStrings.plugin_headless_validity, value.validity) { value.copy(validity = it) }
    Text(AppStrings.plugin_headless_trigger)
    listOf("manual","timer","file.created").forEach { trigger ->
        FilterChip(enabled = enabled, selected = value.trigger == trigger, onClick = { onChange(value.copy(trigger = trigger)) },
            label = { Text(triggerLabel(trigger)) })
    }
    if (value.trigger == "timer") field(AppStrings.plugin_headless_time, value.at) { value.copy(at = it) }
    if (value.trigger == "file.created") field(AppStrings.plugin_headless_file, value.fileName) { value.copy(fileName = it) }
}

@Composable
private fun RunRow(run: PluginHeadlessRun, enabled: Boolean, onControl: (PluginHeadlessAction) -> Unit, onProof: () -> Unit) {
    HorizontalDivider()
    Detail(run.pluginId + " · " + run.commandId, run.runId)
    Text(triggerLabel(run.trigger) + " · " + statusLabel(run.status) + " · " + (run.progress * 100).toInt() + "%")
    if (run.hasCheckpoint) Text(AppStrings.plugin_headless_checkpoint)
    Detail(AppStrings.plugin_headless_updated_at, run.updatedAt.toString())
    Detail(AppStrings.plugin_headless_digest, run.packageDigest)
    run.resultDigest?.let { Detail(AppStrings.plugin_headless_result, it) }
    run.reason?.let { Detail(AppStrings.plugin_headless_reason, it) }
    if (run.headlessCompleted && run.status == "completed") {
        OutlinedButton(onClick = onProof, enabled = enabled) { Text(AppStrings.plugin_headless_proof) }
    }
    if (run.status in setOf("scheduled","queued","running","stopped","disabled","needs_recheck")) {
        if (run.status in setOf("scheduled","queued","running")) TextButton(enabled = enabled,
            onClick = { onControl(PluginHeadlessAction.Stop) }) { Text(AppStrings.plugin_headless_stop) }
        if (run.status != "disabled") TextButton(enabled = enabled,
            onClick = { onControl(PluginHeadlessAction.Disable) }) { Text(AppStrings.plugin_headless_disable) }
        TextButton(enabled = enabled, onClick = { onControl(PluginHeadlessAction.Revoke) }) { Text(AppStrings.plugin_headless_revoke) }
    }
}

private fun PluginHeadlessAction.label() = when (this) {
    PluginHeadlessAction.Stop -> AppStrings.plugin_headless_stop
    PluginHeadlessAction.Disable -> AppStrings.plugin_headless_disable
    PluginHeadlessAction.Revoke -> AppStrings.plugin_headless_revoke
    PluginHeadlessAction.Logout -> AppStrings.plugin_headless_logout
}
private fun PluginHeadlessAction.description() = when (this) {
    PluginHeadlessAction.Stop -> AppStrings.plugin_headless_stop_help
    PluginHeadlessAction.Disable -> AppStrings.plugin_headless_disable_help
    PluginHeadlessAction.Revoke -> AppStrings.plugin_headless_revoke_help
    PluginHeadlessAction.Logout -> AppStrings.plugin_headless_logout_help
}
private fun triggerLabel(trigger: String) = when (trigger) {
    "manual" -> AppStrings.plugin_headless_manual
    "timer" -> AppStrings.plugin_headless_timer
    "file.created" -> AppStrings.plugin_headless_created
    else -> trigger
}
private fun statusLabel(status: String) = when (status) {
    "scheduled" -> AppStrings.plugin_headless_scheduled
    "queued" -> AppStrings.plugin_headless_queued
    "running" -> AppStrings.plugin_headless_running
    "completed" -> AppStrings.plugin_headless_completed
    "failed" -> AppStrings.plugin_headless_failed
    "stopped" -> AppStrings.plugin_headless_stopped
    "disabled" -> AppStrings.plugin_headless_disabled
    "revoked" -> AppStrings.plugin_headless_revoked
    "needs_recheck" -> AppStrings.plugin_headless_needs_recheck
    "expired" -> AppStrings.plugin_headless_expired
    else -> status
}
