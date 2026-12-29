package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import strings.AppStrings

internal fun pluginDeviceScope(write: Boolean) =
    if (write) AppStrings.plugin_device_read_create else AppStrings.ui_read_only

@Composable
internal fun PluginDeviceConsentDialog(
    deviceId: String,
    directory: String,
    write: Boolean,
    active: Boolean,
    pluginName: String? = null,
    pluginId: String? = null,
    onDecision: (Boolean?) -> Unit,
) {
    val incoming = pluginId == null
    var allowCreate by remember(deviceId, directory, pluginId, write) { mutableStateOf(false) }
    var finished by remember(deviceId, directory, pluginId, write) { mutableStateOf(false) }
    fun decide(answer: Boolean?) {
        if (finished) return
        finished = true
        onDecision(if (active) answer else null)
    }
    if (finished) return
    if (!active) {
        LaunchedEffect(Unit) { decide(null) }
        return
    }
    // Only the owner of the directory can opt in to creation. The initiator can only accept or reject that scope.
    val grantWrite = write && (!incoming || allowCreate)
    AlertDialog(
        onDismissRequest = { decide(null) },
        title = { Text(if (incoming) AppStrings.plugin_device_incoming_title else AppStrings.plugin_device_final_title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (pluginId != null) {
                    DeviceConsentField(AppStrings.plugin_device_plugin_name, pluginName.orEmpty())
                    DeviceConsentField(AppStrings.plugin_device_plugin_id, pluginId)
                }
                DeviceConsentField(AppStrings.plugin_device_authenticated_id, deviceId)
                DeviceConsentField(AppStrings.ui_directory, directory)
                Text(pluginDeviceScope(grantWrite), style = MaterialTheme.typography.titleSmall)
                if (incoming && write) {
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(allowCreate, role = Role.Checkbox, onValueChange = { allowCreate = it })
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(checked = allowCreate, onCheckedChange = null)
                        Text(AppStrings.plugin_device_allow_create, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(AppStrings.plugin_device_lifetime, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton({ decide(grantWrite) }) { Text(AppStrings.ui_allow) } },
        dismissButton = { TextButton({ decide(null) }) { Text(AppStrings.ui_reject) } },
    )
}

@Composable
private fun DeviceConsentField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
