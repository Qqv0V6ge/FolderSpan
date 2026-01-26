package app.filemanager.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.ShareNetwork
import app.filemanager.service.http.server.HttpShareServerMode
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import app.filemanager.utils.parseShareNetworkLink
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
private fun ShareNetworkDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, address: String, password: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    val parsed = remember(address) { parseShareNetworkLink(address) }
    val isError = address.isBlank() || parsed == null
    val resolvedBaseUrl = parsed?.baseUrl.orEmpty()
    val errorMessage = when {
        address.isBlank() -> "链接地址不能为空"
        parsed == null -> "链接地址格式错误"
        else -> ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加链接分享") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    supportingText = {
                        if (name.isBlank() && parsed != null) {
                            Text("留空将使用 ${parsed.hostLabel}")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("链接地址") },
                    isError = isError,
                    supportingText = {
                        if (isError) {
                            Text(errorMessage, color = MaterialTheme.colorScheme.error)
                        } else {
                            Text("将使用 $resolvedBaseUrl")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("访问密码(可选)") },
                    supportingText = {
                        if (password.isBlank() && parsed?.password?.isNotBlank() == true) {
                            Text("检测到链接内密码")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, address, password) },
                enabled = !isError
            ) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

/**
 * 设置 -> 快捷分享（二级页面）
 */
class EasyFileShareSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val networkState = koinInject<NetworkState>()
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
        var showAddShareNetworkDialog by remember { mutableStateOf(false) }
        val shouldShowSharePaths = easyFileShareAutoStart || easyFileShareAutoStartOnOpen
        val shareNetworks by remember {
            derivedStateOf { networkState.entries.filter { item ->  item.network is ShareNetwork } }
        }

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

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "链接分享网络磁盘",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text("添加链接分享地址") },
                        supportingContent = { Text("添加后可在磁盘切换中直接浏览与下载") },
                        trailingContent = {
                            IconButton(onClick = { showAddShareNetworkDialog = true }) {
                                Icon(Icons.Default.Add, contentDescription = "添加")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable { showAddShareNetworkDialog = true }
                    )
                }

                if (shareNetworks.isNotEmpty()) {
                    items(shareNetworks.size) { index ->
                        val entry = shareNetworks[index]
                        val shareNetwork = entry.network as ShareNetwork
                        ListItem(
                            headlineContent = { Text(shareNetwork.name) },
                            supportingContent = { Text(shareNetwork.baseUrl) },
                            trailingContent = {
                                IconButton(onClick = {
                                    scope.launch {
                                        networkState.removeEntry(entry)
                                    }
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "移除")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        )
                    }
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

        if (showAddShareNetworkDialog) {
            ShareNetworkDialog(
                onDismiss = { showAddShareNetworkDialog = false },
                onConfirm = { name, address, password ->
                    val parsed = parseShareNetworkLink(address)
                    if (parsed == null) {
                        scope.launch {
                            snackbarHostState.showSnackbar("链接地址格式错误")
                        }
                        return@ShareNetworkDialog
                    }
                    val resolvedName = name.trim().ifBlank { parsed.hostLabel }
                    val resolvedPassword = password.trim().ifBlank { parsed.password.orEmpty() }
                    val shareNetwork = ShareNetwork(
                        name = resolvedName,
                        baseUrl = parsed.baseUrl,
                        password = resolvedPassword
                    )
                    scope.launch {
                        val duplicated = networkState.entries.filter { item ->
                            val network = item.network
                            network is ShareNetwork && network.protocolId == shareNetwork.protocolId
                        }
                        duplicated.forEach { item ->
                            networkState.removeEntry(item)
                        }
                        networkState.addNetwork(shareNetwork, persist = false)
                    }
                    showAddShareNetworkDialog = false
                }
            )
        }
    }
}
