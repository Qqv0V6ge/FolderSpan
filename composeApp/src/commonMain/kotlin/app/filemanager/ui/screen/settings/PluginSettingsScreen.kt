package app.filemanager.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.main.pluginwebview.normalizeDebugWidgetHttpUrl
import app.filemanager.ui.state.main.ToolboxPluginState
import app.filemanager.ui.state.settings.SettingsState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class PluginSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val pluginState = koinInject<ToolboxPluginState>()
        val pluginStorageQuotaMb by settingsState.pluginStorageQuotaMb.collectAsState()
        val debugWidgetEnabled by settingsState.debugWidgetEnabled.collectAsState()
        val debugWidgetHttpUrl by settingsState.debugWidgetHttpUrl.collectAsState()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val showEditQuotaDialog = remember { mutableStateOf(false) }
        val showEditDebugUrlDialog = remember { mutableStateOf(false) }
        val pendingDebugUrl = remember { mutableStateOf<String?>(null) }

        suspend fun showMessage(message: String) {
            snackbarHostState.showSnackbar(message)
        }

        fun updateDebugWidgetUrl(url: String) {
            scope.launch {
                pluginState.updateDebugWidgetHttpUrl(url)
                    .onSuccess { result ->
                        val message = if (result.clearedPreviousData) {
                            "已更新开发者模式地址，并清理之前的数据"
                        } else {
                            "已更新开发者模式地址"
                        }
                        showMessage(message)
                    }
                    .onFailure { throwable ->
                        showMessage(throwable.message ?: "更新开发者模式地址失败")
                    }
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("插件") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "存储",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text("插件存储上限") },
                        supportingContent = {
                            Text("当前上限: ${pluginStorageQuotaMb}MB，仅统计插件 data + cache 目录")
                        },
                        trailingContent = {
                            IconButton(onClick = { showEditQuotaDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑插件存储上限")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "开发者模式",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text("启用开发者模式") },
                        supportingContent = {
                            Text("开启后工具箱会新增固定入口，不支持关闭、卸载，仅通过 http:// 地址加载 widget")
                        },
                        trailingContent = {
                            Switch(
                                checked = debugWidgetEnabled,
                                onCheckedChange = settingsState::setDebugWidgetEnabled
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text("开发者模式 HTTP 地址") },
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    if (debugWidgetHttpUrl.isBlank()) "未配置，点击后输入 http:// 地址"
                                    else debugWidgetHttpUrl
                                )
                                Text("修改地址会删除并清理之前调试地址产生的本地数据")
                            }
                        },
                        trailingContent = {
                            IconButton(onClick = { showEditDebugUrlDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑开发者模式 HTTP 地址")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showEditDebugUrlDialog.value = true }
                            .padding(vertical = 4.dp)
                    )
                }
            }
        }

        if (showEditQuotaDialog.value) {
            TextFieldDialog(
                title = "修改插件存储上限",
                label = "容量（MB）",
                initText = pluginStorageQuotaMb.toString(),
                verifyFun = { text ->
                    val quota = text.toIntOrNull()
                    when {
                        text.isBlank() -> Pair(true, "容量不能为空")
                        quota == null -> Pair(true, "请输入有效的数字")
                        quota !in 1..10240 -> Pair(true, "容量范围: 1-10240MB")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditQuotaDialog.value = false
                val quota = text.toIntOrNull() ?: return@TextFieldDialog
                settingsState.setPluginStorageQuotaMb(quota)
            }
        }

        if (showEditDebugUrlDialog.value) {
            TextFieldDialog(
                title = "修改开发者模式 HTTP 地址",
                label = "http:// 地址",
                initText = debugWidgetHttpUrl,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, "地址不能为空")
                        normalizeDebugWidgetHttpUrl(text) == null -> Pair(true, "仅支持有效的 http:// 地址")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditDebugUrlDialog.value = false
                if (text.isBlank()) return@TextFieldDialog
                val normalizedUrl = normalizeDebugWidgetHttpUrl(text) ?: return@TextFieldDialog
                val currentComparableUrl = normalizeDebugWidgetHttpUrl(debugWidgetHttpUrl) ?: debugWidgetHttpUrl.trim()
                if (currentComparableUrl.isNotBlank() && currentComparableUrl != normalizedUrl) {
                    pendingDebugUrl.value = normalizedUrl
                } else {
                    updateDebugWidgetUrl(normalizedUrl)
                }
            }
        }

        pendingDebugUrl.value?.let { nextUrl ->
            AlertDialog(
                onDismissRequest = { pendingDebugUrl.value = null },
                title = { Text("确认修改开发者模式地址") },
                text = {
                    Text("修改开发者模式地址会删除并清理之前该地址产生的本地数据（data、cache、preferences）。是否继续？")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDebugUrl.value = null
                            updateDebugWidgetUrl(nextUrl)
                        }
                    ) {
                        Text("继续")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDebugUrl.value = null }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}
