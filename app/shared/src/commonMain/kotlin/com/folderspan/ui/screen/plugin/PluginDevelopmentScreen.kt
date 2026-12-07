package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.folderspan.PluginDevelopmentLinks
import com.folderspan.closeStandalonePluginProject
import com.folderspan.plugin.*
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import strings.AppStrings

internal object PluginDevelopmentScreen : AppScreenRoute {
    override val requiresSoftwareConsent = true

    @Composable
    override fun Content() {
        val manager = koinInject<PluginDevelopmentManager>()
        val pendingPages = koinInject<PendingPluginDevelopmentPages>()
        val blockedPages by pendingPages.pages.collectAsState()
        val enabled by manager.enabled.collectAsState()
        val unavailable by manager.unavailableReason.collectAsState()
        val projects by manager.projects.collectAsState()
        val diagnostics by manager.diagnostics.collectAsState()
        val pendingLink by PluginDevelopmentLinks.pending.collectAsState()
        val navigator = LocalAppNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var link by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var resetting by remember { mutableStateOf<String?>(null) }
        fun operation(action: suspend () -> Unit) {
            if (busy) return
            scope.launch {
                busy = true
                try { action() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    if (manager.unavailableReason.value != null) return@launch
                    val cloud = link.startsWith("https://") || "?url=" in link
                    snackbar.showSnackbar(if (cloud) {
                        if ((failure as? PluginApiException)?.code == "unsupported") AppStrings.plugin_dev_cloud_unsupported
                        else if (!manager.cloudConfigured) AppStrings.plugin_dev_cloud_unconfigured
                        else AppStrings.plugin_dev_cloud_failed
                    } else failure.message ?: AppStrings.ui_operation_failed)
                }
                finally { busy = false }
            }
        }
        LaunchedEffect(pendingLink, enabled, busy) {
            if (enabled && !busy) pendingLink?.let { incoming ->
                link = incoming
                PluginDevelopmentLinks.pending.value = null
                operation { if (manager.pair(incoming.trim())) link = "" }
            }
        }
        LaunchedEffect(manager) {
            try { manager.setEnabled(true) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (manager.unavailableReason.value == null) snackbar.showSnackbar(failure.message ?: AppStrings.ui_operation_failed)
            }
        }
        PluginDevelopmentContent(enabled, projects.values.toList(), diagnostics, link, busy, snackbar,
            language = currentPluginLanguage(),
            unavailable = unavailable?.message,
            cloudConfigured = manager.cloudConfigured,
            onBack = { navigator.pop() }, onLink = { link = it },
            onPair = { operation { if (manager.pair(link.trim())) link = "" } },
            onOpen = { project -> project.manifest?.let { manifest ->
                manifest.contributes.visibleToolboxPages.firstOrNull()?.let {
                    pendingPages.open(PluginDevelopmentOpenPage(project.projectId, manifest.id, it.id))
                }
            } },
            onReload = { operation { manager.reload(it) } },
            onRestart = { operation { manager.reload(it, true) } },
            onReset = { resetting = it },
            onRevoke = { projectId -> operation {
                manager.revoke(projectId)
                pendingPages.remove(projectId)
                closeStandalonePluginProject(projectId)
            } },
            blockedPages = blockedPages,
            onOpenBlockedPage = { pendingPages.open(it) })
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
    onBack: () -> Unit, onLink: (String) -> Unit, onPair: () -> Unit,
    onOpen: (PluginDevelopmentProject) -> Unit, onReload: (String) -> Unit, onRestart: (String) -> Unit,
    onReset: (String) -> Unit, onRevoke: (String) -> Unit,
    unavailable: String? = null,
    language: String = "en",
    cloudConfigured: Boolean = false,
    blockedPages: Map<String, PluginDevelopmentOpenPage> = emptyMap(),
    onOpenBlockedPage: (PluginDevelopmentOpenPage) -> Unit = {},
) {
    val projectErrors = projects.mapNotNull { project -> project.status.error?.let { project.projectId to it } }
    LaunchedEffect(unavailable, projectErrors) {
        unavailable?.let { snackbar.showSnackbar(it, withDismissAction = true) }
        projectErrors.forEach { (_, message) -> snackbar.showSnackbar(message, withDismissAction = true) }
    }
    AppScaffold(topBar = {
        TopAppBar(title = { Text(AppStrings.plugin_dev_title, Modifier.semantics { heading() }) }, navigationIcon = {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.plugin_back) }
        })
    }, snackbarHost = { SnackbarHost(snackbar, Modifier.testTag("plugin-development-snackbar")) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("pair-header") {
                Text(
                    text = AppStrings.plugin_dev_pair_title,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            item("pair-input") {
                OutlinedTextField(
                    value = link,
                    onValueChange = onLink,
                    label = { Text(AppStrings.plugin_dev_link) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && unavailable == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (enabled && !busy && unavailable == null && link.isNotBlank()) onPair() })
                )
            }
            item("pair-button") {
                Button(
                    onClick = onPair,
                    enabled = enabled && !busy && unavailable == null && link.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(AppStrings.plugin_dev_pair)
                }
            }
            item("pair-hint") {
                Text(
                    text = if (cloudConfigured) AppStrings.plugin_dev_cloud_hint else AppStrings.plugin_dev_cloud_unconfigured,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (projects.isNotEmpty()) {
                item("projects-header") {
                    Text(
                        text = AppStrings.plugin_dev_projects,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            projects.sortedBy { project -> project.manifest?.let { project.i18n.name(it, language) } ?: project.projectId }.forEach { project ->
                item("project-${project.projectId}") {
                    val phase = when (project.status.phase) {
                        "connected" -> AppStrings.plugin_dev_connected
                        "updating" -> AppStrings.plugin_dev_updating
                        "connecting", "reconnecting" -> AppStrings.plugin_dev_connecting
                        "disabled" -> AppStrings.plugin_dev_off
                        "paused" -> AppStrings.plugin_dev_paused
                        "revoked" -> AppStrings.plugin_dev_revoked
                        else -> AppStrings.plugin_dev_disconnected
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = project.manifest?.let { project.i18n.name(it, language) } ?: project.projectId,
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
                        val blockedPage = blockedPages[project.projectId]?.takeIf { enabled && project.status.phase != "revoked" }
                        if (blockedPage != null) {
                            Text(
                                if (language.startsWith("zh")) "插件窗口未打开，请手动重试。"
                                else "The plugin window didn’t open. Try opening it manually.",
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton({
                                if (blockedPage == null) onOpen(project) else onOpenBlockedPage(blockedPage)
                            }, enabled = enabled && project.manifest != null && project.status.phase != "revoked") {
                                Text(AppStrings.plugin_dev_open)
                            }
                            OutlinedButton({ onReload(project.projectId) }, enabled = enabled && !busy && project.status.phase != "revoked") {
                                Text(AppStrings.plugin_reload)
                            }
                            OutlinedButton({ onRestart(project.projectId) }, enabled = enabled && !busy && project.status.phase != "revoked") {
                                Text(AppStrings.plugin_dev_restart)
                            }
                            OutlinedButton({ onReset(project.projectId) }, enabled = enabled && !busy && project.status.phase != "revoked") {
                                Text(AppStrings.plugin_dev_reset)
                            }
                            TextButton({ onRevoke(project.projectId) }, enabled = !busy) {
                                Text(AppStrings.plugin_dev_revoke, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        diagnostics[project.projectId].orEmpty().takeLast(10).forEach { diagnostic ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = listOfNotNull(
                                        listOfNotNull(diagnostic["pageId"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() },
                                            diagnostic["pageInstance"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() },
                                            diagnostic["componentPath"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() },
                                            diagnostic["phase"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }).takeIf { it.isNotEmpty() }?.joinToString(" / "),
                                        diagnostic["message"]?.jsonPrimitive?.content,
                                        (diagnostic["invocations"] as? JsonArray)?.take(16)?.mapNotNull { value ->
                                            val invocation = value as? JsonObject ?: return@mapNotNull null
                                            val owner = (invocation["owner"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                                            val name = (invocation["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                                            val operation = (invocation["operation"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                                            val id = (invocation["declarationId"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                                            "$operation $owner.$name [$id]"
                                        }?.takeIf { it.isNotEmpty() }?.joinToString("\n"),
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
        PluginDevelopmentContent(true, emptyList(), emptyMap(), "", false, remember { SnackbarHostState() },
            {}, {}, {}, {}, {}, {}, {}, {})
    }
}
