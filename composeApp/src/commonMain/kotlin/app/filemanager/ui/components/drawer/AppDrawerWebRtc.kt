package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.service.webrtc.WebRtcConfig
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.buildWebRtcIceServers
import app.filemanager.service.webrtc.isValidRoomId
import app.filemanager.service.webrtc.parseWebRtcConfigValues
import app.filemanager.service.webrtc.parseWebRtcRoomEntries
import app.filemanager.service.webrtc.toRoomChineseLabel
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.settings.SettingsState
import org.koin.compose.koinInject

@Composable
fun AppDrawerWebRtc() {
    val drawerState = koinInject<DrawerState>()
    val settingsState = koinInject<SettingsState>()
    val deviceState = koinInject<DeviceState>()

    val isExpandWebRtc by drawerState.isExpandWebRtc.collectAsState()
    val wssUrl by settingsState.webrtcWssUrl.collectAsState()
    val roomId by settingsState.webrtcRoomId.collectAsState()
    val localDeviceId by settingsState.deviceId.collectAsState()
    val stunUrl by settingsState.webrtcStunUrl.collectAsState()
    val turnUrl by settingsState.webrtcTurnUrl.collectAsState()
    val turnUsername by settingsState.webrtcTurnUsername.collectAsState()
    val turnPassword by settingsState.webrtcTurnPassword.collectAsState()

    val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
    val activeRoomConfig by deviceState.webRtcRoomConfig.collectAsState()
    val lastError by deviceState.webRtcLastError.collectAsState()

    val configuredRoomEntries = remember(wssUrl, roomId) {
        parseWebRtcRoomEntries(wssUrl = wssUrl, roomId = roomId)
    }
    val hostOptions = remember(wssUrl) { parseWebRtcConfigValues(wssUrl).distinct() }
    val roomOptions = remember(roomId) { parseWebRtcConfigValues(roomId).distinct() }

    var selectedHost by rememberSaveable(wssUrl) { mutableStateOf("") }
    var selectedRoom by rememberSaveable(roomId) { mutableStateOf("") }

    LaunchedEffect(hostOptions) {
        if (selectedHost.isBlank() || selectedHost !in hostOptions) {
            selectedHost = hostOptions.firstOrNull().orEmpty()
        }
    }
    LaunchedEffect(roomOptions) {
        if (selectedRoom.isBlank() || selectedRoom !in roomOptions) {
            selectedRoom = roomOptions.firstOrNull().orEmpty()
        }
    }

    val roomConnected = connectionStatus == WebRtcConnectionStatus.Connected
    val roomConnecting = connectionStatus == WebRtcConnectionStatus.Connecting
    val roomBusy = roomConnected || roomConnecting
    val selectedRoomValid = selectedRoom.isBlank() || isValidRoomId(selectedRoom)
    val canConnectSelected = selectedHost.isNotBlank() &&
        selectedRoom.isNotBlank() &&
        selectedRoomValid &&
        localDeviceId.isNotBlank()
    val optionSummary = remember(configuredRoomEntries) {
        buildList {
            if (configuredRoomEntries.hostCount > 0) add("${configuredRoomEntries.hostCount} Host")
            if (configuredRoomEntries.roomCount > 0) add("${configuredRoomEntries.roomCount} Room")
            if (configuredRoomEntries.items.isNotEmpty()) add("${configuredRoomEntries.items.size} 组合")
        }.joinToString(" · ")
    }
    val hasPendingSelection = !roomBusy ||
        selectedHost != activeRoomConfig?.wssUrl ||
        selectedRoom != activeRoomConfig?.roomId

    AppDrawerItem(
        title = "WebRTC",
        actions = {
            Row {
                if (roomBusy || configuredRoomEntries.items.isNotEmpty()) {
                    Icon(
                        imageVector = if (roomBusy) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = if (roomBusy) "离开当前房间" else "加入所选房间",
                        modifier = Modifier
                            .clip(RoundedCornerShape(25.dp))
                            .alpha(if (roomBusy || canConnectSelected) 1f else 0.5f)
                            .clickable(enabled = roomBusy || canConnectSelected) {
                                if (roomBusy) {
                                    deviceState.disconnectWebRtcRoom()
                                } else {
                                    deviceState.connectWebRtcRoom(
                                        buildWebRtcConfig(
                                            wssUrl = selectedHost,
                                            roomId = selectedRoom,
                                            stunUrl = stunUrl,
                                            turnUrl = turnUrl,
                                            turnUsername = turnUsername,
                                            turnPassword = turnPassword
                                        )
                                    )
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
            Text(
                text = "房间状态：${connectionStatus.toRoomChineseLabel()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )

            if (optionSummary.isNotBlank()) {
                Text(
                    text = optionSummary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (roomBusy) {
                WebRtcSummaryLine(
                    label = "当前 Host",
                    value = activeRoomConfig?.wssUrl.orEmpty(),
                    modifier = Modifier.padding(top = 8.dp)
                )
                WebRtcSummaryLine(
                    label = "当前 Room",
                    value = activeRoomConfig?.roomId.orEmpty(),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (hasPendingSelection) {
                WebRtcSummaryLine(
                    label = if (roomBusy) "待加入 Host" else "选择 Host",
                    value = selectedHost,
                    modifier = Modifier.padding(top = 8.dp)
                )
                WebRtcSummaryLine(
                    label = if (roomBusy) "待加入 Room" else "选择 Room",
                    value = selectedRoom,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (hostOptions.size > 1) {
                WebRtcSelectionSection(
                    title = "Host",
                    options = hostOptions,
                    selectedValue = selectedHost,
                    labelForOption = { index, _ -> "Host ${index + 1}" },
                    onSelect = { selectedHost = it },
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            if (roomOptions.size > 1) {
                WebRtcSelectionSection(
                    title = "Room",
                    options = roomOptions,
                    selectedValue = selectedRoom,
                    labelForOption = { index, _ -> "Room ${index + 1}" },
                    onSelect = { selectedRoom = it },
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            Text(
                text = "本机 Device ID：${localDeviceId.ifBlank { "未设置" }}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp)
            )

            if (!selectedRoomValid && selectedRoom.isNotBlank()) {
                Text(
                    text = "所选 Room ID 无效（需 base64url 256-bit）",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (hostOptions.isEmpty() || localDeviceId.isBlank()) {
                Text(
                    text = "Host 或本机 Device ID 未配置，请先在设置页补全 WebRTC 配置。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (roomOptions.isEmpty()) {
                Text(
                    text = "尚未配置 Room ID。",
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
    }
}

@Composable
private fun WebRtcSummaryLine(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = "$label：${value.ifBlank { "未设置" }}",
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun WebRtcSelectionSection(
    title: String,
    options: List<String>,
    selectedValue: String,
    labelForOption: (Int, String) -> String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEachIndexed { index, option ->
                FilterChip(
                    selected = selectedValue == option,
                    onClick = { onSelect(option) },
                    label = { Text(labelForOption(index, option)) }
                )
            }
        }
    }
}

private fun buildWebRtcConfig(
    wssUrl: String,
    roomId: String,
    stunUrl: String,
    turnUrl: String,
    turnUsername: String,
    turnPassword: String
): WebRtcConfig {
    return WebRtcConfig(
        wssUrl = wssUrl,
        roomId = roomId,
        iceServers = buildWebRtcIceServers(
            stunUrl = stunUrl,
            turnUrl = turnUrl,
            turnUsername = turnUsername,
            turnPassword = turnPassword
        ),
        unreliableMode = false
    )
}
