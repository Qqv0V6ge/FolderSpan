package app.filemanager.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.crash.exitApp
import app.filemanager.data.main.Local
import app.filemanager.ui.components.dialog.DeviceRoleSelectionDialog
import app.filemanager.ui.components.dialog.PathSelectorDialog
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.model.buildDeviceRoleOptionsUiState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.device.DeviceRoleState
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.PathUtils
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 设置 -> 文件共享（二级页面）
 */
class FileShareSettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val roleState = koinInject<DeviceRoleState>()
        val snackbarHostState = remember { SnackbarHostState() }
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

        val showEditPortDialog = remember { mutableStateOf(false) }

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
                item(span = { GridItemSpan(maxLineSpan) }) {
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
                item(span = { GridItemSpan(maxLineSpan) }) {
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
                        port !in 1024..65535 -> Pair(true, "端口号范围: 1024-65535")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditPortDialog.value = false
                val port = text.toIntOrNull()
                if (port != null && port in 1024..65535) {
                    scope.launch {
                        settingsState.setFileSharePort(port)
                        val result = snackbarHostState.showSnackbar(
                            message = "端口已更新，是否立即关闭应用？",
                            actionLabel = "关闭",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            exitApp()
                        }
                    }
                }
            }
        }

        if (showAutoAuthorizeRoleDialog) {
            val initialRoleId = roleState.roles.firstOrNull { item -> item.id == fileShareAutoAuthorizeRoleId }?.id
            val roleOptions = buildDeviceRoleOptionsUiState(roleState.roles)
            var selectedRoleId by remember(fileShareAutoAuthorizeRoleId, roleState.roles.size) {
                mutableStateOf(initialRoleId)
            }
            DeviceRoleSelectionDialog(
                prompt = "请选择自动授权设备连接时使用的角色：",
                roleOptions = roleOptions,
                selectedRoleId = selectedRoleId,
                onRoleSelect = { roleId -> selectedRoleId = roleId },
                onConfirm = {
                    val roleId = selectedRoleId ?: return@DeviceRoleSelectionDialog
                    settingsState.setFileShareAutoAuthorizeRoleId(roleId)
                    showAutoAuthorizeRoleDialog = false
                },
                onCancel = { showAutoAuthorizeRoleDialog = false },
                onDismissRequest = {},
                emptyHint = "暂无可用角色，请先到设备角色页面添加角色"
            )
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
