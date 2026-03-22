package app.filemanager.ui.screen.main

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.db.ToolboxPlugin
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.combinedClickableWithContextClick
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.main.pluginwebview.DEBUG_WIDGET_TITLE
import app.filemanager.ui.screen.main.pluginwebview.PluginBridgeCapability
import app.filemanager.ui.screen.main.pluginwebview.parsePluginBridgeCapabilityPermission
import app.filemanager.ui.state.main.PluginPermissionPromptEntry
import app.filemanager.ui.screen.device.DeviceConnectionManagementScreen
import app.filemanager.ui.screen.network.NetworkManageScreen
import app.filemanager.ui.screen.sync.SyncManageScreen
import app.filemanager.ui.state.main.ToolboxPluginState
import app.filemanager.ui.state.main.iconFilePathOrNull
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.PathUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.seiko.imageloader.ImageLoader
import com.seiko.imageloader.component.setupDefaultComponents
import com.seiko.imageloader.component.setupSvgComponents
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

internal class ToolboxScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val pluginState = koinInject<ToolboxPluginState>()
        val settingsState = koinInject<SettingsState>()
        val plugins by pluginState.plugins.collectAsState()
        val debugWidgetEnabled by settingsState.debugWidgetEnabled.collectAsState()
        val permissionPrompt by pluginState.permissionPrompt.collectAsState()
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }
        var showInstallDialog by rememberSaveable { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            pluginState.loadAll()
        }

        val staticTools = remember(navigator) {
            listOf(
                ToolboxStaticEntry(
                    id = "sync",
                    title = "同步管理",
                    icon = Icons.Default.Sync,
                    onClick = { navigator.push(SyncManageScreen) },
                ),
                ToolboxStaticEntry(
                    id = "network",
                    title = "网络管理",
                    icon = Icons.Default.Language,
                    onClick = { navigator.push(NetworkManageScreen()) },
                ),
                ToolboxStaticEntry(
                    id = "device",
                    title = "设备连接管理",
                    icon = Icons.Default.Devices,
                    onClick = { navigator.push(DeviceConnectionManagementScreen()) },
                ),
            )
        }

        suspend fun showMessage(message: String) {
            snackbarHostState.showSnackbar(
                message = message,
                withDismissAction = true,
                duration = SnackbarDuration.Short,
            )
        }

        suspend fun confirmAndDeletePlugin(plugin: ToolboxPlugin) {
            val result = snackbarHostState.showSnackbar(
                message = "删除插件 ${plugin.name}？",
                actionLabel = "删除",
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            if (result != SnackbarResult.ActionPerformed) return

            pluginState.deletePlugin(plugin.pluginId)
                .onSuccess {
                    showMessage("已删除插件 ${plugin.name}")
                }
                .onFailure { throwable ->
                    showMessage(throwable.message ?: "删除插件失败")
                }
        }

        suspend fun togglePluginEnabled(plugin: ToolboxPlugin) {
            val nextEnabled = !plugin.enabled
            pluginState.setEnabled(plugin.pluginId, nextEnabled)
                .onSuccess {
                    showMessage(if (nextEnabled) "已启动 ${plugin.name}" else "已关闭 ${plugin.name}")
                }
                .onFailure { throwable ->
                    showMessage(throwable.message ?: "更新插件状态失败")
                }
        }

        suspend fun openPlugin(plugin: ToolboxPlugin) {
            if (!plugin.enabled) {
                showMessage("插件已停用")
                return
            }
            pluginState.buildLaunchInfo(plugin.pluginId)
                .onSuccess { info ->
                    pluginState.requestOptionalPermissions(
                        context = info.sessionContext,
                        permissions = info.sessionContext.optionalPermissions,
                    )
                    navigator.push(
                        PluginWebViewScreen(
                            title = info.title,
                            url = info.url,
                            sessionContext = info.sessionContext,
                        )
                    )
                }
                .onFailure { throwable ->
                    showMessage(throwable.message ?: "打开插件失败")
                }
        }

        suspend fun openDebugWidget() {
            pluginState.buildDebugWidgetLaunchInfo()
                .onSuccess { info ->
                    pluginState.requestOptionalPermissions(
                        context = info.sessionContext,
                        permissions = info.sessionContext.optionalPermissions,
                    )
                    navigator.push(
                        PluginWebViewScreen(
                            title = info.title,
                            url = info.url,
                            sessionContext = info.sessionContext,
                        )
                    )
                }
                .onFailure { throwable ->
                    showMessage(throwable.message ?: "打开开发者模式入口失败")
                }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("工具箱") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { showInstallDialog = true },
                    icon = { Icon(Icons.Default.Archive, contentDescription = null) },
                    text = { Text("安装插件") }
                )
            },
        ) { paddingValues ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(bottom = GridListFabPadding),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ToolboxSectionHeader("内置工具")
                }

                items(staticTools, key = { item -> item.id }) { item ->
                    ToolboxStaticGridItem(
                        item = item,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.95f),
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ToolboxSectionHeader("插件")
                }

                if (debugWidgetEnabled) {
                    item(key = "debug-widget") {
                        ToolboxDebugWidgetGridItem(
                            title = DEBUG_WIDGET_TITLE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.95f),
                            onClick = {
                                scope.launch {
                                    openDebugWidget()
                                }
                            },
                        )
                    }
                }

                items(plugins, key = { plugin -> plugin.pluginId }) { plugin ->
                    ToolboxPluginGridItem(
                        plugin = plugin,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.95f),
                        onClick = {
                            scope.launch {
                                openPlugin(plugin)
                            }
                        },
                        onToggleEnabled = {
                            scope.launch {
                                togglePluginEnabled(plugin)
                            }
                        },
                        onOpenDetails = {
                            navigator.push(ToolboxPluginDetailScreen(plugin.pluginId))
                        },
                        onDelete = {
                            scope.launch {
                                confirmAndDeletePlugin(plugin)
                            }
                        },
                    )
                }
            }
        }

        if (showInstallDialog) {
            ToolboxPluginInstallDialog(
                onConfirm = { selectedFile ->
                    showInstallDialog = false
                    scope.launch {
                        pluginState.installPlugin(selectedFile)
                            .onSuccess { plugin ->
                                showMessage("已安装插件 ${plugin.name}")
                            }
                            .onFailure { throwable ->
                                showMessage(throwable.message ?: "安装插件失败")
                            }
                    }
                },
                onDismiss = { showInstallDialog = false },
            )
        }

        val permissionSelections = remember(permissionPrompt?.key) {
            mutableStateMapOf<String, Boolean>().apply {
                permissionPrompt?.permissions?.forEach { permission ->
                    this[permission] = false
                }
            }
        }

        if (permissionPrompt != null) {
            PluginPermissionsDialog(
                title = "插件权限请求",
                headline = "${permissionPrompt?.pluginName} 想在打开前获取以下能力：",
                helperText = "左侧图标表示能力类型，右侧勾选表示本次允许授予；未勾选的能力会在当前会话中保持拒绝。",
                permissions = permissionPrompt?.permissions.orEmpty(),
                items = permissionPrompt?.items.orEmpty(),
                selectionState = permissionSelections,
                confirmText = "确认",
                dismissText = "取消",
                onDismiss = {
                    scope.launch {
                        pluginState.respondToPermissionPrompt(emptyList())
                    }
                },
                onConfirm = { selectedPermissions ->
                    scope.launch {
                        pluginState.respondToPermissionPrompt(selectedPermissions)
                    }
                },
            )
        }
    }
}

@Composable
internal fun PluginPermissionsDialog(
    title: String,
    headline: String,
    helperText: String,
    permissions: List<String>,
    items: List<PluginPermissionPromptEntry>,
    selectionState: MutableMap<String, Boolean>,
    confirmText: String,
    dismissText: String,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val sortedPromptItems = remember(items) {
        items.sortedBy { item -> permissionPromptRiskOrder(item.permission) }
    }
    val selectedCount = permissions.count { permission -> selectionState[permission] == true }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(headline)
                Text(
                    text = helperText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "已选择 $selectedCount/${permissions.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            permissions.forEach { permission ->
                                selectionState[permission] = true
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("全部开启")
                    }
                    TextButton(
                        onClick = {
                            permissions.forEach { permission ->
                                selectionState[permission] = false
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("全部关闭")
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    sortedPromptItems.forEachIndexed { index, item ->
                        val checked = selectionState[item.permission] == true
                        val visuals = permissionPromptVisuals(item.permission)
                        Column(modifier = Modifier.fillMaxWidth()) {
                            ListItem(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .toggleable(
                                        value = checked,
                                        role = Role.Checkbox,
                                        onValueChange = { enabled ->
                                            selectionState[item.permission] = enabled
                                        },
                                    ),
                                colors = ListItemDefaults.colors(
                                    containerColor = visuals.containerColor,
                                    headlineColor = visuals.contentColor,
                                    leadingIconColor = visuals.iconColor,
                                    supportingColor = visuals.supportingColor,
                                    overlineColor = visuals.accentColor,
                                ),
                                leadingContent = {
                                    Icon(
                                        imageVector = permissionPromptIcon(item.permission),
                                        contentDescription = null,
                                    )
                                },
                                overlineContent = {
                                    permissionPromptRiskLabel(item.permission)?.let { riskLabel ->
                                        Text(
                                            text = riskLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                },
                                headlineContent = {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = item.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                },
                                trailingContent = {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = null,
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = visuals.switchCheckedThumbColor,
                                            uncheckedColor = visuals.supportingColor,
                                        ),
                                    )
                                },
                            )
                            if (index < sortedPromptItems.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = visuals.accentColor.copy(alpha = 0.35f),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(permissions.filter { permission -> selectionState[permission] == true })
                },
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(dismissText)
            }
        },
    )
}

private data class PermissionPromptVisuals(
    val containerColor: Color,
    val contentColor: Color,
    val supportingColor: Color,
    val iconColor: Color,
    val accentColor: Color,
    val switchCheckedThumbColor: Color,
    val switchCheckedTrackColor: Color,
)

@Composable
private fun permissionPromptVisuals(permission: String): PermissionPromptVisuals {
    val colorScheme = MaterialTheme.colorScheme
    return when (permissionPromptRiskOrder(permission)) {
        0,
        1,
        -> PermissionPromptVisuals(
            containerColor = colorScheme.errorContainer.copy(alpha = 0.55f),
            contentColor = colorScheme.onErrorContainer,
            supportingColor = colorScheme.onErrorContainer.copy(alpha = 0.82f),
            iconColor = colorScheme.onErrorContainer,
            accentColor = colorScheme.error,
            switchCheckedThumbColor = colorScheme.error,
            switchCheckedTrackColor = colorScheme.error.copy(alpha = 0.45f),
        )

        2,
        3,
        -> PermissionPromptVisuals(
            containerColor = colorScheme.secondaryContainer.copy(alpha = 0.5f),
            contentColor = colorScheme.onSecondaryContainer,
            supportingColor = colorScheme.onSecondaryContainer.copy(alpha = 0.82f),
            iconColor = colorScheme.onSecondaryContainer,
            accentColor = colorScheme.secondary,
            switchCheckedThumbColor = colorScheme.secondary,
            switchCheckedTrackColor = colorScheme.secondary.copy(alpha = 0.45f),
        )

        else -> PermissionPromptVisuals(
            containerColor = colorScheme.surfaceVariant.copy(alpha = 0.35f),
            contentColor = colorScheme.onSurface,
            supportingColor = colorScheme.onSurfaceVariant,
            iconColor = colorScheme.onSurfaceVariant,
            accentColor = colorScheme.primary,
            switchCheckedThumbColor = colorScheme.primary,
            switchCheckedTrackColor = colorScheme.primary.copy(alpha = 0.45f),
        )
    }
}

private fun permissionPromptRiskOrder(permission: String): Int {
    return when (parsePluginBridgeCapabilityPermission(permission)) {
        PluginBridgeCapability.File -> 0
        PluginBridgeCapability.Path -> 1
        PluginBridgeCapability.Network -> 2
        PluginBridgeCapability.Preferences -> 3
        PluginBridgeCapability.Device -> 4
        PluginBridgeCapability.Theme -> 5
        null -> 6
    }
}

private fun permissionPromptRiskLabel(permission: String): String? {
    return when (parsePluginBridgeCapabilityPermission(permission)) {
        PluginBridgeCapability.File -> "高风险"
        PluginBridgeCapability.Path -> "高风险"
        PluginBridgeCapability.Network -> "高风险"
        PluginBridgeCapability.Preferences -> "中风险"
        else -> null
    }
}

private fun permissionPromptIcon(permission: String): ImageVector {
    return when (parsePluginBridgeCapabilityPermission(permission)) {
        PluginBridgeCapability.Network -> Icons.Default.Language
        PluginBridgeCapability.Device -> Icons.Default.Devices
        PluginBridgeCapability.Path -> Icons.Default.Folder
        PluginBridgeCapability.File -> Icons.Default.Description
        PluginBridgeCapability.Theme -> Icons.Default.Palette
        PluginBridgeCapability.Preferences -> Icons.Default.Tune
        null -> Icons.Default.Info
    }
}

@Composable
private fun ToolboxSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        color = MaterialTheme.colorScheme.primary,
    )
}

private data class ToolboxStaticEntry(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@Composable
private fun ToolboxStaticGridItem(
    item: ToolboxStaticEntry,
    modifier: Modifier = Modifier,
) {
    ToolboxGridCard(
        modifier = modifier,
        title = item.title,
        subtitle = null,
        onClick = item.onClick,
        iconContent = {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(38.dp),
            )
        },
    )
}

@Composable
private fun ToolboxDebugWidgetGridItem(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ToolboxGridCard(
        modifier = modifier,
        title = title,
        subtitle = null,
        onClick = onClick,
        iconContent = {
            Icon(
                imageVector = Icons.Default.Extension,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(38.dp),
            )
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolboxPluginGridItem(
    plugin: ToolboxPlugin,
    onClick: () -> Unit,
    onToggleEnabled: () -> Unit,
    onOpenDetails: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(plugin.pluginId) { mutableStateOf(false) }

    ToolboxGridCard(
        modifier = modifier.alpha(if (plugin.enabled) 1f else 0.45f),
        title = plugin.name,
        subtitle = null,
        onClick = onClick,
        onLongClick = { expanded = true },
        iconContent = {
            val iconPath = plugin.iconFilePathOrNull()
            if (iconPath != null) {
                PluginIcon(iconPath, Modifier.size(38.dp))
            } else {
                Icon(
                    imageVector = Icons.Default.Extension,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(38.dp),
                )
            }
        },
        overlayContent = {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text(if (plugin.enabled) "关闭" else "启动") },
                    leadingIcon = { Icon(Icons.Default.PowerSettingsNew, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onToggleEnabled()
                    }
                )
                DropdownMenuItem(
                    text = { Text("详情") },
                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onOpenDetails()
                    }
                )
                DropdownMenuItem(
                    text = { Text("删除") },
                    leadingIcon = { Icon(Icons.Default.Archive, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onDelete()
                    }
                )
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolboxGridCard(
    title: String,
    subtitle: String?,
    iconContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    overlayContent: @Composable BoxScope.() -> Unit = {},
) {
    Card(
        modifier = modifier.then(
            if (onLongClick != null) {
                Modifier.combinedClickableWithContextClick(onClick = onClick, onLongClick = onLongClick)
            } else {
                Modifier.combinedClickableWithContextClick(onClick = onClick)
            }
        ),
        shape = RoundedCornerShape(0.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.Transparent
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Spacer(Modifier.weight(1f))
                iconContent()
                Spacer(Modifier.weight(1f))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
            }
            overlayContent()
        }
    }
}

@Composable
private fun ToolboxPluginInstallDialog(
    onConfirm: (FileSimpleInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedFile by remember { mutableStateOf<FileSimpleInfo?>(null) }
    val selectedZipFile = selectedFile?.takeIf { file -> file.name.endsWith(".zip", ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("安装插件") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "选择一个 ZIP 插件包进行安装",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FileSelector(
                    openPath = PathUtils.getHomePath(),
                    defaultCheckedFiles = selectedFile?.let(::listOf) ?: emptyList(),
                    fileFilterTypes = arrayOf(FileFilterType.Folder, FileFilterType.Compressed),
                    selectionFilterTypes = arrayOf(FileFilterType.Compressed),
                    isSingleSelection = true,
                    onFilesSelected = { files ->
                        selectedFile = files.firstOrNull()
                    }
                )
                if (selectedFile != null && selectedZipFile == null) {
                    Text(
                        text = "当前仅支持安装 .zip 插件包",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { selectedZipFile?.let(onConfirm) },
                enabled = selectedZipFile != null,
            ) {
                Text("安装")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
internal fun PluginIcon(iconPath: String, modifier: Modifier = Modifier) {
    val imageLoader = remember {
        ImageLoader {
            components {
                setupDefaultComponents()
                setupSvgComponents()
            }
        }
    }
    val imageData = remember(iconPath) { iconPath.toPluginIconImageSource() }
    Image(
        painter = rememberImagePainter(imageData, imageLoader),
        contentDescription = null,
        modifier = modifier,
    )
}

private fun String.toPluginIconImageSource(): String {
    if (contains("://")) return this

    val normalizedPath = replace('\\', '/')
    return when {
        normalizedPath.startsWith("/") -> "file://$normalizedPath"
        normalizedPath.matches(Regex("^[A-Za-z]:/.*")) -> "file:///$normalizedPath"
        else -> normalizedPath
    }
}
