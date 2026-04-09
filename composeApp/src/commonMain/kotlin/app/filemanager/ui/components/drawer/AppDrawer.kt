package app.filemanager.ui.components.drawer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.filemanager.PlatformType
import app.filemanager.extensions.DeviceIcon
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.screen.device.DeviceScreen
import app.filemanager.ui.screen.file.filter.FileFilterScreen
import app.filemanager.ui.screen.file.share.FileShareSettingsScreen
import app.filemanager.ui.screen.main.NotificationScreen
import app.filemanager.ui.screen.main.ToolboxScreen
import app.filemanager.ui.screen.settings.SettingsScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.DrawerState as MainDrawerState
import app.filemanager.ui.state.main.HomeState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.NotificationState
import app.filemanager.ui.state.main.TaskState
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDrawer() {
    val mainState = koinInject<MainState>()
    val taskState = koinInject<TaskState>()
    val drawerState = koinInject<MainDrawerState>()
    val deviceState = koinInject<DeviceState>()
    val fileState = koinInject<FileState>()
    val homeState = koinInject<HomeState>()
    val notificationState = koinInject<NotificationState>()
    val isDeviceAdd by deviceState.isDeviceAdd.collectAsState()
    val isShowDevice by drawerState.isShowDevice.collectAsState()
    val isShowWebRtc by drawerState.isShowWebRtc.collectAsState()
    val isShowNetwork by drawerState.isShowNetwork.collectAsState()
    val isShowSync by drawerState.isShowSync.collectAsState()

    val scope = rememberCoroutineScope()
    val revision = notificationState.revision
    val unreadCount = remember(revision) {
        notificationState.notifications.count { item -> !item.isRead && item.shouldShowInBell() }
    }
    val clipboardOpenState = rememberClipboardOpenState(fileState, homeState, scope)

    ModalDrawerSheet {
        TopAppBar(
            title = { Text("FileManager") },
            navigationIcon = {
                IconButton({}) {
                    PlatformType.DeviceIcon()
                }
            },
            actions = {
                IconButton({
                    mainState.pushScreen(NotificationScreen())
                }) {
                    BadgedBox(badge = {
                        if (unreadCount > 0) {
                            Badge { Text(unreadCount.toString()) }
                        }
                    }) {
                        Icon(Icons.Default.Notifications, null)
                    }
                }

                MoreOptionsDropdown(mainState, onOpenFromClipboard = clipboardOpenState::openFromClipboard)
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent
            )
        )
        HorizontalDivider()
        LazyColumn {
            item {
                NavigationDrawerItem(
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("工具箱") },
                    selected = false,
                    shape = RoundedCornerShape(0.dp),
                    onClick = { mainState.pushScreen(ToolboxScreen()) },
                    badge = { Icon(Icons.Default.ChevronRight, contentDescription = null) }
                )
            }
            item { HorizontalDivider() }
            if (taskState.tasks.isNotEmpty()) {
                item { AppDrawerTask() }
                item { HorizontalDivider() }
            }
            item { AppDrawerBookmark() }
            item { HorizontalDivider() }
            if (isShowDevice) {
                item { AppDrawerDevice() }
                item { HorizontalDivider() }
            }
            if (isShowWebRtc) {
                item { AppDrawerWebRtc() }
                item { HorizontalDivider() }
            }
            // 展示文件共享服务状态
            item { AppDrawerFileShare() }
            item { AppDrawerShare() }
            if (isShowNetwork) {
                item { AppDrawerNetwork() }
            }
            if (isShowNetwork || isShowSync) {
                item { HorizontalDivider() }
            }
            if (isShowSync) {
                item { AppDrawerSync() }
            }
        }
    }

    if (isDeviceAdd) {
        val allIPAddresses = getAllIPAddresses(
            type = SocketClientIPEnum.ALL
        )
        TextFieldDialog(
            "添加设备", label = "IP地址 或 IP地址:端口",
            verifyFun = { text ->
                if (text.isEmpty()) {
                    Pair(true, "请输入IP地址 或 IP地址:端口")
                } else {
                    if (allIPAddresses.any { item -> text.indexOf(item) == 0 }) {
                        Pair(true, "禁止使用本地地址")
                    } else {
                        val regex = Regex(
                            """^(([0-9]{1,3}\.){3}[0-9]{1,3}|\[([a-fA-F0-9:]+)\])(:([0-9]{1,5}))?$"""
                        )
                        if (regex.matches(text)) {
                            Pair(false, "")
                        } else {
                            Pair(true, "请输入正确的IP地址 或 IP地址:端口")
                        }
                    }
                }
            }
        ) { item ->
            if (item.isEmpty()) {
                deviceState.updateDeviceAdd(false)
                return@TextFieldDialog
            }

            val ip: String
            var port: String? = null

            if (item.startsWith("[")) {
                val rightBracketIndex = item.indexOf(']')
                if (rightBracketIndex != -1) {
                    // 截取完整的 IPv6 地址部分，如 [2001:db8::1]
                    ip = item.take(rightBracketIndex + 1)
                    // 检查是否存在端口部分
                    if (rightBracketIndex + 1 < item.length && item[rightBracketIndex + 1] == ':') {
                        port = item.substring(rightBracketIndex + 2)
                    }
                } else {
                    // 若没有找到 ']'，则默认为整串都是 IP；也可根据需要进行异常处理
                    ip = item
                }
            } else {
                // 普通情况（如 IPv4 或不带中括号的 IPv6），用冒号分割
                val parts = item.split(":")
                ip = parts[0]
                if (parts.size > 1) {
                    port = parts[1]
                }
            }

            deviceState.updateDeviceAdd(false)

            scope.launch(Dispatchers.Default) {
                try {
                    val socketDevice =
                        deviceState.pingDevice(ip, (port ?: SettingsUtils.fileShare.getPort()).toString().toInt())
                    socketDevice?.let { device ->
                        deviceState.connect(device)
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                }
            }
        }
    }

    if (clipboardOpenState.showDialog) {
        ClipboardPathDialog(
            candidates = clipboardOpenState.candidates,
            onSelect = clipboardOpenState::selectCandidate,
            onDismiss = clipboardOpenState::dismissDialog
        )
    }
}

@Composable
private fun MoreOptionsDropdown(
    mainState: MainState,
    onOpenFromClipboard: () -> Unit
) {
    Box {
        var showDropdownMenu by remember { mutableStateOf(false) }

        IconButton(onClick = { showDropdownMenu = true }) {
            Icon(Icons.Default.Settings, contentDescription = "更多选项")
        }

        DropdownMenu(
            expanded = showDropdownMenu,
            onDismissRequest = { showDropdownMenu = false }
        ) {
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.GridView, null) },
                text = { Text("过滤类型") },
                onClick = {
                    mainState.pushScreen(FileFilterScreen())
                    showDropdownMenu = false
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.Devices, null) },
                text = { Text("设备") },
                onClick = {
                    mainState.pushScreen(DeviceScreen())
                    showDropdownMenu = false
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.Share, null) },
                text = { Text("分享") },
                onClick = {
                    mainState.pushScreen(FileShareSettingsScreen())
                    showDropdownMenu = false
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.ContentPaste, null) },
                text = { Text("从剪贴板打开") },
                onClick = {
                    onOpenFromClipboard()
                    showDropdownMenu = false
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.Settings, null) },
                text = { Text("设置") },
                onClick = {
                    mainState.pushScreen(SettingsScreen())
                    showDropdownMenu = false
                }
            )
        }
    }
}
