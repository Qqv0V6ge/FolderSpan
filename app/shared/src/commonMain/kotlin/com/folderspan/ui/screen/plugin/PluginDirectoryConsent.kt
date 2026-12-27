package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginDirectoryRule
import com.folderspan.plugin.PluginEndpointInfo
import com.folderspan.di.pluginEndpointSources
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.NetworkState
import org.koin.compose.koinInject
import strings.AppStrings
import com.folderspan.plugin.PluginFileScope
import com.folderspan.plugin.PluginManifest
import com.folderspan.plugin.PluginLicensing
import com.folderspan.plugin.validatePluginDirectoryRules

@Composable
internal fun pluginDirectorySourceChoices(): List<PluginEndpointInfo> {
    val sources = pluginEndpointSources(koinInject<DeviceState>(), koinInject<NetworkState>())
    return sources.devices.map { it.info } + sources.shares.map { it.info } + sources.networks.map { it.info }
}

@Composable
internal fun PluginDirectoryRuleDialog(
    manifest: PluginManifest,
    initialRules: List<PluginDirectoryRule>,
    onConfirm: (List<PluginDirectoryRule>) -> Unit,
    onDismiss: () -> Unit,
    reason: String? = null,
    developmentSource: String? = null,
    singleRule: Boolean = false,
    displayName: String = manifest.name,
    availableSources: List<PluginEndpointInfo> = emptyList(),
    deviceWrite: Boolean? = null,
) {
    var rules by remember(manifest.id, initialRules) { mutableStateOf(initialRules) }
    val selected = rules
    val sending = deviceWrite != null && selected.any { it.endpoint == "device" }
    val remote = deviceWrite != null && selected.any { it.endpoint != "local" }
    val kind = selected.singleOrNull()?.endpoint
    val error = if (remote && (selected.size != 1 || selected.single().pattern.any { it == '*' || it == '?' } ||
        kind == "share" && selected.single().pattern.drop(1).contains('/'))) {
        AppStrings.plugin_device_exact_required
    } else runCatching { validatePluginDirectoryRules(manifest, selected) }.exceptionOrNull()?.message
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(AppStrings.plugin_directory_consent_title.format(arg0 = displayName))
                Text("${manifest.id} · ${manifest.version}", style = MaterialTheme.typography.bodySmall)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                developmentSource?.let { Text("${AppStrings.plugin_dev_source}: $it", color = MaterialTheme.colorScheme.primary) }
                reason?.let { Text(AppStrings.plugin_directory_consent_reason.format(arg0 = it), style = MaterialTheme.typography.bodyMedium) }
                if (sending) {
                    Text(AppStrings.plugin_device_send_notice, style = MaterialTheme.typography.bodyMedium)
                    Text(pluginDeviceScope(deviceWrite == true), style = MaterialTheme.typography.titleSmall)
                } else if (remote && kind == "share") {
                    Text(AppStrings.plugin_share_read_scope, style = MaterialTheme.typography.bodyMedium)
                } else if (remote && kind == "network") {
                    Text(AppStrings.plugin_network_read_scope, style = MaterialTheme.typography.bodyMedium)
                    if (deviceWrite == true) Text(AppStrings.plugin_network_create_scope)
                } else {
                    if (selected.any { it.endpoint == "device" }) {
                        Text(AppStrings.plugin_device_metadata_only, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (selected.any { it.endpoint == "share" || it.endpoint == "network" }) Text(AppStrings.plugin_remote_metadata_only)
                    Text(AppStrings.plugin_directory_consent_review, style = MaterialTheme.typography.bodySmall)
                    Text(AppStrings.plugin_directory_consent_wildcards, style = MaterialTheme.typography.bodySmall)
                }
                PluginDirectoryRulesEditor(manifest, rules, { rules = it }, singleRule = singleRule,
                    availableSources = availableSources, exactDevice = remote)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({ onConfirm(selected) }, enabled = error == null) {
                Text(if (sending) AppStrings.plugin_device_send else AppStrings.plugin_directory_consent_confirm)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
    )
}

@Composable
internal fun PluginDirectoryRulesEditor(
    manifest: PluginManifest,
    rules: List<PluginDirectoryRule>,
    onChange: (List<PluginDirectoryRule>) -> Unit,
    modifier: Modifier = Modifier,
    singleRule: Boolean = false,
    availableSources: List<PluginEndpointInfo> = emptyList(),
    exactDevice: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (rules.isEmpty()) Text(AppStrings.plugin_directory_rules_empty, style = MaterialTheme.typography.bodyMedium)
        rules.forEachIndexed { index, rule ->
            fun replace(value: PluginDirectoryRule) = onChange(rules.toMutableList().also { it[index] = value })
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                var choosing by remember(index) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TextButton({ choosing = true }) { Text(AppStrings.ui_source_arg0.format(arg0 = rule.endpoint)) }
                        DropdownMenu(choosing, { choosing = false }) {
                            manifest.files.endpoints.forEach { endpoint ->
                                DropdownMenuItem(text = { Text(endpoint) }, onClick = {
                                    choosing = false
                                    replace(rule.copy(endpoint = endpoint, id = if (endpoint == "local") null else ""))
                                })
                            }
                        }
                    }
                    if (!exactDevice) TextButton({ onChange(rules.filterIndexed { i, _ -> i != index }) }) { Text(AppStrings.ui_remove) }
                }
                if (rule.endpoint != "local") {
                    OutlinedTextField(rule.id.orEmpty(), { replace(rule.copy(id = it)) },
                        label = { Text(AppStrings.plugin_directory_consent_source_id) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    val choices = availableSources.filter { it.endpoint.protocol.name.lowercase() == rule.endpoint && !it.endpoint.sourceId.isNullOrBlank() }
                    if (choices.isNotEmpty()) Box {
                        var selectingSource by remember(index, rule.endpoint) { mutableStateOf(false) }
                        TextButton({ selectingSource = true }) { Text(AppStrings.plugin_choose_endpoint_source) }
                        DropdownMenu(selectingSource, { selectingSource = false }) {
                            choices.forEach { source ->
                                DropdownMenuItem(text = { Text("${source.name} · ${source.endpoint.sourceId}") }, onClick = {
                                    replace(rule.copy(id = source.endpoint.sourceId))
                                    selectingSource = false
                                })
                            }
                        }
                    }
                }
                OutlinedTextField(rule.pattern, { replace(rule.copy(pattern = it)) },
                    label = { Text(when {
                        exactDevice && rule.endpoint == "share" -> AppStrings.plugin_share_exact_item
                        exactDevice -> AppStrings.plugin_device_exact_directory
                        else -> AppStrings.plugin_directory_consent_pattern
                    }) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
        }
        if (!singleRule && rules.size < 64 && manifest.files.endpoints.isNotEmpty()) TextButton({
            val endpoint = manifest.files.endpoints.first()
            onChange(rules + PluginDirectoryRule(endpoint, "", if (endpoint == "local") null else ""))
        }) { Text(AppStrings.plugin_directory_consent_add_rule) }
    }
}

@Preview(widthDp = 360, heightDp = 640)
@Composable
private fun PluginDirectoryRulesPreview() {
    MaterialTheme {
        val manifest = PluginManifest(1, "org.example.preview", "报表插件", "1.0.0", 1, "main.js",
            permissions = setOf("files.read", "files.write"), files = PluginFileScope(setOf("local", "device")), licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
        PluginDirectoryRulesEditor(manifest, listOf(PluginDirectoryRule("local", "/data/projects/*/exports")), {})
    }
}
