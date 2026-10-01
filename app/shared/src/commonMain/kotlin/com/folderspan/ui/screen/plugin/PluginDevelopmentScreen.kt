package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.folderspan.PluginDevelopmentLinks
import com.folderspan.plugin.*
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import strings.AppStrings

internal object PluginDevelopmentScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val manager = koinInject<PluginDevelopmentManager>()
        val enabled by manager.enabled.collectAsState()
        val projects by manager.projects.collectAsState()
        val diagnostics by manager.diagnostics.collectAsState()
        val pendingLink by PluginDevelopmentLinks.pending.collectAsState()
        val navigator = LocalAppNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var link by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var resetting by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(pendingLink) {
            pendingLink?.let { link = it; PluginDevelopmentLinks.pending.value = null }
        }
        fun operation(action: suspend () -> Unit) {
            if (busy) return
            scope.launch {
                busy = true
                try { action() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { snackbar.showSnackbar(failure.message ?: AppStrings.ui_operation_failed) }
                finally { busy = false }
            }
        }
        PluginDevelopmentContent(enabled, projects.values.toList(), diagnostics, link, busy, snackbar,
            onBack = { navigator.pop() }, onLink = { link = it },
            onEnabled = { operation { manager.setEnabled(it) } },
            onPair = { operation { if (manager.pair(link.trim())) link = "" } },
            onOpen = { project -> project.manifest?.let { manifest ->
                manifest.contributes.visibleToolboxPages.firstOrNull()?.let { navigator.openPluginPage(manifest.id, it.id, project.projectId) }
            } },
            onReload = { operation { manager.reload(it) } },
            onRestart = { operation { manager.reload(it, true) } },
            onReset = { resetting = it }, onRevoke = { operation { manager.revoke(it) } })
        resetting?.let { id ->
            AlertDialog(onDismissRequest = { resetting = null }, title = { Text(AppStrings.plugin_dev_reset) },
                text = { Text(AppStrings.plugin_dev_reset_message) },
                confirmButton = { TextButton({ resetting = null; operation { manager.resetData(id) } }) { Text(AppStrings.plugin_dev_reset) } },
                dismissButton = { TextButton({ resetting = null }) { Text(AppStrings.ui_cancel) } })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginDevelopmentContent(
    enabled: Boolean, projects: List<PluginDevelopmentProject>, diagnostics: Map<String, List<JsonObject>>,
    link: String, busy: Boolean, snackbar: SnackbarHostState,
    onBack: () -> Unit, onLink: (String) -> Unit, onEnabled: (Boolean) -> Unit, onPair: () -> Unit,
    onOpen: (PluginDevelopmentProject) -> Unit, onReload: (String) -> Unit, onRestart: (String) -> Unit,
    onReset: (String) -> Unit, onRevoke: (String) -> Unit,
) {
    AppScaffold(topBar = {
        TopAppBar(title = { Text(AppStrings.plugin_dev_title, Modifier.semantics { heading() }) }, navigationIcon = {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.plugin_back) }
        })
    }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("dev-mode-card") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = AppStrings.plugin_dev_title,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        ListItem(
                            headlineContent = { Text(AppStrings.plugin_dev_enabled) },
                            supportingContent = { Text(AppStrings.plugin_dev_description) },
                            trailingContent = {
                                Switch(enabled, onEnabled, enabled = !busy, modifier = Modifier.semantics { contentDescription = AppStrings.plugin_dev_enabled })
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
            }
            if (busy) item("busy") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            item("pair-card") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = AppStrings.plugin_dev_pair,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        OutlinedTextField(
                            value = link,
                            onValueChange = onLink,
                            label = { Text(AppStrings.plugin_dev_link) },
                            enabled = enabled && !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium
                        )
                        Button(
                            onClick = onPair,
                            enabled = enabled && !busy && link.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(AppStrings.plugin_dev_pair)
                        }
                        Text(
                            text = AppStrings.plugin_dev_transport,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (projects.isNotEmpty()) {
                item("projects-header") {
                    Text(
                        text = AppStrings.plugin_dev_connected + " (${projects.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }
            items(projects, key = { it.projectId }) { project ->
                val phase = when (project.status.phase) {
                    "connected" -> AppStrings.plugin_dev_connected
                    "updating" -> AppStrings.plugin_dev_updating
                    "connecting", "reconnecting" -> AppStrings.plugin_dev_connecting
                    "disabled" -> AppStrings.plugin_dev_off
                    "paused" -> AppStrings.plugin_dev_paused
                    "revoked" -> AppStrings.plugin_dev_revoked
                    else -> AppStrings.plugin_dev_disconnected
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = project.manifest?.let { pluginLocalizedText(it.name, Locale.current.language) } ?: project.projectId,
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "${project.projectId} · ${project.endpoint}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = "$phase · ${AppStrings.plugin_dev_revision} ${project.status.revision}",
                                Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        project.status.error?.let {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = it,
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton({ onOpen(project) }, enabled = enabled && project.manifest != null) {
                                Text(AppStrings.plugin_dev_open)
                            }
                            OutlinedButton({ onReload(project.projectId) }, enabled = enabled && !busy) {
                                Text(AppStrings.plugin_reload)
                            }
                            OutlinedButton({ onRestart(project.projectId) }, enabled = enabled && !busy) {
                                Text(AppStrings.plugin_dev_restart)
                            }
                            OutlinedButton({ onReset(project.projectId) }, enabled = enabled && !busy) {
                                Text(AppStrings.plugin_dev_reset)
                            }
                            TextButton({ onRevoke(project.projectId) }, enabled = !busy) {
                                Text(AppStrings.plugin_dev_revoke, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        diagnostics[project.projectId].orEmpty().takeLast(10).forEach { diagnostic ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = listOfNotNull(
                                        diagnostic["message"]?.jsonPrimitive?.content,
                                        diagnostic["stack"]?.jsonPrimitive?.content
                                    ).joinToString("\n"),
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginDevelopmentPreview() {
    MaterialTheme {
        PluginDevelopmentContent(false, emptyList(), emptyMap(), "", false, remember { SnackbarHostState() },
            {}, {}, {}, {}, {}, {}, {}, {}, {})
    }
}
