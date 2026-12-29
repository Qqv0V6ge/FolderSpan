package com.folderspan.ui.screen.mcp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpActions
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.tools.McpServiceAccess
import com.folderspan.service.mcp.tools.McpSettingsAccess
import com.folderspan.ui.components.menu.EditableExposedDropdownMenu
import com.folderspan.ui.components.model.StringListUiState
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import strings.AppStrings
import kotlin.time.Clock
import kotlin.time.Instant

internal fun mcpExpiryText(expiry: Long?): String = expiry?.let {
    Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.currentSystemDefault()).toString().replace('T', ' ')
}.orEmpty()

internal fun parseMcpExpiry(value: String, original: Long?): Long? {
    if (value.isBlank()) return null
    if (value == mcpExpiryText(original)) return original
    val zone = TimeZone.currentSystemDefault()
    val local = runCatching { LocalDateTime.parse(value.trim().replace(' ', 'T')) }.getOrNull() ?: return null
    val instant = local.toInstant(zone)
    return instant.takeIf { it > Clock.System.now() && it.toLocalDateTime(zone) == local }?.toEpochMilliseconds()
}

@Composable
internal fun McpExpiryField(label: String, value: String, invalid: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        isError = invalid,
        supportingText = { Text(if (invalid) AppStrings.ui_mcp_policy_date_error else AppStrings.ui_mcp_policy_date_help) },
    )
}

internal fun McpAccessPolicy.summary(): String {
    val scope = if (legacy) AppStrings.ui_mcp_policy_token_legacy
    else AppStrings.ui_mcp_policy_rule_count_arg0.format(arg0 = rules.size.toString())
    val expiry = expiresAt ?: return scope
    val status = if (expiry <= Clock.System.now().toEpochMilliseconds()) AppStrings.ui_mcp_policy_expired
    else AppStrings.ui_mcp_policy_until
    return "$scope · $status ${mcpExpiryText(expiry)}"
}

private fun McpAccessDecision.label() = when (this) {
    McpAccessDecision.Allow -> AppStrings.ui_mcp_policy_allow
    McpAccessDecision.Ask -> AppStrings.ui_mcp_policy_ask
    McpAccessDecision.Deny -> AppStrings.ui_mcp_policy_deny
}

private fun sourceLabel(protocol: String) = when (protocol) {
    "Local" -> AppStrings.ui_local
    "Device" -> AppStrings.ui_mcp_area_devices
    "Network" -> AppStrings.ui_network
    "Share" -> AppStrings.ui_share
    else -> protocol
}

private fun actionLabel(action: String): String {
    McpTokenScope.fromValue(action)?.takeIf { it !in McpActions.legacyScopes }?.let { return it.actionTitle() }
    val area = when (action.substringBefore('.')) {
        "files" -> AppStrings.ui_mcp_area_files
        "bookmarks" -> AppStrings.ui_mcp_area_bookmarks
        "favorites" -> AppStrings.ui_mcp_area_favorites
        "recents" -> AppStrings.ui_mcp_area_recents
        "tasks" -> AppStrings.ui_mcp_area_tasks
        "device", "devices" -> AppStrings.ui_mcp_area_devices
        "p2p" -> "P2P"
        "network", "networks" -> AppStrings.ui_mcp_area_networks
        "sync" -> AppStrings.ui_mcp_area_sync
        "services" -> return if (action == "services.read") AppStrings.ui_mcp_services_read else AppStrings.ui_mcp_services_control
        "settings" -> return if (action == "settings.read") AppStrings.ui_mcp_settings_read else AppStrings.ui_mcp_settings_write
        else -> return action
    }
    val title = when (action.substringAfter('.')) {
        "list", "devices_list" -> if (action == "files.list") AppStrings.ui_mcp_policy_files_list else AppStrings.ui_mcp_action_view
        "read" -> AppStrings.ui_read
        "get" -> AppStrings.ui_details
        "create" -> if (action == "files.create") AppStrings.ui_mcp_policy_files_create else AppStrings.ui_new
        "analyze" -> AppStrings.ui_mcp_policy_files_analyze
        "batch" -> AppStrings.ui_mcp_files_batch
        "archive" -> AppStrings.ui_mcp_files_archive
        "failures" -> AppStrings.ui_mcp_tasks_failures
        "retry" -> if (action.startsWith("sync.")) AppStrings.ui_mcp_sync_retry else AppStrings.ui_mcp_tasks_retry
        "manage" -> AppStrings.ui_mcp_sync_manage
        "history" -> AppStrings.ui_mcp_sync_history
        "details" -> AppStrings.ui_mcp_sync_details
        "preview" -> AppStrings.ui_mcp_sync_preview
        "search" -> AppStrings.ui_search_files
        "overwrite" -> AppStrings.ui_mcp_policy_files_overwrite
        "append" -> AppStrings.ui_mcp_policy_files_append
        "rename" -> AppStrings.ui_rename
        "share" -> AppStrings.ui_share
        "upload" -> AppStrings.ui_upload
        "update" -> AppStrings.ui_edit
        "pin" -> AppStrings.ui_mcp_policy_pin
        "add" -> AppStrings.ui_add
        "remove" -> AppStrings.ui_remove
        "clear" -> AppStrings.ui_clear
        "delete" -> AppStrings.ui_delete
        "cancel" -> AppStrings.ui_cancel
        "pause" -> AppStrings.ui_pause
        "resume" -> AppStrings.ui_continue
        "connect", "device_connect" -> AppStrings.ui_connect
        "run" -> AppStrings.ui_mcp_action_run
        else -> return action
    }
    return "$area · $title"
}

@Composable
internal fun McpPolicyEditor(
    policy: McpAccessPolicy,
    scopes: Set<McpTokenScope>,
    supportsP2p: Boolean,
    onChange: (McpAccessPolicy) -> Unit,
) {
    if (policy.legacy) {
        var confirming by remember { mutableStateOf(false) }
        Text(AppStrings.ui_mcp_policy_token_legacy)
        OutlinedButton(onClick = { confirming = true }, modifier = Modifier.testTag("mcp_policy_migrate")) {
            Text(AppStrings.ui_mcp_policy_migrate)
        }
        if (confirming) {
            McpConfirmationDialog(
                title = AppStrings.ui_mcp_policy_migrate,
                message = AppStrings.ui_mcp_policy_legacy,
                confirmText = AppStrings.ui_confirm,
                onDismiss = { confirming = false },
                onConfirm = { onChange(policy.copy(legacy = false)) },
            )
        }
        if (scopes.any { it !in McpActions.legacyScopes }) {
            Text(AppStrings.ui_mcp_policy_migrate_first, color = MaterialTheme.colorScheme.error)
        }
        return
    }
    val actions = remember(scopes, supportsP2p) {
        scopes.flatMap { McpActions.forScope(it) }.distinct().filter {
            (supportsP2p || !it.startsWith("p2p.")) &&
                (it != "files.upload" || McpTokenScope.FilesWrite in scopes)
        }.sorted()
    }
    var editIndex by remember { mutableStateOf<Int?>(null) }
    Text(AppStrings.ui_mcp_policy_notes, style = MaterialTheme.typography.bodyMedium)
    if (policy.rules.isEmpty()) {
        Text(AppStrings.ui_mcp_policy_rule_empty, style = MaterialTheme.typography.bodySmall)
    }
    policy.rules.forEachIndexed { index, rule ->
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { editIndex = index }
                .padding(vertical = 8.dp).testTag("mcp_policy_rule_$index"),
        ) {
            Text("${actionLabel(rule.action)} · ${rule.decision.label()}", style = MaterialTheme.typography.titleSmall)
            val details = listOfNotNull(rule.protocol?.let(::sourceLabel), rule.resource.takeIf { it.isNotEmpty() },
                rule.directory, rule.recipient).joinToString(" · ")
            Text(details)
            val status = when {
                !rule.enabled -> AppStrings.ui_mcp_policy_off
                rule.action !in actions -> AppStrings.ui_mcp_policy_action_disabled
                (rule.expiresAt ?: Long.MAX_VALUE) <= Clock.System.now().toEpochMilliseconds() -> AppStrings.ui_mcp_policy_expired
                rule.expiresAt != null -> "${AppStrings.ui_mcp_policy_rule_until} ${mcpExpiryText(rule.expiresAt)}"
                else -> null
            }
            if (status != null) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
    }
    if (actions.isNotEmpty()) {
        OutlinedButton(onClick = { editIndex = policy.rules.size }, modifier = Modifier.testTag("mcp_policy_add")) {
            Text(AppStrings.ui_mcp_policy_add_rule)
        }
    }
    editIndex?.let { index ->
        McpRuleDialog(
            rule = policy.rules.getOrNull(index),
            actions = actions,
            onDismiss = { editIndex = null },
            onApply = { value ->
                val rules = policy.rules.toMutableList()
                when {
                    value == null -> rules.removeAt(index)
                    index == rules.size -> rules.add(value)
                    else -> rules[index] = value
                }
                onChange(policy.copy(rules = rules))
                editIndex = null
            },
        )
    }
}

@Composable
private fun McpRuleDialog(
    rule: McpAccessRule?,
    actions: List<String>,
    onDismiss: () -> Unit,
    onApply: (McpAccessRule?) -> Unit,
) {
    var action by remember { mutableStateOf(rule?.action ?: actions.first()) }
    var decision by remember { mutableStateOf(rule?.decision ?: McpAccessDecision.Ask) }
    var enabled by remember { mutableStateOf(rule?.enabled ?: true) }
    var expiryText by remember { mutableStateOf(mcpExpiryText(rule?.expiresAt)) }
    val expiry = parseMcpExpiry(expiryText, rule?.expiresAt)
    val invalidExpiry = expiryText.isNotBlank() && expiry == null
    val file = action in McpActions.files
    var protocol by remember(file) { mutableStateOf(rule?.protocol ?: "Local") }
    val original = rule?.takeIf { it.action == action && (it.protocol ?: "Local") == protocol }
    var resource by remember(action, protocol) { mutableStateOf(original?.resource.orEmpty()) }
    var directory by remember(action, protocol) { mutableStateOf(original?.directory.orEmpty()) }
    var recipient by remember(action, protocol) { mutableStateOf(original?.recipient.orEmpty()) }
    val showRecipient = McpActions.requiresRecipient(action) || (rule?.recipient != null && rule.action == action)
    val candidate = McpAccessRule(
        action = action,
        resource = if (file && protocol == "Local") "" else resource.trim(),
        decision = decision,
        protocol = protocol.takeIf { file },
        directory = directory.takeIf { file },
        recipient = recipient.trim().takeIf { showRecipient && it.isNotBlank() },
        expiresAt = expiry,
        enabled = enabled,
    )
    val valid = candidate.isValid() && action in actions && !invalidExpiry
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (rule == null) AppStrings.ui_mcp_policy_add_rule else AppStrings.ui_mcp_policy_edit_rule) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                McpOptionField(AppStrings.ui_mcp_policy_action, actions, action, ::actionLabel) { action = it }
                McpOptionField(AppStrings.ui_mcp_policy_decision, McpAccessDecision.entries, decision, { it.label() }) { decision = it }
                if (file) {
                    McpOptionField(AppStrings.ui_mcp_policy_endpoint, listOf("Local", "Device", "Network", "Share"), protocol, ::sourceLabel) {
                        protocol = it
                    }
                }
                if (action == "settings.read" || action == "settings.write") {
                    val access = koinInject<McpSettingsAccess>()
                    val keys = if (action == "settings.read") access.keys else access.writableKeys
                    McpOptionField(AppStrings.ui_mcp_setting_key, keys, resource, { it }) { resource = it }
                } else if (action == "services.read" || action == "services.control") {
                    val resources = if (action == "services.read") McpServiceAccess.readResources else McpServiceAccess.controlResources
                    McpOptionField(AppStrings.ui_mcp_resources, resources, resource, { it }) { resource = it }
                } else if (action.startsWith("maintenance.") || action == "account.read") {
                    val options = when (action) {
                        "account.read" -> listOf("current")
                        "maintenance.cleanup" -> listOf("editor_index")
                        else -> listOf("runtime", "updates", "failures", "editor_index")
                    }
                    McpOptionField(AppStrings.ui_mcp_policy_resource, options, resource, { it }) { resource = it }
                } else if (!file || protocol != "Local") {
                    OutlinedTextField(
                        value = resource,
                        onValueChange = { resource = it },
                        modifier = Modifier.fillMaxWidth().testTag("mcp_rule_resource"),
                        label = { Text(if (file) AppStrings.ui_mcp_policy_source_id else AppStrings.ui_mcp_policy_resource) },
                        supportingText = {
                            Text(when {
                                action.startsWith("tasks.") -> AppStrings.ui_mcp_tasks_hint
                                action == "downloads.create" -> AppStrings.ui_mcp_download_source_hint
                                action.startsWith("downloads.") -> AppStrings.ui_mcp_download_owner_hint
                                action == "plugins.invoke" -> AppStrings.ui_mcp_plugin_action_hint
                                action.startsWith("account.") -> AppStrings.ui_mcp_account_hint
                                else -> AppStrings.ui_mcp_policy_resource_help
                            })
                        },
                        singleLine = true,
                    )
                }
                if (file) {
                    OutlinedTextField(
                        value = directory,
                        onValueChange = { directory = it },
                        modifier = Modifier.fillMaxWidth().testTag("mcp_rule_folder"),
                        label = { Text(AppStrings.ui_mcp_policy_folder) },
                        singleLine = true,
                    )
                }
                if (showRecipient) {
                    OutlinedTextField(
                        value = recipient,
                        onValueChange = { recipient = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(AppStrings.ui_mcp_policy_recipient) },
                        singleLine = true,
                    )
                }
                McpExpiryField(AppStrings.ui_mcp_policy_rule_until, expiryText, invalidExpiry) { expiryText = it }
                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch) { enabled = it },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Switch(checked = enabled, onCheckedChange = null)
                    Text(AppStrings.ui_mcp_policy_rule_state)
                }
                if (action !in actions) {
                    Text(AppStrings.ui_mcp_policy_action_disabled, color = MaterialTheme.colorScheme.error)
                } else if (!candidate.isValid() && (directory.isNotEmpty() || resource.isNotEmpty())) {
                    Text(AppStrings.ui_mcp_policy_invalid_rule, color = MaterialTheme.colorScheme.error)
                }
                if (rule != null) {
                    TextButton(onClick = { onApply(null) }) {
                        Text(AppStrings.ui_remove, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(candidate) }, enabled = valid, modifier = Modifier.testTag("mcp_rule_accept")) {
                Text(AppStrings.ui_confirm)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_cancel) } },
    )
}

@Composable
internal fun <T> McpOptionField(
    title: String,
    options: List<T>,
    value: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val labels = options.map(label)
    EditableExposedDropdownMenu(
        optionsUiState = StringListUiState(labels),
        value = label(value),
        onValueChange = { selected -> options.getOrNull(labels.indexOf(selected))?.let(onSelect) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(title) },
        readOnly = true,
    )
}
