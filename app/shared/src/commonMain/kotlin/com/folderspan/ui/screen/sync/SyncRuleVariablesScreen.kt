package com.folderspan.ui.screen.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.Local
import com.folderspan.data.main.network.buildProtocolId
import com.folderspan.sync.rules.*
import com.folderspan.ui.components.dialog.SyncPathSelectorDialog
import com.folderspan.ui.components.layout.groupedListItemShape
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
                val unset = SyncRuleVariables.positions - mappings.keys
                @Composable
                fun group(title: String, names: List<String>) {
                    if (names.isEmpty()) return
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        RuleHeading(title, Modifier.padding(bottom = 8.dp))
                        names.forEachIndexed { index, name ->
                            key(name) {
                                val current = mappings[name]
                                RuleDefaultRow(
                                    name = name,
                                    location = current?.display(endpoints) ?: directories[name],
                                    enabled = !busy,
                                    onEdit = { editing = name },
                                    onClear = if (current != null) ({ clearing = name }) else null,
                                    modifier = Modifier.clip(groupedListItemShape(index, names.size)),
                                )
                            }
                        }
                    }
                }
                RuleForm(
                    editor = {
                        RuleNote(AppStrings.sync_rule_ui_defaults_hint)
                        error?.let { RuleNote(it, warning = true) }
                        group(AppStrings.sync_rule_ui_defaults, mappings.keys.sorted())
                        group(AppStrings.sync_rule_ui_locations, unset.filter { it in SyncRuleVariables.locations })
                    },
                    review = {
                        group(AppStrings.sync_rule_ui_system, unset.filter { it in SyncRuleVariables.directories })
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

@Composable
internal fun RuleDefaultRow(
    name: String,
    location: String?,
    enabled: Boolean,
    onEdit: () -> Unit,
    onClear: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val action = if (onClear == null) AppStrings.sync_rule_ui_choose else AppStrings.sync_rule_ui_change
    ListItem(
        modifier = modifier.fillMaxWidth().testTag("rule-default-$name")
            .clickable(enabled = enabled, onClickLabel = action, role = Role.Button, onClick = onEdit),
        colors = ListItemDefaults.colors(containerColor = colors.surfaceContainerLowest),
        leadingContent = { Icon(ruleLocationIcon(name) ?: Icons.Default.Folder, null, tint = colors.primary) },
        headlineContent = { Text(mappingTitle(name), style = MaterialTheme.typography.titleMedium) },
        supportingContent = if (location == null) null else {
            { Text(location, style = MaterialTheme.typography.bodyMedium) }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onClear != null) {
                    TextButton(onClick = onClear, enabled = enabled, modifier = Modifier.testTag("rule-clear-$name")) {
                        Text(AppStrings.sync_rule_ui_clear)
                    }
                } else if (location == null) {
                    Text(AppStrings.sync_rule_ui_unassigned, style = MaterialTheme.typography.bodyMedium)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
            }
        },
    )
}

internal fun ruleLocationIcon(name: String?): ImageVector? = when (name) {
    "local" -> Icons.Default.Computer
    "external" -> Icons.Default.Storage
    "remote" -> Icons.Default.Devices
    "network" -> Icons.Default.Dns
    "cloud" -> Icons.Default.Cloud
    "backup" -> Icons.Default.Backup
    "sync" -> Icons.Default.Sync
    "workspace" -> Icons.Default.Work
    "receive" -> Icons.Default.Inbox
    "export" -> Icons.Default.Upload
    "home" -> Icons.Default.Home
    "photos", "pictures" -> Icons.Default.PhotoLibrary
    "screenshots" -> Icons.Default.Screenshot
    "music", "audio" -> Icons.Default.LibraryMusic
    "videos" -> Icons.Default.VideoLibrary
    "recordings" -> Icons.Default.Mic
    "projects" -> Icons.Default.Code
    "documents" -> Icons.Default.Description
    "downloads" -> Icons.Default.Download
    "archives" -> Icons.Default.FolderZip
    "shared" -> Icons.Default.FolderShared
    "temporary" -> Icons.Default.Schedule
    else -> null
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
