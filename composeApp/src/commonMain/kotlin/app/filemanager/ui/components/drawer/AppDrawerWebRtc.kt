package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.DeviceType
import app.filemanager.extensions.DeviceIcon
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.DeviceTransportType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.webrtc.SignalingDevice
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.WebRtcPeerSessionDisplayStatus
import app.filemanager.service.webrtc.WebRtcPeerSessionSummary
import app.filemanager.service.webrtc.WebRtcTestConfig
import app.filemanager.service.webrtc.buildWebRtcIceServers
import app.filemanager.service.webrtc.generateRoomId
import app.filemanager.service.webrtc.isValidRoomId
import app.filemanager.service.webrtc.toChineseLabel
import app.filemanager.service.webrtc.toRoomChineseLabel
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.settings.SettingsState
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun AppDrawerWebRtc() {
    val drawerState = koinInject<DrawerState>()
    val settingsState = koinInject<SettingsState>()
    val deviceState = koinInject<DeviceState>()
    val fileState = koinInject<FileState>()

    val isExpandWebRtc by drawerState.isExpandWebRtc.collectAsState()
    val wssUrl by settingsState.webrtcTestWssUrl.collectAsState()
    val roomId by settingsState.webrtcTestRoomId.collectAsState()
    val localDeviceId by settingsState.webrtcTestLocalDeviceId.collectAsState()
    val stunUrl by settingsState.webrtcTestStunUrl.collectAsState()
    val turnUrl by settingsState.webrtcTestTurnUrl.collectAsState()
    val turnUsername by settingsState.webrtcTestTurnUsername.collectAsState()
    val turnPassword by settingsState.webrtcTestTurnPassword.collectAsState()

    val scope = rememberCoroutineScope()

    val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
    val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()
    val lastError by deviceState.webRtcLastError.collectAsState()

    val roomIdValid = remember(roomId) { roomId.isBlank() || isValidRoomId(roomId) }
    val roomConnected = connectionStatus == WebRtcConnectionStatus.Connected
    val roomConnecting = connectionStatus == WebRtcConnectionStatus.Connecting
    val roomBusy = roomConnected || roomConnecting
    val canJoinRoom = roomId.isNotBlank() && roomIdValid && wssUrl.isNotBlank() && localDeviceId.isNotBlank()
    val peerCount = peerSessionStates.size

    AppDrawerItem(
        title = if (peerCount > 0) "WebRTC($peerCount)" else "WebRTC",
        actions = {
            Row {
                Icon(
                    imageVector = if (roomBusy) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = if (roomBusy) "离开房间" else "加入房间",
                    modifier = Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .alpha(if (roomBusy || canJoinRoom) 1f else 0.5f)
                        .clickable(enabled = roomBusy || canJoinRoom) {
                            if (roomBusy) {
                                deviceState.disconnectWebRtcRoom()
                            } else {
                                deviceState.connectWebRtcRoom(
                                    WebRtcTestConfig(
                                        wssUrl = wssUrl,
                                        roomId = roomId,
                                        localDeviceId = localDeviceId,
                                        remoteDeviceId = "",
                                        iceServers = buildWebRtcIceServers(
                                            stunUrl = stunUrl,
                                            turnUrl = turnUrl,
                                            turnUsername = turnUsername,
                                            turnPassword = turnPassword
                                        ),
                                        unreliableMode = false
                                    )
                                )
                            }
                        }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.Autorenew,
                    contentDescription = "生成 Room ID",
                    modifier = Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .alpha(if (roomBusy) 0.5f else 1f)
                        .clickable(enabled = !roomBusy) {
                            settingsState.setWebRtcTestRoomId(generateRoomId())
                        }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (isExpandWebRtc) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (isExpandWebRtc) "收起 WebRTC" else "展开 WebRTC",
                    modifier = Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable { drawerState.updateExpandWebRtc(!isExpandWebRtc) }
                )
            }
        }
    ) {
        if (!isExpandWebRtc) return@AppDrawerItem

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            OutlinedTextField(
                value = roomId,
                onValueChange = settingsState::setWebRtcTestRoomId,
                label = { Text("Room ID") },
                isError = roomId.isNotBlank() && !roomIdValid,
                enabled = !roomBusy,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "Server：$wssUrl",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp)
            )
            Text(
                text = "本机 Device ID：$localDeviceId",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                text = "房间状态：${connectionStatus.toRoomChineseLabel()}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
                color = MaterialTheme.colorScheme.primary
            )

            if (roomBusy) {
                Text(
                    text = "已加入房间时禁止修改 Room ID，如需切换请先离开房间。",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (roomId.isNotBlank() && !roomIdValid) {
                Text(
                    text = "Room ID 无效（需 base64url 256-bit）",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (wssUrl.isBlank() || localDeviceId.isBlank()) {
                Text(
                    text = "Server 地址或本机 Device ID 未配置，请先在设置页补全 WebRTC 测试配置。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (!lastError.isNullOrBlank()) {
                Text(
                    text = "错误：$lastError",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        if (peerSessionStates.isNotEmpty()) {
            peerSessionStates.forEach { peerState ->
                val displayDevice = resolveDisplayDevice(
                    peer = peerState.peer,
                    knownDevices = deviceState.socketDevices
                )
                WebRtcDrawerPeerItem(
                    peerState = peerState,
                    displayDevice = displayDevice,
                    onClick = {
                        when (peerState.status) {
                            WebRtcConnectionStatus.Idle,
                            WebRtcConnectionStatus.Disconnected,
                            WebRtcConnectionStatus.Error -> {
                                deviceState.updateSocketDeviceConnectType(displayDevice, ConnectType.Loading)
                                scope.launch {
                                    try {
                                        deviceState.connect(displayDevice)
                                    } catch (_: Exception) {
                                        deviceState.updateSocketDeviceConnectType(displayDevice, ConnectType.Fail)
                                        fileState.updateDesk(FileProtocol.Local, Local())
                                    }
                                }
                            }

                            WebRtcConnectionStatus.Connecting -> {
                                deviceState.disconnectSocketDevice(displayDevice)
                            }

                            WebRtcConnectionStatus.Connected -> Unit
                        }
                    },
                    onDisconnect = {
                        deviceState.disconnectSocketDevice(displayDevice)
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }
        } else if (roomConnected) {
            Text(
                text = "当前房间暂无其他在线设备",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun WebRtcDrawerPeerItem(
    peerState: WebRtcPeerSessionSummary,
    displayDevice: SocketDevice,
    onClick: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    NavigationDrawerItem(
        icon = {
            if (peerState.status == WebRtcConnectionStatus.Connecting) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            } else {
                displayDevice.type.DeviceIcon()
            }
        },
        badge = {
            when (peerState.displayStatus) {
                WebRtcPeerSessionDisplayStatus.Idle -> Badge { Text("未连接") }
                WebRtcPeerSessionDisplayStatus.WaitingForApproval,
                WebRtcPeerSessionDisplayStatus.IceNegotiating,
                WebRtcPeerSessionDisplayStatus.EstablishingDataChannel -> Badge(
                    containerColor = MaterialTheme.colorScheme.tertiary
                ) { Text(peerState.displayStatus.toChineseLabel()) }
                WebRtcPeerSessionDisplayStatus.Connected -> Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "取消连接",
                    modifier = Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable(onClick = onDisconnect)
                )
                WebRtcPeerSessionDisplayStatus.Disconnected -> Badge { Text("已断开") }
                WebRtcPeerSessionDisplayStatus.Error -> Badge { Text("错误") }
            }
        },
        label = { Text(displayDevice.name) },
        selected = false,
        onClick = onClick,
        modifier = modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
    )
}

private fun resolveDisplayDevice(
    peer: SignalingDevice,
    knownDevices: List<SocketDevice>
): SocketDevice {
    val matchedDevice = knownDevices.firstOrNull { item ->
        item.id == peer.id && item.transportType == DeviceTransportType.WebRtc
    }
    if (matchedDevice != null) {
        return matchedDevice
    }

    return SocketDevice(
        id = peer.id,
        name = peer.name?.takeIf { it.isNotBlank() } ?: peer.id,
        pathSeparator = peer.pathSeparator ?: "/",
        host = peer.host ?: "",
        port = peer.port ?: 0,
        type = parseDeviceType(peer.type) ?: DeviceType.JVM,
        connectType = parseConnectType(peer.connectType) ?: ConnectType.UnConnect,
        transportType = DeviceTransportType.WebRtc
    )
}

private fun parseConnectType(type: String?): ConnectType? {
    if (type.isNullOrBlank()) return null
    return runCatching { ConnectType.valueOf(type) }.getOrNull()
}

private fun parseDeviceType(type: String?): DeviceType? {
    if (type.isNullOrBlank()) return null
    return runCatching { DeviceType.valueOf(type) }.getOrNull()
}
