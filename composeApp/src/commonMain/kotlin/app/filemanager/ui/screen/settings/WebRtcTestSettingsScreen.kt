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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.formatFileSize
import app.filemanager.service.webrtc.TransferDirection
import app.filemanager.service.webrtc.TransferProgress
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.buildWebRtcIceServers
import app.filemanager.service.webrtc.WebRtcPeerSessionSummary
import app.filemanager.service.webrtc.WebRtcTestConfig
import app.filemanager.service.webrtc.generateRoomId
import app.filemanager.service.webrtc.isValidRoomId
import app.filemanager.ui.components.dialog.WebRtcFileSelectorDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.DeviceState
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
        val deviceState = koinInject<DeviceState>()

        val wssUrl by settingsState.webrtcTestWssUrl.collectAsState()
        val roomId by settingsState.webrtcTestRoomId.collectAsState()
        val localId by settingsState.webrtcTestLocalDeviceId.collectAsState()
        val remoteId by settingsState.webrtcTestRemoteDeviceId.collectAsState()
        val stunUrl by settingsState.webrtcTestStunUrl.collectAsState()
        val turnUrl by settingsState.webrtcTestTurnUrl.collectAsState()
        val turnUsername by settingsState.webrtcTestTurnUsername.collectAsState()
        val turnPassword by settingsState.webrtcTestTurnPassword.collectAsState()

        val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
        val transfers by deviceState.webRtcTransfers.collectAsState()
        val lastError by deviceState.webRtcLastError.collectAsState()
        val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()
        val selectedTransferPeerId by deviceState.webRtcSelectedTransferPeerId.collectAsState()
        val suggestedRemoteId by deviceState.webRtcSuggestedRemoteId.collectAsState()
        val roomIdValid = remember(roomId) { roomId.isBlank() || isValidRoomId(roomId) }

        var showFileSelector by remember { mutableStateOf(false) }
        val selectedFiles = remember { mutableStateListOf<FileSimpleInfo>() }
        val openPath = remember { PathUtils.getHomePath() }
        var randomSizeGb by remember { mutableStateOf(1f) }
        val randomSizeGbInt = remember(randomSizeGb) { randomSizeGb.roundToInt().coerceIn(1, 10) }
        var unreliableMode by remember { mutableStateOf(false) }

        LaunchedEffect(suggestedRemoteId) {
            val suggested = suggestedRemoteId
            if (remoteId.isBlank() && !suggested.isNullOrBlank()) {
                settingsState.setWebRtcTestRemoteDeviceId(suggested)
                deviceState.updateWebRtcRemoteDeviceId(suggested)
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
                            deviceState.updateWebRtcRemoteDeviceId(value)
                        },
                        label = { Text("远端 Device ID") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "ICE 配置",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = stunUrl,
                        onValueChange = settingsState::setWebRtcTestStunUrl,
                        label = { Text("STUN URL") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = turnUrl,
                        onValueChange = settingsState::setWebRtcTestTurnUrl,
                        label = { Text("TURN URL") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = turnUsername,
                        onValueChange = settingsState::setWebRtcTestTurnUsername,
                        label = { Text("TURN 用户名") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = turnPassword,
                        onValueChange = settingsState::setWebRtcTestTurnPassword,
                        label = { Text("TURN 密码") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true
                    )
                }

                if (peerSessionStates.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "在线设备 / Peer 会话",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    peerSessionStates.forEach { peerState ->
                        val peer = peerState.peer
                        val peerRoomConnected = peerState.status == WebRtcConnectionStatus.Connected
                        val peerRoomConnecting = peerState.status == WebRtcConnectionStatus.Connecting
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            PeerSessionListItem(
                                peerState = peerState,
                                selectedTransferPeerId = selectedTransferPeerId,
                                onSelectTarget = {
                                    settingsState.setWebRtcTestRemoteDeviceId(peer.id)
                                    deviceState.updateWebRtcRemoteDeviceId(peer.id)
                                },
                                onToggleConnection = {
                                    if (peerRoomConnected || peerRoomConnecting) {
                                        deviceState.disconnectWebRtcPeer(peer.id)
                                    } else {
                                        deviceState.connectWebRtcPeer(peer.id)
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                        }
                    }
                } else if (connectionStatus == WebRtcConnectionStatus.Connected) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "当前房间暂无其他在线设备",
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall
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
                        val roomConnected = connectionStatus == WebRtcConnectionStatus.Connected
                        val roomConnecting = connectionStatus == WebRtcConnectionStatus.Connecting
                        Button(
                            onClick = {
                                if (roomConnected || roomConnecting) {
                                    deviceState.disconnectWebRtcRoom()
                                } else {
                                    deviceState.connectWebRtcRoom(
                                        WebRtcTestConfig(
                                            wssUrl = wssUrl,
                                            roomId = roomId,
                                            localDeviceId = localId,
                                            remoteDeviceId = remoteId,
                                            iceServers = buildWebRtcIceServers(
                                                stunUrl = stunUrl,
                                                turnUrl = turnUrl,
                                                turnUsername = turnUsername,
                                                turnPassword = turnPassword
                                            ),
                                            unreliableMode = unreliableMode
                                        )
                                    )
                                }
                            }
                        ) {
                            Text(if (roomConnected || roomConnecting) "离开房间" else "加入房间")
                        }
                        Text(
                            text = "房间状态：${connectionStatus.toChineseLabel()}",
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    val targetText = selectedTransferPeerId ?: remoteId.ifBlank { "未选择" }
                    Text(
                        text = "当前发送目标：$targetText",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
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
                                text = "maxRetransmits=0，需重新连接生效",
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
                                deviceState.sendWebRtcRandomData(sizeBytes)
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
            WebRtcFileSelectorDialog(
                openPath = openPath,
                initialSelectedFiles = selectedFiles,
                onConfirm = { files ->
                    showFileSelector = false
                    deviceState.sendWebRtcFiles(files)
                    selectedFiles.clear()
                },
                onDismiss = { showFileSelector = false }
            )
        }
    }
}

@Composable
private fun PeerSessionListItem(
    peerState: WebRtcPeerSessionSummary,
    selectedTransferPeerId: String?,
    onSelectTarget: () -> Unit,
    onToggleConnection: () -> Unit,
    modifier: Modifier = Modifier
) {
    val peer = peerState.peer
    val label = peer.name?.takeIf { it.isNotBlank() } ?: "设备"
    val isConnected = peerState.status == WebRtcConnectionStatus.Connected
    val isConnecting = peerState.status == WebRtcConnectionStatus.Connecting
    val roleTags = buildList {
        if (peerState.isPreferredPeer) add("首选")
        if (peerState.isSelectedTarget || selectedTransferPeerId == peer.id) add("目标")
        if (peerState.isOfferer) add("offerer")
    }

    ListItem(
        headlineContent = { Text(label) },
        overlineContent = {
            if (roleTags.isNotEmpty()) {
                Text(roleTags.joinToString(" · "))
            }
        },
        supportingContent = {
            Text(
                buildPeerSummaryText(
                    peerState = peerState
                )
            )
        },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onSelectTarget) {
                    Text(if (peerState.isSelectedTarget) "目标中" else "设为目标")
                }
                TextButton(onClick = onToggleConnection) {
                    Text(if (isConnected || isConnecting) "断开" else "连接")
                }
            }
        },
        modifier = modifier
    )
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
        item.peerId?.let { peerId ->
            Text(
                text = "设备：${item.peerName?.takeIf { it.isNotBlank() } ?: peerId}",
                style = MaterialTheme.typography.bodySmall
            )
        }
        LinearProgressIndicator(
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

private fun WebRtcConnectionStatus.toChineseLabel(): String {
    return when (this) {
        WebRtcConnectionStatus.Idle -> "未连接"
        WebRtcConnectionStatus.Connecting -> "连接中"
        WebRtcConnectionStatus.Connected -> "已连接"
        WebRtcConnectionStatus.Disconnected -> "已断开"
        WebRtcConnectionStatus.Error -> "错误"
    }
}

private fun buildPeerSummaryText(
    peerState: WebRtcPeerSessionSummary
): String {
    val tags = mutableListOf<String>()
    tags += "ID=${peerState.peer.id}"
    tags += "会话=${peerState.status.toChineseLabel()}"
    peerState.peer.type?.takeIf { it.isNotBlank() }?.let { type ->
        tags += "类型=$type"
    }
    return tags.joinToString(" · ")
}
