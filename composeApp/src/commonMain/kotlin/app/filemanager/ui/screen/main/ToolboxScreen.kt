package app.filemanager.ui.screen.main

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.PlatformType
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceType
import app.filemanager.db.ToolboxPlugin
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.device.DeviceConnectionManagementScreen
import app.filemanager.ui.screen.network.NetworkManageScreen
import app.filemanager.ui.screen.sync.SyncManageScreen
import app.filemanager.ui.state.main.ToolboxPluginState
import app.filemanager.ui.state.main.iconFilePathOrNull
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private const val PLUGIN_WEBVIEW_TEST_PAGE_RELATIVE_PATH =
    "src/commonMain/composeResources/files/plugin-webview/test-page.html"
private const val ANDROID_PLUGIN_WEBVIEW_TEST_PAGE_URL =
    "file:///android_asset/compose-resources/files/plugin-webview/test-page.html"

internal class ToolboxScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val pluginState = koinInject<ToolboxPluginState>()
        val plugins by pluginState.plugins.collectAsState()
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
                ToolboxStaticEntry(
                    id = "webview-test",
                    title = "WebView 测试页",
                    icon = Icons.Default.Public,
                    onClick = {
                        val testPageUrl = buildPluginWebViewTestPageUrl()
                        if (testPageUrl != null) {
                            navigator.push(
                                PluginWebViewScreen(
                                    title = "WebView Test",
                                    url = testPageUrl,
                                )
                            )
                        } else {
                            LogKit.w("WebView 测试页不可用：未找到测试页面资源")
                        }
                    },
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
                .onSuccess { launchInfo ->
                    navigator.push(
                        PluginWebViewScreen(
                            title = launchInfo.title,
                            url = launchInfo.url,
                            sessionContext = launchInfo.sessionContext,
                        )
                    )
                }
                .onFailure { throwable ->
                    showMessage(throwable.message ?: "打开插件失败")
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
                    },
                    actions = {
                        IconButton(onClick = { showInstallDialog = true }) {
                            Icon(Icons.Default.Archive, contentDescription = "安装插件")
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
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

private fun buildPluginWebViewTestPagePath(): String {
    val appPath = PathUtils.getAppPath().replace('\\', '/').removeSuffix("/")
    return "$appPath/$PLUGIN_WEBVIEW_TEST_PAGE_RELATIVE_PATH"
}

private fun buildPluginWebViewTestPageUrl(): String? {
    if (PlatformType == DeviceType.Android) {
        return ANDROID_PLUGIN_WEBVIEW_TEST_PAGE_URL
    }

    val path = buildPluginWebViewTestPagePath()
    return if (PathUtils.exists(path)) {
        "file://$path"
    } else {
        null
    }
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
    val subtitle = if (plugin.enabled) {
        null
    } else {
        "已停用"
    }

    ToolboxGridCard(
        modifier = modifier,
        title = plugin.name,
        subtitle = subtitle,
        onClick = onClick,
        onLongClick = { expanded = true },
        iconContent = {
            val iconPath = plugin.iconFilePathOrNull()
            if (iconPath != null) {
                Image(
                    painter = rememberImagePainter(iconPath),
                    contentDescription = null,
                    modifier = Modifier.size(38.dp),
                )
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
                Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
            } else {
                Modifier.combinedClickable(onClick = onClick)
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

    androidx.compose.material3.AlertDialog(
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
                    fileFilterTypes = arrayOf(FileFilterType.Compressed),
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
            androidx.compose.material3.TextButton(
                onClick = { selectedZipFile?.let(onConfirm) },
                enabled = selectedZipFile != null,
            ) {
                Text("安装")
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
