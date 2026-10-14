package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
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
import com.folderspan.utils.PathUtils
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

internal typealias PluginFilePicker = (extension: String, onResult: (Result<ByteArray?>) -> Unit) -> Unit
internal expect val pluginBrowserFilePicker: PluginFilePicker?

internal object PluginManageScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val language = currentPluginLanguage()
        val repository = koinInject<PluginRepository>()
        val runtime = koinInject<PluginRuntimeManager>()
        val resolver = koinInject<FileEndpointResolver>()
        val navigator = LocalAppNavigator.currentOrThrow
        val plugins by repository.plugins.collectAsState()
        val logs by runtime.logs.collectAsState()
        val runtimeUnavailable by runtime.unavailableReason.collectAsState()
        val storageFailures by repository.storageFailures.collectAsState()
        val unavailable = storageFailures["*"] ?: runtimeUnavailable
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var selected by remember { mutableStateOf<String?>(null) }
        var editingDirectories by remember { mutableStateOf<InstalledPlugin?>(null) }
        var busy by remember { mutableStateOf(false) }
        var selectingFile by remember { mutableStateOf(false) }
        var uninstall by remember { mutableStateOf<String?>(null) }
        var signerConflict by remember { mutableStateOf<PluginSignerMismatchException?>(null) }
        var pendingPackage by remember { mutableStateOf<ByteArray?>(null) }
        var selectingKey by remember { mutableStateOf(false) }
        LaunchedEffect(runtime) { runtime.toasts.collect { if (!it.global) snackbar.showSnackbar(it.message) } }
        fun operation(action: suspend () -> Unit) {
            if (busy) return
            scope.launch {
                busy = true
                try { action() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: PluginSignerMismatchException) { signerConflict = failure }
                catch (failure: Exception) { snackbar.showSnackbar(failure.message ?: AppStrings.ui_operation_failed) }
                finally { busy = false }
            }
        }
        suspend fun install(bytes: ByteArray) {
            if (pluginPackageRequiresKey(bytes)) {
                pendingPackage = bytes
                val browserPicker = pluginBrowserFilePicker
                if (browserPicker == null) selectingKey = true
                else browserPicker("fsplugin-key") { result -> operation {
                    pendingPackage = null
                    val key = result.getOrThrow()
                    try { if (key != null && repository.install(bytes, key)) snackbar.showSnackbar(AppStrings.plugin_install_success) }
                    finally { key?.fill(0) }
                } }
            } else if (repository.install(bytes)) snackbar.showSnackbar(AppStrings.plugin_install_success)
        }
        suspend fun readSelectedFile(file: FileSimpleInfo, limit: Long): ByteArray {
            val gateway = resolver.resolve(FileEndpointRef(FileProtocol.Local))
            val size = gateway.info(file.path).getOrThrow().size
            require(size in 1..limit) { "文件为空或超过大小限制" }
            val bytes = ByteArray(size.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val chunk = gateway.readRange(file.path, offset.toLong(), minOf(1024 * 1024, bytes.size - offset)).getOrThrow()
                require(chunk.totalSize == size && chunk.bytes.isNotEmpty()) { "文件在读取时发生变化" }
                chunk.bytes.copyInto(bytes, offset); offset += chunk.bytes.size
            }
            return bytes
        }
        PluginManageContent(
            repository = repository,
            plugins = plugins.values.sortedBy { it.i18n.name(it.manifest, language) },
            language = language,
            selectedId = selected, logs = logs[selected].orEmpty(), unavailable = unavailable,
            storageFailures = storageFailures,
            busy = busy, snackbar = snackbar,
            onSelect = { selected = it }, onBack = { navigator.pop() },
            onDevelopment = { navigator.push(PluginDevelopmentScreen) },
            onMarketplace = if (com.folderspan.PRO_AVAILABLE) { { com.folderspan.proMarketplaceScreen()?.let(navigator::push) } } else null,
            onInstall = {
                val browserPicker = pluginBrowserFilePicker
                if (browserPicker == null) selectingFile = true
                else browserPicker("fsplugin") { result -> operation { result.getOrThrow()?.let { install(it) } } }
            },
            onEnabled = { id, enabled -> operation { repository.setEnabled(id, enabled) } },
            onPermission = { id, permission, enabled -> operation { repository.setPermission(id, permission, enabled) } },
            onUninstall = { uninstall = it }, onClearLogs = { selected?.let(runtime::clearLogs) },
            onDirectories = { id -> editingDirectories = plugins[id] },
        )
        editingDirectories?.let { current ->
            PluginDirectoryRuleDialog(current.manifest, current.directoryGrants,
                displayName = current.i18n.name(current.manifest, language),
                onConfirm = { rules -> editingDirectories = null; operation {
                    repository.setDirectoryGrants(current.manifest.id, rules, current.accessRevision)
                } }, onDismiss = { editingDirectories = null })
        }
        uninstall?.let { id ->
            AlertDialog(onDismissRequest = { uninstall = null }, title = { Text(AppStrings.plugin_uninstall) },
                text = { Text(AppStrings.plugin_uninstall_message) },
                confirmButton = { TextButton({ uninstall = null; operation { repository.uninstall(id, true); runtime.clearLogs(id); selected = null } }) { Text(AppStrings.plugin_uninstall) } },
                dismissButton = { TextButton({ uninstall = null }) { Text(AppStrings.ui_cancel) } })
        }
        signerConflict?.let { conflict ->
            AlertDialog(
                onDismissRequest = { signerConflict = null },
                title = { Text("无法升级插件") },
                text = {
                    SelectionContainer {
                        Text(requireNotNull(conflict.message), Modifier.verticalScroll(rememberScrollState())
                            .semantics { liveRegion = LiveRegionMode.Assertive })
                    }
                },
                confirmButton = { TextButton({ signerConflict = null }) { Text(AppStrings.ui_close) } },
            )
        }
        if (selectingFile) PluginInstallFileDialog(onDismiss = { selectingFile = false }) { file ->
            selectingFile = false
            operation { install(readSelectedFile(file, 20L * 1024 * 1024)) }
        }
        if (selectingKey) PluginInstallFileDialog(
            onDismiss = { selectingKey = false; pendingPackage = null },
            extension = "fsplugin-key",
        ) { file ->
            selectingKey = false
            val bytes = pendingPackage
            pendingPackage = null
            if (bytes != null) operation {
                val key = readSelectedFile(file, 4096)
                try { if (repository.install(bytes, key)) snackbar.showSnackbar(AppStrings.plugin_install_success) }
                finally { key.fill(0) }
            }
        }
    }
}

internal fun pluginUsesTwoPanes(size: WindowSizeClass) = size != WindowSizeClass.Compact

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginManageContent(
    plugins: List<InstalledPlugin>, selectedId: String?, logs: List<PluginLogEntry>, unavailable: String?,
    busy: Boolean, snackbar: SnackbarHostState,
    onSelect: (String?) -> Unit, onBack: () -> Unit, onInstall: () -> Unit,
    onEnabled: (String, Boolean) -> Unit, onPermission: (String, String, Boolean) -> Unit,
    onUninstall: (String) -> Unit, onClearLogs: () -> Unit,
    modifier: Modifier = Modifier, separatingPaneGap: Dp = 0.dp,
    onDevelopment: () -> Unit = {},
    onMarketplace: (() -> Unit)? = null,
    repository: PluginRepository? = null,
    storageFailures: Map<String, String> = emptyMap(),
    onDirectories: (String) -> Unit = {},
    language: String = "en",
) {
    var moreActions by remember { mutableStateOf(false) }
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
                TextButton(onInstall, enabled = !busy && unavailable == null) { Text(AppStrings.plugin_install) }
                Box {
                    IconButton({ moreActions = true }) { Icon(Icons.Default.MoreVert, AppStrings.ui_more_actions) }
                    DropdownMenu(expanded = moreActions, onDismissRequest = { moreActions = false }) {
                        onMarketplace?.let { open ->
                            DropdownMenuItem(text = { Text(AppStrings.ui_plug_market) },
                                onClick = { moreActions = false; open() })
                        }
                        DropdownMenuItem(
                            text = { Text(AppStrings.plugin_dev_title) },
                            onClick = { moreActions = false; onDevelopment() },
                        )
                    }
                }
            })
        }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (unavailable != null) Text(AppStrings.plugin_unavailable + ": " + unavailable,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
                storageFailures.filterKeys { id -> id != "*" && plugins.none { it.manifest.id == id } }.values.forEach { reason ->
                    Text(reason, Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                        color = MaterialTheme.colorScheme.error)
                }
                storageFailures[selectedId]?.let { Text(it + "；请卸载后重新安装并确认权限。",
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                    color = MaterialTheme.colorScheme.error) }
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (twoPanes || selected == null) {
                        val listModifier = if (twoPanes) Modifier.width(if (size == WindowSizeClass.Medium) 240.dp else 320.dp).fillMaxHeight() else Modifier.fillMaxSize()
                        PageStateLayout(if (plugins.isEmpty() && unavailable != null) PageViewState.Error(PageErrorState(PageErrorType.General, unavailable))
                            else if (plugins.isEmpty()) PageViewState.Empty(AppStrings.plugin_empty) else PageViewState.Content, listModifier) {
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(plugins, key = { it.manifest.id }) { plugin ->
                                    val isSelected = selectedId == plugin.manifest.id
                                    ListItem(
                                        headlineContent = { Text(plugin.i18n.name(plugin.manifest, language)) },
                                        supportingContent = {
                                            Text(storageFailures[plugin.manifest.id] ?: plugin.incompatibleReason ?: "${plugin.manifest.version} · ${if (plugin.enabled) AppStrings.plugin_enabled else if (plugin.crashes.size >= 3) AppStrings.plugin_auto_disabled else AppStrings.plugin_disabled}")
                                        },
                                        leadingContent = {
                                            Surface(
                                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    PluginPackageIcon(
                                                        plugin, repository, plugin.manifest.icon,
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
                            selected?.let { PluginDetails(it, logs, busy, onEnabled, onPermission, onUninstall, onClearLogs,
                                Modifier.fillMaxSize(), repository, onDirectories, language) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDetails(
    plugin: InstalledPlugin, logs: List<PluginLogEntry>, busy: Boolean,
    onEnabled: (String, Boolean) -> Unit, onPermission: (String, String, Boolean) -> Unit,
    onUninstall: (String) -> Unit, onClearLogs: () -> Unit, modifier: Modifier = Modifier,
    repository: PluginRepository? = null,
    onDirectories: (String) -> Unit = {},
    language: String = "en",
) {
    val manifest = plugin.manifest
    var level by remember(manifest.id) { mutableStateOf<String?>(null) }
    val visibleLogs = logs.filter { level == null || it.level == level }
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        item("identity") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = plugin.i18n.name(manifest, language),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "${manifest.id} · ${manifest.version}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                plugin.i18n.description(manifest, language)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item("enabled-switch") {
            ListItem(
                headlineContent = { Text(AppStrings.plugin_enabled) },
                supportingContent = { Text(plugin.incompatibleReason ?: if (plugin.enabled) "插件正在运行" else "插件已停用") },
                trailingContent = {
                    Switch(plugin.enabled, { onEnabled(manifest.id, it) }, enabled = !busy && plugin.incompatibleReason == null)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
        }

        if (manifest.permissions.isNotEmpty()) {
            item("permissions-header") {
                Text(
                    text = AppStrings.plugin_permissions,
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            manifest.permissions.forEachIndexed { index, permission ->
                item("permission-$index") {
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

            if (manifest.permissions.any { it.startsWith("files.") } || "network" in manifest.permissions) {
                item("scope-details") {
                    PluginScopeDetails(manifest, directories = plugin.directoryGrants)
                    if (manifest.permissions.any { it.startsWith("files.") }) {
                        TextButton({ onDirectories(manifest.id) }, enabled = !busy) { Text("编辑目录授权") }
                    }
                }
            }
        }

        if (manifest.contributes.toolboxPages.isNotEmpty() || manifest.contributes.fileActions.isNotEmpty()) {
            item("contributions-header") {
                Text(
                    text = "功能扩展",
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            manifest.contributes.toolboxPages.forEach { page ->
                item("page-${page.id}") {
                    ListItem(
                        headlineContent = { Text(plugin.i18n.pageTitle(page, language)) },
                        supportingContent = { Text(AppStrings.plugin_pages) },
                        leadingContent = { PluginPackageIcon(plugin, repository, page.icon) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }
            manifest.contributes.fileActions.forEach { action ->
                item("action-${action.id}") {
                    ListItem(
                        headlineContent = { Text(plugin.i18n.actionTitle(action, language)) },
                        supportingContent = { Text(AppStrings.plugin_actions) },
                        leadingContent = { PluginPackageIcon(plugin, repository, action.icon) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }
        }

        item("logs-header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = AppStrings.plugin_logs,
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                TextButton(onClearLogs, enabled = logs.isNotEmpty()) {
                    Text(AppStrings.plugin_clear_logs)
                }
            }
        }

        item("logs-filter") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf<String?>(null) + listOf("log", "info", "warn", "error")).forEach { filter ->
                    FilterChip(
                        selected = level == filter,
                        onClick = { level = filter },
                        label = { Text(filter ?: AppStrings.plugin_all_logs) }
                    )
                }
            }
        }

        if (visibleLogs.isEmpty()) {
            item("logs-empty") {
                Text(
                    text = AppStrings.plugin_logs_empty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            }
        } else {
            visibleLogs.forEach { entry ->
                item("log-${entry.sequence}") {
                    ListItem(
                        headlineContent = {
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        supportingContent = {
                            Text(
                                text = "${entry.time} [${entry.level.uppercase()}]",
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        colors = ListItemDefaults.colors(
                            containerColor = when(entry.level) {
                                "error" -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                                "warn" -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            headlineColor = when(entry.level) {
                                "error" -> MaterialTheme.colorScheme.error
                                "warn" -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                    )
                }
            }
        }
    }

        ExtendedFloatingActionButton(
            onClick = { onUninstall(manifest.id) },
            icon = { Icon(Icons.Default.Delete, null) },
            text = { Text(AppStrings.plugin_uninstall) },
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        )
    }
}

@Composable
private fun PluginInstallFileDialog(onDismiss: () -> Unit, extension: String = "fsplugin", onFile: (FileSimpleInfo) -> Unit) {
    var selected by remember { mutableStateOf<FileSimpleInfo?>(null) }
    val title = if (extension == "fsplugin-key") AppStrings.plugin_select_key else AppStrings.plugin_install
    FullSizeFileSelectorDialog(onDismiss, title = { Text(title) },
        dismissButton = { TextButton(onDismiss) { Text(AppStrings.ui_cancel) } },
        confirmButton = { Button({ selected?.let(onFile) }, enabled = selected != null) { Text(title) } }) {
        FileSelectorEntryRegion(openPath = PathUtils.getHomePath(), isSingleSelection = true, onFilesSelected = { selected = it.singleOrNull() },
            displayConstraints = FileSelectorConstraints(allowedExtensions = setOf(extension)),
            selectionConstraints = FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.File), allowedExtensions = setOf(extension), maxSizeBytes = if (extension == "fsplugin-key") 4096 else 20L * 1024 * 1024))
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
        PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() },
            {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
    }
}


@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginManageStorageBlockedPreview() {
    MaterialTheme {
        PluginManageContent(emptyList(), null, emptyList(), "插件密钥不可用：请解锁系统密钥库后重启宿主。", false,
            remember { SnackbarHostState() }, {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
    }
}
