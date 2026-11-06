package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginLicenseFailure
import com.folderspan.plugin.PluginRunState
import strings.AppStrings

private data class PluginAuthorizationNotice(
    val pluginId: String,
    val accountGeneration: Long?,
    val reason: PluginLicenseFailure,
)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun PluginAuthorizationNoticeHost(
    states: Map<String, PluginRunState>,
    pluginNames: Map<String, String>,
    isForeground: Boolean,
    onManage: () -> Unit,
) {
    var acknowledged by remember { mutableStateOf<Set<PluginAuthorizationNotice>>(emptySet()) }
    var pending by remember { mutableStateOf<PluginAuthorizationNotice?>(null) }
    LaunchedEffect(states, isForeground, acknowledged) {
        val recovered = states.filterValues { it.phase == "running" && it.authorizationFailure == null }.keys
        acknowledged = acknowledged.filterNot { it.pluginId in recovered }.toSet()
        val active = states.mapNotNull { (id, state) ->
            state.authorizationFailure?.takeIf { state.phase == "blocked" }?.let {
                PluginAuthorizationNotice(id, state.authorizationGeneration, it)
            }
        }
        if (pending !in active) pending = null
        if (isForeground && pending == null) pending = active.firstOrNull { it !in acknowledged }
    }
    pending?.let { notice ->
        val message = pluginAuthorizationMessage(notice.reason)
        fun acknowledge() {
            acknowledged = acknowledged + notice
            pending = null
        }
        BasicAlertDialog(
            modifier = Modifier.testTag("plugin-authorization-dialog"),
            onDismissRequest = ::acknowledge,
        ) {
            Surface(
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(24.dp)
                        .semantics { liveRegion = LiveRegionMode.Assertive },
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(message.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    Text(pluginNames[notice.pluginId] ?: AppStrings.plugin_title, style = MaterialTheme.typography.titleSmall)
                    Text(message.body, style = MaterialTheme.typography.bodyMedium)
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(::acknowledge) { Text(AppStrings.ui_close) }
                        TextButton({ acknowledge(); onManage() }) { Text(AppStrings.plugin_license_manage) }
                    }
                }
            }
        }
    }
}
