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
import app.filemanager.service.http.server.HttpShareServerMode
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 设置 -> 快捷分享（二级页面）
 */
class EasyFileShareSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val snackbarHostState = SnackbarHostState()
        val scope = rememberCoroutineScope()

        val easyFileSharePort by settingsState.easyFileSharePort.collectAsState()
        val easyFileShareAutoStart by settingsState.easyFileShareAutoStart.collectAsState()
        val easyFileShareAutoStartOnOpen by settingsState.easyFileShareAutoStartOnOpen.collectAsState()
        val easyFileShareSharePaths by settingsState.easyFileShareSharePaths.collectAsState()
        val easyFileShareAutoApprove by settingsState.easyFileShareAutoApprove.collectAsState()
        val easyFileSharePasswordAccess by settingsState.easyFileSharePasswordAccess.collectAsState()
        val easyFileShareEncryption by settingsState.easyFileShareEncryption.collectAsState()
        val easyFileShareHideFile by settingsState.easyFileShareHideFile.collectAsState()
        val easyFileShareAutoAuthorizeSameDevice by settingsState.easyFileShareAutoAuthorizeSameDevice.collectAsState()
        val easyFileShareAutoStopOnExit by settingsState.easyFileShareAutoStopOnExit.collectAsState()
        val easyFileShareTapToSend by settingsState.easyFileShareTapToSend.collectAsState()
        val easyFileShareDeviceHideFile by settingsState.easyFileShareDeviceHideFile.collectAsState()
        val easyFileShareServerMode by settingsState.easyFileShareServerMode.collectAsState()
        val easyFileShareAllowDeviceShare by settingsState.easyFileShareAllowDeviceShare.collectAsState()

        var showEditPortDialog = remember { mutableStateOf(false) }
        var showSharePathSelector by remember { mutableStateOf(false) }
        var showServerModeMenu by remember { mutableStateOf(false) }
        val shouldShowSharePaths = easyFileShareAutoStart || easyFileShareAutoStartOnOpen

        LaunchedEffect(shouldShowSharePaths) {
            if (!shouldShowSharePaths) {
                showSharePathSelector = false
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("快捷分享") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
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
                // 链接方式分享 - 子标题头部
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "链接方式分享",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                // 端口设置
                item {
                    ListItem(
                        headlineContent = { Text("服务端口") },
                        supportingContent = { Text("当前端口: $easyFileSharePort") },
                        trailingContent = {
                            IconButton(onClick = { showEditPortDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑端口")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 启动模式
                item {
                    ListItem(
                        headlineContent = { Text("启动模式") },
                        supportingContent = { Text("选择链接分享的服务启动模式") },
                        trailingContent = {
                            Box {
                                TextButton(onClick = { showServerModeMenu = true }) {
                                    val modeLabel = when (easyFileShareServerMode) {
                                        HttpShareServerMode.Route -> "路由"
                                        HttpShareServerMode.WebSocket -> "WebSocket"
                                    }
                                    Text(modeLabel)
                                }
                                DropdownMenu(
                                    expanded = showServerModeMenu,
                                    onDismissRequest = { showServerModeMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("路由") },
                                        onClick = {
                                            settingsState.setEasyFileShareServerMode(HttpShareServerMode.Route)
                                            showServerModeMenu = false
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("WebSocket") },
                                        onClick = {
                                            settingsState.setEasyFileShareServerMode(HttpShareServerMode.WebSocket)
                                            showServerModeMenu = false
                                        }
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable { showServerModeMenu = true }
                    )
                }

                // 自动启动开关
                item {
                    ListItem(
                        headlineContent = { Text("自动启动") },
                        supportingContent = { Text("应用启动时自动启动快捷分享服务") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareAutoStart,
                                onCheckedChange = { enabled ->
                                    if (enabled && easyFileShareAutoStartOnOpen) {
                                        settingsState.setEasyFileShareAutoStartOnOpen(false)
                                    }
                                    settingsState.setEasyFileShareAutoStart(enabled)
                                    if (enabled) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                message = "自动启动将在重启应用后生效",
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    }
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                if (shouldShowSharePaths) {
                    // 默认分享路径
                    item {
                        ListItem(
                            headlineContent = { Text("默认分享路径") },
                            supportingContent = {
                                if (easyFileShareSharePaths.isEmpty()) {
                                    Text("未选择默认分享路径（自动启动将失效）")
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        easyFileShareSharePaths.forEach { path ->
                                            Text(path, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            },
                            trailingContent = {
                                IconButton(onClick = { showSharePathSelector = true }) {
                                    Icon(Icons.Filled.Edit, contentDescription = "编辑默认分享路径")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { showSharePathSelector = true }
                        )
                    }
                }

                // 打开页面自动启动
                item {
                    ListItem(
                        headlineContent = { Text("打开页面自动启动") },
                        supportingContent = { Text("进入快捷分享页面时自动启动服务（与\"自动启动\"互斥）") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareAutoStartOnOpen,
                                onCheckedChange = { enabled ->
                                    if (enabled && easyFileShareAutoStart) {
                                        settingsState.setEasyFileShareAutoStart(false)
                                    }
                                    settingsState.setEasyFileShareAutoStartOnOpen(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 离开页面自动关闭服务
                item {
                    ListItem(
                        headlineContent = { Text("关闭页面自动关闭服务") },
                        supportingContent = { Text("离开分享页面时自动停止快捷分享服务") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareAutoStopOnExit,
                                onCheckedChange = { enabled ->
                                    settingsState.setEasyFileShareAutoStopOnExit(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 默认自动允许开关
                item {
                    ListItem(
                        headlineContent = { Text("默认自动允许") },
                        supportingContent = { Text("设置\"自动允许\"选项的默认状态（与密码访问互斥）") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareAutoApprove,
                                onCheckedChange = { enabled ->
                                    if (enabled) {
                                        if (easyFileSharePasswordAccess) {
                                            // 如果要启用自动允许，先关闭密码访问
                                            settingsState.setEasyFileSharePasswordAccess(false)
                                        }
                                        if (easyFileShareAutoAuthorizeSameDevice) {
                                            // 自动允许与同设备自动授权互斥
                                            settingsState.setEasyFileShareAutoAuthorizeSameDevice(false)
                                        }
                                    }
                                    settingsState.setEasyFileShareAutoApprove(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 默认同设备自动授权开关
                item {
                    ListItem(
                        headlineContent = { Text("默认同设备自动允许") },
                        supportingContent = { Text("开启后，同一设备的重复访问将直接自动允许（与自动允许互斥）") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareAutoAuthorizeSameDevice,
                                onCheckedChange = { enabled ->
                                    if (enabled && easyFileShareAutoApprove) {
                                        settingsState.setEasyFileShareAutoApprove(false)
                                    }
                                    settingsState.setEasyFileShareAutoAuthorizeSameDevice(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 默认密码访问开关
                item {
                    ListItem(
                        headlineContent = { Text("默认密码访问") },
                        supportingContent = { Text("设置\"密码访问\"选项的默认状态（与自动允许互斥）") },
                        trailingContent = {
                            Switch(
                                checked = easyFileSharePasswordAccess,
                                onCheckedChange = { enabled ->
                                    if (enabled && easyFileShareAutoApprove) {
                                        // 如果要启用密码访问，先关闭自动允许
                                        settingsState.setEasyFileShareAutoApprove(false)
                                    }
                                    settingsState.setEasyFileSharePasswordAccess(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 默认加密开关
                item {
                    ListItem(
                        headlineContent = { Text("默认启用加密") },
                        supportingContent = { Text("设置\"加密\"选项的默认状态") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareEncryption,
                                onCheckedChange = { enabled ->
                                    settingsState.setEasyFileShareEncryption(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 默认隐藏文件开关
                item {
                    ListItem(
                        headlineContent = { Text("默认允许访问隐藏文件") },
                        supportingContent = { Text("设置是否默认允许访问隐藏文件和文件夹") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareHideFile,
                                onCheckedChange = { enabled ->
                                    settingsState.setEasyFileShareHideFile(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 分享到其他设备 - 子标题头部
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "分享到其他设备",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                // 允许其他设备分享给我
                item {
                    ListItem(
                        headlineContent = { Text("允许其他设备分享给我") },
                        supportingContent = { Text("关闭后，未保存设备的分享请求将自动拒绝") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareAllowDeviceShare,
                                onCheckedChange = { enabled ->
                                    settingsState.setEasyFileShareAllowDeviceShare(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 点击设备即发送
                item {
                    ListItem(
                        headlineContent = { Text("点击设备即发送") },
                        supportingContent = { Text("开启后点击目标设备会立即发起文件发送，无需二次确认发送文件") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareTapToSend,
                                onCheckedChange = { enabled ->
                                    settingsState.setEasyFileShareTapToSend(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 默认隐藏文件开关（分享到其他设备）
                item {
                    ListItem(
                        headlineContent = { Text("设备默认允许隐藏文件") },
                        supportingContent = { Text("分享到其他设备时是否允许访问隐藏文件和文件夹") },
                        trailingContent = {
                            Switch(
                                checked = easyFileShareDeviceHideFile,
                                onCheckedChange = { enabled ->
                                    settingsState.setEasyFileShareDeviceHideFile(enabled)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
            }
        }

        if (shouldShowSharePaths && showSharePathSelector) {
            val presetShareFiles = remember(easyFileShareSharePaths) {
                easyFileShareSharePaths.mapNotNull { item ->  FileUtils.getFile(item).getOrNull() }
            }
            var selectedFiles by remember(presetShareFiles) { mutableStateOf(presetShareFiles) }

            AlertDialog(
                onDismissRequest = { showSharePathSelector = false },
                title = { Text("选择默认分享路径") },
                text = {
                    FileSelector(
                        openPath = PathUtils.getHomePath(),
                        defaultCheckedFiles = selectedFiles,
                        onFilesSelected = { files ->
                            selectedFiles = files
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            settingsState.setEasyFileShareSharePaths(selectedFiles.map { item ->  item.path })
                            showSharePathSelector = false
                        }
                    ) {
                        Text("完成")
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(
                            onClick = {
                                selectedFiles = emptyList()
                                settingsState.setEasyFileShareSharePaths(emptyList())
                                showSharePathSelector = false
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "默认分享路径已清空",
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            }
                        ) {
                            Text("清空")
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { showSharePathSelector = false }) {
                            Text("取消")
                        }
                    }
                }
            )
        }

        // 端口编辑对话框
        if (showEditPortDialog.value) {
            TextFieldDialog(
                title = "修改服务端口",
                label = "端口号",
                initText = easyFileSharePort.toString(),
                verifyFun = { text ->
                    val port = text.toIntOrNull()
                    when {
                        text.isBlank() -> Pair(true, "端口号不能为空")
                        port == null -> Pair(true, "请输入有效的端口号")
                        port !in 1024..65535 -> Pair(true, "端口号范围: 1024-65535")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditPortDialog.value = false
                val port = text.toIntOrNull()
                if (port != null && port in 1024..65535) {
                    settingsState.setEasyFileSharePort(port)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            message = "端口已更新",
                            duration = SnackbarDuration.Short
                        )
                    }
                }
            }
        }
    }
}
