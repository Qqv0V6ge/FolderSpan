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
) {
    var rules by remember(manifest.id, initialRules) { mutableStateOf(initialRules) }
    val selected = rules
    val error = runCatching { validatePluginDirectoryRules(manifest, selected) }.exceptionOrNull()?.message
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("目录访问授权 · $displayName")
                Text("${manifest.id} · ${manifest.version}", style = MaterialTheme.typography.bodySmall)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                developmentSource?.let { Text("开发来源：$it", color = MaterialTheme.colorScheme.primary) }
                reason?.let { Text("申请原因：$it", style = MaterialTheme.typography.bodyMedium) }
                Text("请逐项确认。可以修改来源和目录；文件读写能力由插件已声明并获批准的 files.read / files.write 权限决定。",
                    style = MaterialTheme.typography.bodySmall)
                Text("* 不跨目录，** 匹配多层目录；授权包含匹配目录的子树及以后新增的匹配目录。",
                    style = MaterialTheme.typography.bodySmall)
                PluginDirectoryRulesEditor(manifest, rules, { rules = it }, singleRule = singleRule, availableSources = availableSources)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ onConfirm(selected) }, enabled = error == null) { Text("确认授权") } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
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
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (rules.isEmpty()) Text("尚未授权任何目录。", style = MaterialTheme.typography.bodyMedium)
        rules.forEachIndexed { index, rule ->
            fun replace(value: PluginDirectoryRule) = onChange(rules.toMutableList().also { it[index] = value })
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                var choosing by remember(index) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TextButton({ choosing = true }) { Text("来源：${rule.endpoint}") }
                        DropdownMenu(choosing, { choosing = false }) {
                            manifest.files.endpoints.forEach { endpoint ->
                                DropdownMenuItem(text = { Text(endpoint) }, onClick = {
                                    choosing = false
                                    replace(rule.copy(endpoint = endpoint, id = if (endpoint == "local") null else ""))
                                })
                            }
                        }
                    }
                    TextButton({ onChange(rules.filterIndexed { i, _ -> i != index }) }) { Text("移除") }
                }
                if (rule.endpoint != "local") {
                    OutlinedTextField(rule.id.orEmpty(), { replace(rule.copy(id = it)) },
                        label = { Text("具体来源 ID（必填）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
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
                OutlinedTextField(rule.pattern, { replace(rule.copy(pattern = it)) }, label = { Text("绝对目录或通配规则") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
        }
        if (!singleRule && rules.size < 64 && manifest.files.endpoints.isNotEmpty()) TextButton({
            val endpoint = manifest.files.endpoints.first()
            onChange(rules + PluginDirectoryRule(endpoint, "", if (endpoint == "local") null else ""))
        }) { Text("新增目录规则") }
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
