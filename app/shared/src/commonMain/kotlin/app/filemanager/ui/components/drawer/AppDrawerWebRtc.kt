package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.webrtc.matchesActiveConfig
import app.filemanager.service.webrtc.models.WebRtcConnectionStatus
import app.filemanager.service.webrtc.models.toRoomChineseLabel
import app.filemanager.ui.screen.webrtc.WebRtcRoomDevicesScreen
import app.filemanager.ui.screen.webrtc.WebRtcRoomEditScreen
import app.filemanager.ui.screen.webrtc.WebRtcRoomManageScreen
import app.filemanager.ui.screen.webrtc.WebRtcRoomSourceBadge
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.WebRtcRoomState
import org.koin.compose.koinInject

@Composable
fun AppDrawerWebRtc() {
    val mainState = koinInject<MainState>()
    val roomState = koinInject<WebRtcRoomState>()
    val drawerState = koinInject<DrawerState>()
    val deviceState = koinInject<DeviceState>()

    val isExpandWebRtc by drawerState.isExpandWebRtc.collectAsState()
    val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
    val activeRoomConfig by deviceState.webRtcRoomConfig.collectAsState()
    val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()

    LaunchedEffect(Unit) {
        roomState.loadPersisted()
    }

    val activeRoom = roomState.rooms.firstOrNull { item -> item.matchesActiveConfig(activeRoomConfig) }
    val pinnedRooms = roomState.rooms.filter { item ->
        item.pinned && !item.matchesActiveConfig(activeRoomConfig)
    }
    val isConnecting = connectionStatus == WebRtcConnectionStatus.Connecting
    val roomName = activeRoom?.name ?: "当前房间"
    val roomSummary = when (connectionStatus) {
        WebRtcConnectionStatus.Connected,
        WebRtcConnectionStatus.Connecting -> "${peerSessionStates.size}台设备"
        else -> connectionStatus.toRoomChineseLabel()
    }

    AppDrawerItem(
        "WebRTC",
        actions = {
            Row {
                Icon(
                    Icons.Default.Add,
                    null,
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(WebRtcRoomEditScreen()) }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Settings,
                    null,
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(WebRtcRoomManageScreen()) }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (isExpandWebRtc) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    null,
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable { drawerState.updateExpandWebRtc(!isExpandWebRtc) }
                )
            }
        }
    ) {
        if (!isExpandWebRtc) return@AppDrawerItem

        if (activeRoomConfig != null) {
            NavigationDrawerItem(
                icon = {
                    if (isConnecting) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    } else {
                        Icon(Icons.Default.Link, contentDescription = null)
                    }
                },
                label = {
                    WebRtcDrawerLabel(
                        title = roomName,
                        subtitle = roomSummary,
                        source = activeRoom?.source
                    )
                },
                selected = false,
                badge = {
                    if (isConnecting) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.tertiary
                        ) {
                            Text("连接中")
                        }
                    } else {
                        Icon(
                            Icons.Default.Close,
                            "断开连接",
                            Modifier
                                .clip(RoundedCornerShape(25.dp))
                                .clickable { deviceState.disconnectWebRtcRoom() }
                        )
                    }
                },
                onClick = { mainState.pushScreen(WebRtcRoomDevicesScreen()) },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }

        if (pinnedRooms.isNotEmpty()) {
            if (activeRoomConfig != null) {
                Spacer(Modifier.height(6.dp))
            }

            pinnedRooms.forEach { room ->
                NavigationDrawerItem(
                    icon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                    label = {
                        WebRtcDrawerLabel(
                            title = room.name,
                            subtitle = room.wssUrl,
                            source = room.source
                        )
                    },
                    badge = { Badge { Text("未连接") } },
                    selected = false,
                    onClick = { deviceState.connectWebRtcRoom(room) },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
            }
        }
    }
}

@Composable
private fun WebRtcDrawerLabel(
    title: String,
    subtitle: String,
    source: app.filemanager.data.main.webrtc.WebRtcRoomSource? = null
) {
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            source?.let { WebRtcRoomSourceBadge(it) }
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
