package app.filemanager.ui.components.drawer

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.service.http.server.HttpShareFileServer
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.settings.SettingsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
fun AppDrawerFileShare() {
    val mainState = koinInject<MainState>()
    val fileShareState = koinInject<FileShareState>()
    val settingsState = koinInject<SettingsState>()
    val httpShareFileServer = HttpShareFileServer.getInstance(fileShareState)
    val scope = rememberCoroutineScope()

    // 使用共享状态
    val isServerRunning by fileShareState.isHttpServerRunning.collectAsState()
    val fileSharePort by settingsState.easyFileSharePort.collectAsState()

    // 只有在服务运行时才显示
    if (!isServerRunning) return

    // 关闭服务确认对话框状态
    var showStopServiceDialog by remember { mutableStateOf(false) }
    var isStoppingService by remember { mutableStateOf(false) }

    val allIPAddresses = getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP)
    val address = allIPAddresses.firstOrNull() ?: "localhost"
    val connectedDevicesCount = fileShareState.authorizedLinkShareDevices.size
    val filesCount = fileShareState.files.size

    AppDrawerItem("链接分享", actions = {}) {
        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Share, null) },
            label = {
                Column {
                    Text("$address:$fileSharePort")
                    Text(
                        "分享数量: ${filesCount}个 • 连接: ${connectedDevicesCount}个",
                        style = typography.bodySmall
                    )
                }
            },
            selected = false,
            onClick = {
                mainState.pushScreen(FileShareScreen)
            },
            badge = {
                IconButton(
                    onClick = {
                        showStopServiceDialog = true
                    }
                ) {
                    Icon(
                        Icons.Default.Close,
                        "关闭服务"
                    )
                }
            },
            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
        )
    }

    // 关闭服务确认对话框
    if (showStopServiceDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isStoppingService) {
                    showStopServiceDialog = false
                }
            },
            title = { Text("确认关闭服务") },
            text = { Text("确定要关闭文件共享服务吗？这将断开所有连接的设备。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (isStoppingService) return@TextButton
                        scope.launch {
                            isStoppingService = true
                            try {
                                withContext(Dispatchers.Default) {
                                    httpShareFileServer.stop()
                                }
                                fileShareState.authorizedLinkShareDevices.clear()
                                fileShareState.pendingLinkShareDevices.clear()
                                fileShareState.rejectedLinkShareDevices.clear()
                                showStopServiceDialog = false
                            } finally {
                                isStoppingService = false
                            }
                        }
                    },
                    enabled = !isStoppingService
                ) {
                    if (isStoppingService) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("关闭中...")
                        }
                    } else {
                        Text("关闭服务")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showStopServiceDialog = false },
                    enabled = !isStoppingService
                ) {
                    Text("取消")
                }
            }
        )
    }

    // 添加分隔线
    HorizontalDivider()
}
