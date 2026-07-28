package com.folderspan.ui.components.drawer

import strings.AppStrings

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
import com.folderspan.service.http.server.HttpShareFileServer
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.ui.screen.file.share.FileShareScreen
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.settings.SettingsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private const val FILE_SHARE_ADDRESS_REFRESH_INTERVAL_MS = 10_000L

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

    val isDrawerExpanded by mainState.isExpandDrawer.collectAsState()

    // 关闭服务确认对话框状态
    var showStopServiceDialog by remember { mutableStateOf(false) }
    var isStoppingService by remember { mutableStateOf(false) }

    val address by produceState(
        initialValue = "localhost",
        key1 = isDrawerExpanded,
    ) {
        if (!isDrawerExpanded) return@produceState
        while (isActive) {
            value = withContext(Dispatchers.Default) {
                getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP).firstOrNull() ?: "localhost"
            }
            delay(FILE_SHARE_ADDRESS_REFRESH_INTERVAL_MS)
        }
    }
    val connectedDevicesCount = fileShareState.authorizedLinkShareDevices.size
    val filesCount = fileShareState.files.size

    AppDrawerItem(AppStrings.ui_link_sharing, actions = {}) {
        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Share, null) },
            label = {
                Column {
                    Text("$address:$fileSharePort")
                    Text(
                        AppStrings.ui_number_shares_arg0_connections_arg1.format(arg0 = (filesCount).toString(), arg1 = (connectedDevicesCount).toString()),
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
                        AppStrings.ui_close_service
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
            title = { Text(AppStrings.ui_confirm_close_service) },
            text = { Text(AppStrings.ui_you_sure_you_want_turn_off_file_sharing_service) },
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
                                fileShareState.clearLinkShareRuntimeAuthorizations()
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
                            Text(AppStrings.ui_closed)
                        }
                    } else {
                        Text(AppStrings.ui_close_service)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showStopServiceDialog = false },
                    enabled = !isStoppingService
                ) {
                    Text(AppStrings.ui_cancel)
                }
            }
        )
    }

    // 添加分隔线
    HorizontalDivider()
}
