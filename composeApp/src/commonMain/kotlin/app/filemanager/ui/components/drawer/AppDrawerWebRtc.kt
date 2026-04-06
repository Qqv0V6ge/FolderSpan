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
import app.filemanager.service.webrtc.WebRtcRoomEntry
import app.filemanager.service.webrtc.WebRtcPeerSessionDisplayStatus
import app.filemanager.service.webrtc.WebRtcPeerSessionSummary
import app.filemanager.service.webrtc.WebRtcConfig
import app.filemanager.service.webrtc.buildEntryKey
import app.filemanager.service.webrtc.buildWebRtcIceServers
import app.filemanager.service.webrtc.parseWebRtcRoomEntries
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
    val wssUrl by settingsState.webrtcWssUrl.collectAsState()
    val roomId by settingsState.webrtcRoomId.collectAsState()
    val localDeviceId by settingsState.webrtcLocalDeviceId.collectAsState()
    val stunUrl by settingsState.webrtcStunUrl.collectAsState()
    val turnUrl by settingsState.webrtcTurnUrl.collectAsState()
    val turnUsername by settingsState.webrtcTurnUsername.collectAsState()
    val turnPassword by settingsState.webrtcTurnPassword.collectAsState()

    val scope = rememberCoroutineScope()

    val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
    val activeRoomConfig by deviceState.webRtcRoomConfig.collectAsState()
    val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()
    val lastError by deviceState.webRtcLastError.collectAsState()

    val configuredRoomEntries = remember(wssUrl, roomId) {
        parseWebRtcRoomEntries(wssUrl = wssUrl, roomId = roomId)
    }
    val roomConnected = connectionStatus == WebRtcConnectionStatus.Connected
    val roomConnecting = connectionStatus == WebRtcConnectionStatus.Connecting
    val roomBusy = roomConnected || roomConnecting
    val singleRoomEntry = configuredRoomEntries.items.singleOrNull()
    val canJoinSingleRoom = singleRoomEntry?.let { entry ->
        canJoinRoomEntry(entry = entry, localDeviceId = localDeviceId, pairingError = configuredRoomEntries.pairingError)
    } == true
    val peerCount = peerSessionStates.size
    val activeRoomEntryKey = activeRoomConfig?.let { config ->
        buildEntryKey(wssUrl = config.wssUrl, roomId = config.roomId)
    }

    AppDrawerItem(
        title = if (peerCount > 0) "WebRTC($peerCount)" else "WebRTC",
        actions = {
            Row {
                if (roomBusy || singleRoomEntry != null) {
                    Icon(
                        imageVector = if (roomBusy) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = if (roomBusy) "离开当前房间" else "加入房间",
                        modifier = Modifier
                            .clip(RoundedCornerShape(25.dp))
                            .alpha(if (roomBusy || canJoinSingleRoom) 1f else 0.5f)
                            .clickable(enabled = roomBusy || canJoinSingleRoom) {
                                if (roomBusy) {
                                    deviceState.disconnectWebRtcRoom()
                                } else {
                                    singleRoomEntry?.let { entry ->
                                        deviceState.connectWebRtcRoom(
                                            entry.toWebRtcConfig(
                                                localDeviceId = localDeviceId,
                                                stunUrl = stunUrl,
                                                turnUrl = turnUrl,
                                                turnUsername = turnUsername,
                                                turnPassword = turnPassword
                                            )
                                        )
                                    }
                                }
                            }
                    )
                    Spacer(Modifier.width(8.dp))
                }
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
            if (configuredRoomEntries.items.size > 1) {
                Text(
                    text = "已配置 ${configuredRoomEntries.items.size} 个 WebRTC 入口",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth()
                )
                activeRoomConfig?.let { config ->
                    Text(
                        text = "当前 Room ID：${config.roomId.ifBlank { "未设置" }}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Text(
                        text = "当前 Server：${config.wssUrl.ifBlank { "未设置" }}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                } ?: Text(
                    text = "当前未加入任何房间",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else {
                Text(
                    text = "Room ID：${(activeRoomConfig?.roomId ?: singleRoomEntry?.roomId).orEmpty().ifBlank { "未设置" }}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Server：${(activeRoomConfig?.wssUrl ?: singleRoomEntry?.wssUrl).orEmpty().ifBlank { "未设置" }}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            Text(
                text = if (configuredRoomEntries.items.size > 1) {
                    if (roomBusy) {
                        "点击下方其他入口会切换当前房间；多个 Server / Room ID 按设置页中的顺序配对。"
                    } else {
                        "支持在设置页使用逗号或分号分隔多个 Server / Room ID，然后在下方选择加入。"
                    }
                } else if (roomBusy) {
                    "当前房间已加入。如需修改入口，请前往设置页调整配置。"
                } else {
                    "WebRTC 入口配置在设置页维护。"
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                text = "本机 Device ID：${localDeviceId.ifBlank { "未设置" }}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                text = "房间状态：${connectionStatus.toRoomChineseLabel()}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
                color = MaterialTheme.colorScheme.primary
            )

            configuredRoomEntries.pairingError?.let { pairingError ->
                Text(
                    text = pairingError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (roomId.isNotBlank() && !configuredRoomEntries.allRoomIdsValid) {
                Text(
                    text = if (configuredRoomEntries.invalidRoomIds.size > 1) {
                        "存在 ${configuredRoomEntries.invalidRoomIds.size} 个无效 Room ID（需 base64url 256-bit）"
                    } else {
                        "Room ID 无效（需 base64url 256-bit）"
                    },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (wssUrl.isBlank() || localDeviceId.isBlank()) {
                Text(
                    text = "Server 地址或本机 Device ID 未配置，请先在设置页补全 WebRTC 配置。",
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

        if (configuredRoomEntries.items.size > 1) {
            configuredRoomEntries.items.forEach { entry ->
                val isActiveEntry = roomBusy && activeRoomEntryKey == entry.entryKey
                WebRtcDrawerRoomEntryItem(
                    entry = entry,
                    enabled = canJoinRoomEntry(
                        entry = entry,
                        localDeviceId = localDeviceId,
                        pairingError = configuredRoomEntries.pairingError
                    ) || isActiveEntry,
                    isActive = isActiveEntry,
                    onClick = {
                        if (isActiveEntry) {
                            deviceState.disconnectWebRtcRoom()
                        } else {
                            deviceState.connectWebRtcRoom(
                                entry.toWebRtcConfig(
                                    localDeviceId = localDeviceId,
                                    stunUrl = stunUrl,
                                    turnUrl = turnUrl,
                                    turnUsername = turnUsername,
                                    turnPassword = turnPassword
                                )
                            )
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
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
private fun WebRtcDrawerRoomEntryItem(
    entry: WebRtcRoomEntry,
    enabled: Boolean,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    NavigationDrawerItem(
        icon = {
            Icon(
                imageVector = if (isActive) Icons.Default.Stop else Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.alpha(if (enabled) 1f else 0.5f)
            )
        },
        badge = {
            when {
                isActive -> Badge { Text("当前") }
                !entry.roomIdValid -> Badge { Text("无效") }
            }
        },
        label = {
            Column {
                Text("房间 ${entry.index + 1}：${entry.roomId.ifBlank { "未设置" }}")
                Text(
                    text = "Server：${entry.wssUrl.ifBlank { "未设置" }}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        selected = isActive,
        onClick = {
            if (enabled) {
                onClick()
            }
        },
        modifier = modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
    )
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

private fun canJoinRoomEntry(
    entry: WebRtcRoomEntry,
    localDeviceId: String,
    pairingError: String?
): Boolean {
    return pairingError.isNullOrBlank() &&
        entry.wssUrl.isNotBlank() &&
        entry.roomId.isNotBlank() &&
        entry.roomIdValid &&
        localDeviceId.isNotBlank()
}

private fun WebRtcRoomEntry.toWebRtcConfig(
    localDeviceId: String,
    stunUrl: String,
    turnUrl: String,
    turnUsername: String,
    turnPassword: String
): WebRtcConfig {
    return WebRtcConfig(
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
}
