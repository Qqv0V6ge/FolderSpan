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
import androidx.compose.ui.graphics.Color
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
                                    val isSelected = selectedId == plugin.manifest.id
                                    ListItem(
                                        headlineContent = { Text(pluginLocalizedText(plugin.manifest.name, locale)) },
                                        supportingContent = {
                                            Text("${plugin.manifest.version} · ${if (plugin.enabled) AppStrings.plugin_enabled else if (plugin.crashes.size >= 3) AppStrings.plugin_auto_disabled else AppStrings.plugin_disabled}")
                                        },
                                        leadingContent = {
                                            Surface(
                                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        pluginIcon(plugin.manifest.icon),
                                                        null,
                                                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
                                                    )
                                                }
                                            }
                                        },
                                        modifier = Modifier.clickable { onSelect(plugin.manifest.id) }.semantics { this.selected = isSelected },
                                        colors = ListItemDefaults.colors(
                                            containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
                                        ),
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
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item("identity") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = pluginLocalizedText(manifest.name, locale),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "${manifest.id} · ${manifest.version}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    manifest.description?.let {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Text(
                            text = pluginLocalizedText(it, locale),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        item("enabled-card") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    headlineContent = { Text(AppStrings.plugin_enabled) },
                    supportingContent = { Text(if (plugin.enabled) "插件正在运行" else "插件已停用") },
                    trailingContent = {
                        Switch(plugin.enabled, { onEnabled(manifest.id, it) }, enabled = !busy)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            }
        }

        if (manifest.permissions.isNotEmpty()) {
            item("permissions-card") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = AppStrings.plugin_permissions,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        manifest.permissions.forEachIndexed { index, permission ->
                            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            ListItem(
                                headlineContent = { Text(pluginPermissionLabel(permission)) },
                                trailingContent = {
                                    Checkbox(
                                        permission in plugin.grants,
                                        { onPermission(manifest.id, permission, it) },
                                        enabled = !busy
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                            )
                        }
                    }
                }
            }

            if (manifest.permissions.any { it.startsWith("files.") } || "network" in manifest.permissions) {
                item("scope-card") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            PluginScopeDetails(manifest)
                        }
                    }
                }
            }
        }

        if (manifest.contributes.toolboxPages.isNotEmpty() || manifest.contributes.fileActions.isNotEmpty()) {
            item("contributions-card") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = "功能扩展",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        var first = true
                        manifest.contributes.toolboxPages.forEach { page ->
                            if (!first) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            first = false
                            ListItem(
                                headlineContent = { Text(pluginLocalizedText(page.title, locale)) },
                                supportingContent = { Text(AppStrings.plugin_pages) },
                                leadingContent = { Icon(pluginIcon(page.icon), null) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                            )
                        }
                        manifest.contributes.fileActions.forEach { action ->
                            if (!first) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            first = false
                            ListItem(
                                headlineContent = { Text(pluginLocalizedText(action.title, locale)) },
                                supportingContent = { Text(AppStrings.plugin_actions) },
                                leadingContent = { Icon(pluginIcon(action.icon), null) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                            )
                        }
                    }
                }
            }
        }

        item("danger-zone") {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "危险操作",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = "卸载后将删除插件的所有数据，此操作无法撤销",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    OutlinedButton(
                        onClick = { onUninstall(manifest.id) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(AppStrings.plugin_uninstall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        item("logs-card") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = AppStrings.plugin_logs,
                            Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        TextButton(onClearLogs, enabled = logs.isNotEmpty()) {
                            Text(AppStrings.plugin_clear_logs)
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf<String?>(null) + listOf("log", "info", "warn", "error")).forEach { filter ->
                            FilterChip(
                                selected = level == filter,
                                onClick = { level = filter },
                                label = { Text(filter ?: AppStrings.plugin_all_logs) }
                            )
                        }
                    }

                    if (visibleLogs.isEmpty()) {
                        Text(
                            text = AppStrings.plugin_logs_empty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            visibleLogs.forEach { entry ->
                                Surface(
                                    color = when(entry.level) {
                                        "error" -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                                        "warn" -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)
                                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "${entry.time} [${entry.level.uppercase()}]",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when(entry.level) {
                                                "error" -> MaterialTheme.colorScheme.error
                                                "warn" -> MaterialTheme.colorScheme.tertiary
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                        Text(
                                            text = entry.message,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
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
