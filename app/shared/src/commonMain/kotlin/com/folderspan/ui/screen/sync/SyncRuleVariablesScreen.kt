package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.Local
import com.folderspan.data.main.network.buildProtocolId
import com.folderspan.sync.rules.*
import com.folderspan.ui.components.dialog.SyncPathSelectorDialog
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.state.main.*
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

object SyncRuleVariablesScreen : AppScreenRoute {
    override val requiresSoftwareConsent: Boolean get() = true

    @Composable
    override fun Content() {
        RuleScreen(AppStrings.sync_rule_ui_variables) {
            val sync = koinInject<SyncState>()
            val devices = koinInject<DeviceState>()
            val networks = koinInject<NetworkState>()
            val scope = rememberCoroutineScope()
            var mappings by remember { mutableStateOf<Map<String, RuleLocation>>(emptyMap()) }
            var directories by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
            var editing by remember { mutableStateOf<String?>(null) }
            var clearing by remember { mutableStateOf<String?>(null) }
            var page by remember { mutableStateOf<PageViewState>(PageViewState.Loading) }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            val endpoints = sync.availableEndpoints()

            suspend fun reload() {
                try {
                    mappings = ruleMappings()
                    directories = syncRuleEnvironment().directories
                    page = PageViewState.Content
                } catch (e: Exception) {
                    page = PageViewState.Error(PageErrorState(PageErrorType.General, e.ruleError()))
                }
            }

            fun update(key: String, location: RuleLocation?) {
                if (busy) return
                busy = true
                editing = null
                clearing = null
                error = null
                scope.launch {
                    try {
                        updateRuleMapping(key, location)
                        reload()
                    } catch (e: Exception) {
                        error = e.ruleError(AppStrings.ui_save_failed)
                    } finally {
                        busy = false
                    }
                }
            }

            LaunchedEffect(Unit) { reload() }
            PageStateLayout(page, onRetry = { scope.launch { reload() } }) {
                val saved = mappings.keys.sorted()
                val unset = SyncRuleVariables.positions - mappings.keys
                @Composable
                fun mappingRow(name: String) {
                    val current = mappings[name]
                    key(name) {
                        Column(Modifier.fillMaxWidth().testTag("rule-default-$name")) {
                            RuleDetail(
                                mappingTitle(name),
                                current?.display(endpoints) ?: directories[name] ?: AppStrings.sync_rule_ui_unassigned,
                            )
                            Row {
                                TextButton(onClick = { editing = name }, enabled = !busy) {
                                    Text(if (current == null) AppStrings.sync_rule_ui_choose else AppStrings.sync_rule_ui_change)
                                }
                                if (current != null) {
                                    TextButton(onClick = { clearing = name }, enabled = !busy) {
                                        Text(AppStrings.sync_rule_ui_clear)
                                    }
                                }
                            }
                        }
                    }
                }
                RuleForm(
                    editor = {
                        RuleNote(AppStrings.sync_rule_ui_defaults_hint)
                        error?.let { RuleNote(it, warning = true) }
                        if (saved.isNotEmpty()) {
                            RuleHeading(AppStrings.sync_rule_ui_defaults)
                            saved.forEach { mappingRow(it) }
                        }
                        if (unset.any { it in SyncRuleVariables.locations }) {
                            RuleHeading(AppStrings.sync_rule_ui_locations)
                            unset.filter { it in SyncRuleVariables.locations }.forEach { mappingRow(it) }
                        }
                    },
                    review = {
                        val folders = unset.filter { it in SyncRuleVariables.directories }
                        if (folders.isNotEmpty()) {
                            RuleHeading(AppStrings.sync_rule_ui_system)
                            folders.forEach { mappingRow(it) }
                        }
                    },
                )
            }
            editing?.let { name ->
                RuleDirectoryChooser(
                    title = mappingTitle(name),
                    endpoints = endpoints,
                    devices = devices,
                    networks = networks,
                    onDismiss = { editing = null },
                    onSelected = { endpoint, path, file ->
                        try {
                            update(name, sync.ruleLocation(endpoint.type, endpoint.ref, path, file?.storageReference))
                        } catch (e: Exception) {
                            editing = null
                            error = e.ruleError(AppStrings.sync_rule_ui_offline)
                        }
                    },
                )
            }
            clearing?.let { name ->
                AlertDialog(
                    onDismissRequest = { clearing = null },
                    title = { Text(mappingTitle(name)) },
                    text = { Text(AppStrings.sync_rule_ui_clear_hint) },
                    confirmButton = { TextButton({ update(name, null) }) { Text(AppStrings.sync_rule_ui_clear) } },
                    dismissButton = { TextButton({ clearing = null }) { Text(AppStrings.ui_cancel) } },
                )
            }
        }
    }
}

private fun mappingTitle(name: String): String = if ('/' in name) {
    name.substringAfterLast('/') + " (" + name.take(8) + ")"
} else ruleVariableLabel(name)

internal fun RuleLocation.display(endpoints: List<SyncEndpoint>): String {
    val label = endpoints.firstOrNull { it.type == type && it.ref == ref }?.label
    return (label ?: AppStrings.sync_rule_ui_offline) + "\n" + path
}

@Composable
internal fun RuleDirectoryChooser(
    title: String,
    endpoints: List<SyncEndpoint>,
    devices: DeviceState,
    networks: NetworkState,
    onDismiss: () -> Unit,
    onSelected: (SyncEndpoint, String, com.folderspan.data.file.FileSimpleInfo?) -> Unit,
) {
    var chosen by remember { mutableStateOf(endpoints.singleOrNull()) }
    val endpoint = chosen
    if (endpoint == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (endpoints.isEmpty()) Text(AppStrings.sync_rule_ui_connection_hint)
                    endpoints.forEach { item ->
                        OutlinedButton(onClick = { chosen = item }, modifier = Modifier.fillMaxWidth()) {
                            Text(item.label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
        )
        return
    }
    val disk = when (endpoint.type) {
        SyncEndpointType.Local -> Local()
        SyncEndpointType.Device -> devices.devices.firstOrNull { it.id == endpoint.ref }
        SyncEndpointType.Network -> networks.networks.firstOrNull { it.buildProtocolId() == endpoint.ref }
    }
    if (disk == null || endpoint !in endpoints) {
        AlertDialog(
            onDismissRequest = onDismiss,
            text = { Text(AppStrings.sync_rule_ui_offline) },
            confirmButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
        )
        return
    }
    var path by remember(endpoint) { mutableStateOf("") }
    SyncPathSelectorDialog(
        title = title + " · " + endpoint.label,
        deskType = disk,
        selectedPath = if (endpoint.type == SyncEndpointType.Local) PathUtils.getHomePath() else disk.pathSeparator,
        featureKey = "sync-rule-location",
        directoriesOnly = true,
        onConfirm = { path = it },
        onConfirmFile = { onSelected(endpoint, path, it) },
        onDismiss = onDismiss,
    )
}
