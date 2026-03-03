package app.filemanager.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.Local
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.components.dialog.PathSelectorDialog
import app.filemanager.ui.state.device.DeviceRoleState
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.PathUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
private fun CryptoKeyDialog(
    initText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initText) }
    var isError by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }

    // 验证函数
    fun validate(input: String): Pair<Boolean, String> {
        return when {
            input.isBlank() -> Pair(true, "密钥不能为空")
            input.length < 8 -> Pair(true, "密钥长度至少8位")
            else -> Pair(false, "")
        }
    }

    // 生成随机字符串函数，默认为AES-256（32位）
    fun generateRandomKey(length: Int = 32): String {
        val charset = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        return (1..length)
            .map { charset.random() }
            .joinToString("")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改加密密钥") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { newText ->
                        text = newText
                        val (error, message) = validate(newText)
                        isError = error
                        errorMessage = message
                    },
                    label = { Text("密钥") },
                    isError = isError,
                    supportingText = if (isError) {
                        { Text(errorMessage, color = MaterialTheme.colorScheme.error) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )

                // 生成随机密钥按钮
                Button(
                    onClick = {
                        text = generateRandomKey(32)
                        val (error, message) = validate(text)
                        isError = error
                        errorMessage = message
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Text("生成随机密钥")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!isError) {
                        onConfirm(text)
                    }
                },
                enabled = !isError && text.isNotBlank()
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
 * 设置 -> 文件共享（二级页面）
 */
class FileShareSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val roleState = koinInject<DeviceRoleState>()
        val snackbarHostState = SnackbarHostState()
        val scope = rememberCoroutineScope()

        val fileShareEnabled by settingsState.fileShareEnabled.collectAsState()
        val fileSharePort by settingsState.fileSharePort.collectAsState()
        val fileShareAutoAuthorizeDeviceConnect by settingsState.fileShareAutoAuthorizeDeviceConnect.collectAsState()
        val fileShareAutoAuthorizeRoleId by settingsState.fileShareAutoAuthorizeRoleId.collectAsState()
        val remoteOpenConfirmEnabled by settingsState.remoteOpenConfirmEnabled.collectAsState()
        val remoteOpenDownloadDirectory by settingsState.remoteOpenDownloadDirectory.collectAsState()
        val displayDownloadDirectory = remoteOpenDownloadDirectory.ifBlank { PathUtils.getCachePath() }
        val autoAuthorizeRoleName = roleState.roles
            .firstOrNull { item -> item.id == fileShareAutoAuthorizeRoleId }
            ?.name
            ?: "游客"

        // 加密设置状态
        val cryptoKey by settingsState.cryptoKey.collectAsState()
        val cryptoAlgorithm by settingsState.cryptoAlgorithm.collectAsState()
        val cryptoKeyAlgorithm by settingsState.cryptoKeyAlgorithm.collectAsState()
        val cryptoKeyDigestAlgorithm by settingsState.cryptoKeyDigestAlgorithm.collectAsState()
        val cryptoIvSize by settingsState.cryptoIvSize.collectAsState()

        val showEditPortDialog = remember { mutableStateOf(false) }

        // 加密参数编辑对话框状态
        val showEditKeyDialog = remember { mutableStateOf(false) }
        val showEditAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditKeyAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditKeyDigestAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditIvSizeDialog = remember { mutableStateOf(false) }
        var showAutoAuthorizeRoleDialog by remember { mutableStateOf(false) }
        var showRemoteOpenDirectorySelector by remember { mutableStateOf(false) }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("文件共享") },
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
                // 启用文件共享开关
                item {
                    ListItem(
                        headlineContent = { Text("启用文件共享") },
                        supportingContent = { Text("开启后可通过网络访问设备文件") },
                        trailingContent = {
                            Switch(
                                checked = fileShareEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        val result = snackbarHostState.showSnackbar(
                                            message = if (enabled) "启用文件共享后需要重启应用才能生效"
                                                      else "关闭文件共享后需要重启应用才能生效",
                                            actionLabel = "确定",
                                            withDismissAction = true,
                                            duration = SnackbarDuration.Long
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            settingsState.setFileShareEnabled(enabled)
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

                // 端口设置
                item {
                    ListItem(
                        headlineContent = { Text("服务端口") },
                        supportingContent = { Text("当前端口: $fileSharePort") },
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

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "自动授权",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("自动授予设备连接权限") },
                        supportingContent = { Text("开启后自动授予设备连接。") },
                        trailingContent = {
                            Switch(
                                checked = fileShareAutoAuthorizeDeviceConnect,
                                onCheckedChange = settingsState::setFileShareAutoAuthorizeDeviceConnect
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("选择角色") },
                        supportingContent = { Text("当前角色：$autoAuthorizeRoleName") },
                        trailingContent = {
                            IconButton(
                                onClick = { showAutoAuthorizeRoleDialog = true },
                                enabled = roleState.roles.isNotEmpty()
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "选择角色")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable(enabled = roleState.roles.isNotEmpty()) {
                                showAutoAuthorizeRoleDialog = true
                            }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "远程文件打开",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("打开前提示") },
                        supportingContent = { Text("打开远程文件前提示需要下载") },
                        trailingContent = {
                            Switch(
                                checked = remoteOpenConfirmEnabled,
                                onCheckedChange = settingsState::setRemoteOpenConfirmEnabled
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("下载目录") },
                        supportingContent = { Text(displayDownloadDirectory) },
                        trailingContent = {
                            IconButton(onClick = { showRemoteOpenDirectorySelector = true }) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = "选择目录")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable { showRemoteOpenDirectorySelector = true }
                    )
                }

                // 加密设置 - 子标题头部
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "加密设置",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                // 加密密钥
                item {
                    ListItem(
                        headlineContent = { Text("加密密钥") },
                        supportingContent = { Text("当前密钥: $cryptoKey") },
                        trailingContent = {
                            IconButton(onClick = { showEditKeyDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑密钥")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 加密算法
                item {
                    ListItem(
                        headlineContent = { Text("加密算法") },
                        supportingContent = { Text("当前算法: $cryptoAlgorithm") },
                        trailingContent = {
                            IconButton(onClick = { showEditAlgorithmDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑算法")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 密钥算法
                item {
                    ListItem(
                        headlineContent = { Text("密钥算法") },
                        supportingContent = { Text("当前算法: $cryptoKeyAlgorithm") },
                        trailingContent = {
                            IconButton(onClick = { showEditKeyAlgorithmDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑密钥算法")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 摘要算法
                item {
                    ListItem(
                        headlineContent = { Text("摘要算法") },
                        supportingContent = { Text("当前算法: $cryptoKeyDigestAlgorithm") },
                        trailingContent = {
                            IconButton(onClick = { showEditKeyDigestAlgorithmDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑摘要算法")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                // 初始化向量大小
                item {
                    ListItem(
                        headlineContent = { Text("初始化向量大小") },
                        supportingContent = { Text("当前大小: $cryptoIvSize 字节") },
                        trailingContent = {
                            IconButton(onClick = { showEditIvSizeDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑IV大小")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
            }
        }

        // 端口编辑对话框
        if (showEditPortDialog.value) {
            TextFieldDialog(
                title = "修改服务端口",
                label = "端口号",
                initText = fileSharePort.toString(),
                verifyFun = { text ->
                    val port = text.toIntOrNull()
                    when {
                        text.isBlank() -> Pair(true, "端口号不能为空")
                        port == null -> Pair(true, "请输入有效的端口号")
                        port !in 10240..65535 -> Pair(true, "端口号范围: 10240-65535")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditPortDialog.value = false
                val port = text.toIntOrNull()
                if (port != null && port in 10240..65535) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "端口设置需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setFileSharePort(port)
                        }
                    }
                }
            }
        }

        // 加密密钥编辑对话框
        if (showEditKeyDialog.value) {
            CryptoKeyDialog(
                initText = cryptoKey,
                onDismiss = {
                    showEditKeyDialog.value = false
                },
                onConfirm = { text ->
                    showEditKeyDialog.value = false
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "密钥修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKey(text)
                        }
                    }
                }
            )
        }

        if (showAutoAuthorizeRoleDialog) {
            val initialRoleId = roleState.roles.firstOrNull { item -> item.id == fileShareAutoAuthorizeRoleId }?.id
            var selectedRoleId by remember(fileShareAutoAuthorizeRoleId, roleState.roles.size) {
                mutableStateOf(initialRoleId)
            }
            AlertDialog(
                title = { Text("选择设备角色") },
                text = {
                    Column {
                        Text("请选择自动授权设备连接时使用的角色：")
                        Spacer(modifier = Modifier.height(16.dp))

                        roleState.roles.forEach { role ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedRoleId = role.id },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedRoleId == role.id,
                                    onClick = { selectedRoleId = role.id }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(role.name)
                            }
                        }
                        if (roleState.roles.isEmpty()) {
                            Text("暂无可用角色，请先到设备角色页面添加角色")
                        }
                    }
                },
                onDismissRequest = {},
                confirmButton = {
                    TextButton(
                        onClick = {
                            val roleId = selectedRoleId ?: return@TextButton
                            settingsState.setFileShareAutoAuthorizeRoleId(roleId)
                            showAutoAuthorizeRoleDialog = false
                        },
                        enabled = selectedRoleId != null
                    ) {
                        Text("确认")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAutoAuthorizeRoleDialog = false }) {
                        Text("取消")
                    }
                }
            )
        }

        // 加密算法编辑对话框
        if (showEditAlgorithmDialog.value) {
            TextFieldDialog(
                title = "修改加密算法",
                label = "算法",
                initText = cryptoAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, "算法不能为空")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "算法修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoAlgorithm(text)
                        }
                    }
                }
            }
        }

        // 密钥算法编辑对话框
        if (showEditKeyAlgorithmDialog.value) {
            TextFieldDialog(
                title = "修改密钥算法",
                label = "密钥算法",
                initText = cryptoKeyAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, "密钥算法不能为空")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditKeyAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "密钥算法修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKeyAlgorithm(text)
                        }
                    }
                }
            }
        }

        // 摘要算法编辑对话框
        if (showEditKeyDigestAlgorithmDialog.value) {
            TextFieldDialog(
                title = "修改摘要算法",
                label = "摘要算法",
                initText = cryptoKeyDigestAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, "摘要算法不能为空")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditKeyDigestAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "摘要算法修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKeyDigestAlgorithm(text)
                        }
                    }
                }
            }
        }

        // 初始化向量大小编辑对话框
        if (showEditIvSizeDialog.value) {
            TextFieldDialog(
                title = "修改初始化向量大小",
                label = "IV大小（字节）",
                initText = cryptoIvSize.toString(),
                verifyFun = { text ->
                    val size = text.toIntOrNull()
                    when {
                        text.isBlank() -> Pair(true, "IV大小不能为空")
                        size == null -> Pair(true, "请输入有效的数字")
                        size !in 8..32 -> Pair(true, "IV大小范围: 8-32字节")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditIvSizeDialog.value = false
                val size = text.toIntOrNull()
                if (size != null && size in 8..32) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "IV大小修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoIvSize(size)
                        }
                    }
                }
            }
        }

        if (showRemoteOpenDirectorySelector) {
            PathSelectorDialog(
                deskType = Local(),
                openPath = displayDownloadDirectory,
                onDismiss = { showRemoteOpenDirectorySelector = false },
                onConfirm = { selected ->
                    showRemoteOpenDirectorySelector = false
                    if (selected != null) {
                        settingsState.setRemoteOpenDownloadDirectory(selected.path)
                    }
                }
            )
        }
    }
}
