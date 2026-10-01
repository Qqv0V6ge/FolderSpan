package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.*
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.components.file.*
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.*
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

internal typealias PluginFilePicker = (onResult: (Result<ByteArray?>) -> Unit) -> Unit
internal expect val pluginBrowserFilePicker: PluginFilePicker?

internal object PluginManageScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val repository = koinInject<PluginRepository>()
        val runtime = koinInject<PluginRuntimeManager>()
        val resolver = koinInject<FileEndpointResolver>()
        val navigator = LocalAppNavigator.currentOrThrow
        val plugins by repository.plugins.collectAsState()
        val logs by runtime.logs.collectAsState()
        val unavailable by runtime.unavailableReason.collectAsState()
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var selected by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var selectingFile by remember { mutableStateOf(false) }
        var uninstall by remember { mutableStateOf<String?>(null) }
        val locale = Locale.current.language
        LaunchedEffect(runtime) { runtime.toasts.collect { if (!it.global) snackbar.showSnackbar(it.message) } }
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
        suspend fun install(bytes: ByteArray) {
            if (repository.install(bytes)) snackbar.showSnackbar(AppStrings.plugin_install_success)
        }
        PluginManageContent(
            plugins = plugins.values.sortedBy { pluginLocalizedText(it.manifest.name, locale) },
            selectedId = selected, logs = logs[selected].orEmpty(), unavailable = unavailable,
            busy = busy, snackbar = snackbar, locale = locale,
            onSelect = { selected = it }, onBack = { navigator.pop() },
            onDevelopment = { navigator.push(PluginDevelopmentScreen) },
            onInstall = {
                val browserPicker = pluginBrowserFilePicker
                if (browserPicker == null) selectingFile = true
                else browserPicker { result -> operation { result.getOrThrow()?.let { install(it) } } }
            },
            onEnabled = { id, enabled -> operation { repository.setEnabled(id, enabled) } },
            onPermission = { id, permission, enabled -> operation { repository.setPermission(id, permission, enabled) } },
            onUninstall = { uninstall = it }, onClearLogs = { selected?.let(runtime::clearLogs) },
        )
        uninstall?.let { id ->
            AlertDialog(onDismissRequest = { uninstall = null }, title = { Text(AppStrings.plugin_uninstall) },
                text = { Text(AppStrings.plugin_uninstall_message) },
                confirmButton = { TextButton({ uninstall = null; operation { repository.uninstall(id, true); runtime.clearLogs(id); selected = null } }) { Text(AppStrings.plugin_uninstall) } },
                dismissButton = { TextButton({ uninstall = null }) { Text(AppStrings.ui_cancel) } })
        }
        if (selectingFile) PluginInstallFileDialog(onDismiss = { selectingFile = false }) { file ->
            selectingFile = false
            operation {
                val gateway = resolver.resolve(FileEndpointRef(FileProtocol.Local))
                val size = gateway.info(file.path).getOrThrow().size
                require(size in 22..20L * 1024 * 1024) { "Plugin archive must be at most 20 MiB" }
                val bytes = ByteArray(size.toInt())
                var offset = 0
                while (offset < bytes.size) {
                    val chunk = gateway.readRange(file.path, offset.toLong(), minOf(1024 * 1024, bytes.size - offset)).getOrThrow()
                    require(chunk.totalSize == size && chunk.bytes.isNotEmpty()) { "Plugin archive changed while reading" }
                    chunk.bytes.copyInto(bytes, offset); offset += chunk.bytes.size
                }
                install(bytes)
            }
        }
    }
}

internal fun pluginUsesTwoPanes(size: WindowSizeClass) = size != WindowSizeClass.Compact

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginManageContent(
    plugins: List<InstalledPlugin>, selectedId: String?, logs: List<PluginLogEntry>, unavailable: String?,
    busy: Boolean, snackbar: SnackbarHostState, locale: String,
    onSelect: (String?) -> Unit, onBack: () -> Unit, onInstall: () -> Unit,
    onEnabled: (String, Boolean) -> Unit, onPermission: (String, String, Boolean) -> Unit,
    onUninstall: (String) -> Unit, onClearLogs: () -> Unit,
    modifier: Modifier = Modifier, separatingPaneGap: Dp = 0.dp,
    onDevelopment: () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val size = calculateWindowSizeClass(maxWidth, maxHeight)
        val twoPanes = pluginUsesTwoPanes(size)
        val selected = plugins.firstOrNull { it.manifest.id == selectedId }
        AppScaffold(topBar = {
            TopAppBar(title = { Text(AppStrings.plugin_title) }, navigationIcon = {
                IconButton({ if (!twoPanes && selected != null) onSelect(null) else onBack() }) {
                    Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.plugin_back)
                }
            }, actions = {
                TextButton(onDevelopment) { Text(AppStrings.plugin_dev_title) }
                TextButton(onInstall, enabled = !busy && unavailable == null) { Text(AppStrings.plugin_install) }
            })
        }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (unavailable != null) Text(AppStrings.plugin_unavailable + ": " + unavailable,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (twoPanes || selected == null) {
                        val listModifier = if (twoPanes) Modifier.width(if (size == WindowSizeClass.Medium) 240.dp else 320.dp).fillMaxHeight() else Modifier.fillMaxSize()
                        PageStateLayout(if (plugins.isEmpty()) PageViewState.Empty(AppStrings.plugin_empty) else PageViewState.Content, listModifier) {
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(plugins, key = { it.manifest.id }) { plugin ->
                                    ListItem(
                                        headlineContent = { Text(pluginLocalizedText(plugin.manifest.name, locale)) },
                                        supportingContent = { Text("${plugin.manifest.version} · ${if (plugin.enabled) AppStrings.plugin_enabled else if (plugin.crashes.size >= 3) AppStrings.plugin_auto_disabled else AppStrings.plugin_disabled}") },
                                        leadingContent = { Icon(pluginIcon(plugin.manifest.icon), null) },
                                        modifier = Modifier.clickable { onSelect(plugin.manifest.id) }.semantics { this.selected = selectedId == plugin.manifest.id },
                                        colors = ListItemDefaults.colors(containerColor = if (selectedId == plugin.manifest.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
                                    )
                                }
                            }
                        }
                    }
                    if (twoPanes) {
                        if (separatingPaneGap > 0.dp) Spacer(Modifier.width(separatingPaneGap)) else VerticalDivider()
                    }
                    if (twoPanes || selected != null) {
                        PageStateLayout(if (selected == null) PageViewState.Empty(AppStrings.plugin_select) else PageViewState.Content, Modifier.weight(1f).fillMaxHeight()) {
                            selected?.let { PluginDetails(it, logs, busy, locale, onEnabled, onPermission, onUninstall, onClearLogs, Modifier.fillMaxSize()) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDetails(
    plugin: InstalledPlugin, logs: List<PluginLogEntry>, busy: Boolean, locale: String,
    onEnabled: (String, Boolean) -> Unit, onPermission: (String, String, Boolean) -> Unit,
    onUninstall: (String) -> Unit, onClearLogs: () -> Unit, modifier: Modifier = Modifier,
) {
    val manifest = plugin.manifest
    var level by remember(manifest.id) { mutableStateOf<String?>(null) }
    val visibleLogs = logs.filter { level == null || it.level == level }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("identity") {
            Text(pluginLocalizedText(manifest.name, locale), style = MaterialTheme.typography.headlineSmall)
            Text("${manifest.id} · ${manifest.version}", style = MaterialTheme.typography.bodySmall)
            manifest.description?.let { Text(pluginLocalizedText(it, locale)) }
        }
        item("enabled") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(AppStrings.plugin_enabled, Modifier.weight(1f))
                Switch(plugin.enabled, { onEnabled(manifest.id, it) }, enabled = !busy)
            }
        }
        item("permissions-title") { Text(AppStrings.plugin_permissions, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
        items(manifest.permissions.toList(), key = { "permission:$it" }) { permission ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pluginPermissionLabel(permission), Modifier.weight(1f))
                Checkbox(permission in plugin.grants, { onPermission(manifest.id, permission, it) }, enabled = !busy)
            }
        }
        item("scope") { PluginScopeDetails(manifest) }
        item("contributions") {
            Text(AppStrings.plugin_pages, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            manifest.contributes.toolboxPages.forEach { Text(pluginLocalizedText(it.title, locale)) }
            Text(AppStrings.plugin_actions, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            manifest.contributes.fileActions.forEach { Text(pluginLocalizedText(it.title, locale)) }
        }
        item("uninstall") { OutlinedButton({ onUninstall(manifest.id) }, enabled = !busy) { Text(AppStrings.plugin_uninstall, color = MaterialTheme.colorScheme.error) } }
        item("logs-title") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(AppStrings.plugin_logs, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                TextButton(onClearLogs) { Text(AppStrings.plugin_clear_logs) }
            }
        }
        item("log-filter") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf<String?>(null) + listOf("log", "info", "warn", "error")).forEach { filter ->
                    FilterChip(selected = level == filter, onClick = { level = filter }, label = { Text(filter ?: AppStrings.plugin_all_logs) })
                }
            }
        }
        if (visibleLogs.isEmpty()) item("logs-empty") { Text(AppStrings.plugin_logs_empty) }
        items(visibleLogs.size, key = { "log:$it" }) { index ->
            val entry = visibleLogs[index]
            Text("${entry.time} [${entry.level}] ${entry.message}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PluginInstallFileDialog(onDismiss: () -> Unit, onFile: (FileSimpleInfo) -> Unit) {
    var selected by remember { mutableStateOf<FileSimpleInfo?>(null) }
    FullSizeFileSelectorDialog(onDismiss, title = { Text(AppStrings.plugin_install) },
        dismissButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = { Button({ selected?.let(onFile) }, enabled = selected != null) { Text(AppStrings.plugin_install) } }) {
        FileSelectorEntryRegion(openPath = "", isSingleSelection = true, onFilesSelected = { selected = it.singleOrNull() },
            displayConstraints = FileSelectorConstraints(allowedExtensions = setOf("fsplugin", "zip")),
            selectionConstraints = FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.File), allowedExtensions = setOf("fsplugin", "zip"), maxSizeBytes = 20L * 1024 * 1024))
    }
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginManagePreview() {
    MaterialTheme {
        PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() }, "en",
            {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
    }
}
