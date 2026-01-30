package app.filemanager.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.formatFileSize
import app.filemanager.service.webrtc.TransferDirection
import app.filemanager.service.webrtc.TransferProgress
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.WebRtcTestConfig
import app.filemanager.service.webrtc.WebRtcTestController
import app.filemanager.service.webrtc.generateRoomId
import app.filemanager.service.webrtc.isValidRoomId
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.PathUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject
import kotlin.math.roundToInt

/**
 * 设置 -> WebRTC 测试（二级页面）
 */
class WebRtcTestSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val scope = rememberCoroutineScope()
        val controller = remember { WebRtcTestController(scope) }

        val wssUrl by settingsState.webrtcTestWssUrl.collectAsState()
        val roomId by settingsState.webrtcTestRoomId.collectAsState()
        val localId by settingsState.webrtcTestLocalDeviceId.collectAsState()
        val remoteId by settingsState.webrtcTestRemoteDeviceId.collectAsState()

        val connectionStatus by controller.connectionStatus.collectAsState()
        val transfers by controller.transfers.collectAsState()
        val lastError by controller.lastError.collectAsState()
        val availablePeers by controller.availablePeers.collectAsState()
        val suggestedRemoteId by controller.suggestedRemoteId.collectAsState()
        val roomIdValid = remember(roomId) { roomId.isBlank() || isValidRoomId(roomId) }

        var showFileSelector by remember { mutableStateOf(false) }
        val selectedFiles = remember { mutableStateListOf<FileSimpleInfo>() }
        val openPath = remember { PathUtils.getHomePath() }
        var randomSizeGb by remember { mutableStateOf(1f) }
        val randomSizeGbInt = remember(randomSizeGb) { randomSizeGb.roundToInt().coerceIn(1, 10) }
        var unreliableMode by remember { mutableStateOf(false) }

        DisposableEffect(Unit) {
            onDispose { controller.disconnect() }
        }

        LaunchedEffect(suggestedRemoteId) {
            val suggested = suggestedRemoteId
            if (remoteId.isBlank() && !suggested.isNullOrBlank()) {
                settingsState.setWebRtcTestRemoteDeviceId(suggested)
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("WebRTC 测试") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "信令配置",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = wssUrl,
                        onValueChange = settingsState::setWebRtcTestWssUrl,
                        label = { Text("WebSocket 地址") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = roomId,
                        onValueChange = settingsState::setWebRtcTestRoomId,
                        label = { Text("Room ID") },
                        isError = !roomIdValid,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                settingsState.setWebRtcTestRoomId(generateRoomId())
                            }
                        ) {
                            Text("生成 Room ID")
                        }
                    }
                }

                if (!roomIdValid && roomId.isNotBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "Room ID 无效（需 base64url 256-bit）",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = localId,
                        onValueChange = settingsState::setWebRtcTestLocalDeviceId,
                        label = { Text("本地 Device ID") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = remoteId,
                        onValueChange = { value ->
                            settingsState.setWebRtcTestRemoteDeviceId(value)
                            controller.updateRemoteDeviceId(value)
                        },
                        label = { Text("远端 Device ID") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                if (availablePeers.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "在线设备",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    availablePeers.forEach { peer ->
                        val label = peer.name?.takeIf { it.isNotBlank() }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = label ?: "设备")
                                    Text(text = peer.id, style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(
                                    onClick = {
                                        settingsState.setWebRtcTestRemoteDeviceId(peer.id)
                                        controller.updateRemoteDeviceId(peer.id)
                                    }
                                ) {
                                    Text(if (peer.id == remoteId) "已选择" else "使用")
                                }
                            }
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val isConnected = connectionStatus == WebRtcConnectionStatus.Connected
                        val isConnecting = connectionStatus == WebRtcConnectionStatus.Connecting
                        Button(
                            onClick = {
                                if (isConnected || isConnecting) {
                                    controller.disconnect()
                                } else {
                                    controller.connect(
                                        WebRtcTestConfig(
                                            wssUrl = wssUrl,
                                            roomId = roomId,
                                            localDeviceId = localId,
                                            remoteDeviceId = remoteId,
                                            unreliableMode = unreliableMode
                                        )
                                    )
                                }
                            }
                        ) {
                            Text(
                                when {
                                    isConnecting -> "断开"
                                    isConnected -> "断开"
                                    else -> "连接"
                                }
                            )
                        }
                        Text(
                            text = "状态：${connectionStatus.name}",
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                }

                if (!lastError.isNullOrBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "错误：$lastError",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "文件传输",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(onClick = { showFileSelector = true }) {
                            Text("选择并发送文件")
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "随机数据发送",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Text("大小：${randomSizeGbInt} GB")
                        Slider(
                            value = randomSizeGb,
                            onValueChange = { randomSizeGb = it },
                            valueRange = 1f..10f,
                            steps = 8
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("非可靠/无序（仅测速）")
                            Text(
                                text = "ordered=false / maxRetransmits=0，需重新连接生效",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = unreliableMode,
                            onCheckedChange = { unreliableMode = it }
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = {
                                val sizeBytes = randomSizeGbInt.toLong() * 1024L * 1024L * 1024L
                                controller.sendRandomData(sizeBytes)
                            }
                        ) {
                            Text("发送随机数据")
                        }
                    }
                }

                if (transfers.isNotEmpty()) {
                    val items = transfers.values.toList()
                    items.forEach { transfer ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            TransferProgressItem(item = transfer)
                        }
                    }
                }
            }
        }

        if (showFileSelector) {
            AlertDialog(
                onDismissRequest = { showFileSelector = false },
                title = { Text("选择发送文件") },
                text = {
                    FileSelector(
                        openPath = openPath,
                        defaultCheckedFiles = selectedFiles,
                        selectionFilterTypes = arrayOf(FileFilterType.File),
                        onFilesSelected = { files ->
                            selectedFiles.clear()
                            selectedFiles.addAll(files)
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showFileSelector = false
                            controller.sendFiles(selectedFiles.toList())
                            selectedFiles.clear()
                        },
                        enabled = selectedFiles.isNotEmpty()
                    ) {
                        Text("发送")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showFileSelector = false }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}

@Composable
private fun TransferProgressItem(item: TransferProgress) {
    val directionLabel = if (item.direction == TransferDirection.Send) "发送" else "接收"
    val totalText = if (item.totalBytes > 0) item.totalBytes.formatFileSize() else "--"
    val sentText = item.transferredBytes.formatFileSize()
    val speedText = if (item.speedBytesPerSec > 0) "${item.speedBytesPerSec.formatFileSize()}/s" else "--"
    val progress = if (item.totalBytes > 0) {
        (item.transferredBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        1f
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text("$directionLabel：${item.name}")
        androidx.compose.material3.LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
        )
        Text("$sentText / $totalText · $speedText")
        item.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error)
        }
    }
}
