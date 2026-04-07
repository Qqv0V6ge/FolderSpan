package app.filemanager.ui.screen.webrtc

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.webrtc.WebRtcRoomProfile
import app.filemanager.data.main.webrtc.isBusy
import app.filemanager.data.main.webrtc.matchesActiveConfig
import app.filemanager.data.main.webrtc.toWebRtcConfig
import app.filemanager.exception.EmptyDataException
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.toRoomChineseLabel
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.WebRtcRoomState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class WebRtcRoomManageScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val roomState = koinInject<WebRtcRoomState>()
        val deviceState = koinInject<DeviceState>()
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }

        val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
        val activeConfig by deviceState.webRtcRoomConfig.collectAsState()
        val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()
        val lastError by deviceState.webRtcLastError.collectAsState()

        var pendingConnectRoom by remember { mutableStateOf<WebRtcRoomProfile?>(null) }
        var pendingDeleteRoom by remember { mutableStateOf<WebRtcRoomProfile?>(null) }

        LaunchedEffect(Unit) {
            roomState.loadPersisted()
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("WebRTC 房间") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { navigator.push(WebRtcRoomEditScreen()) },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("新增房间") }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                exception = if (roomState.rooms.isEmpty()) EmptyDataException() else null,
                floatingActionButtonPadding = GridListFabPadding
            ) {
                items(
                    count = roomState.rooms.size,
                    key = { index -> roomState.rooms[index].id }
                ) { index ->
                    val room = roomState.rooms[index]
                    val isActiveRoom = room.matchesActiveConfig(activeConfig)
                    WebRtcRoomListContent(
                        room = room,
                        connectionStatus = connectionStatus,
                        isActiveRoom = isActiveRoom,
                        deviceCount = if (isActiveRoom) peerSessionStates.size else 0,
                        lastError = if (isActiveRoom) lastError else null,
                        onEdit = { navigator.push(WebRtcRoomEditScreen(room)) },
                        onDelete = { pendingDeleteRoom = room },
                        onClick = {
                            if (isActiveRoom && connectionStatus.isBusy()) {
                                scope.launch {
                                    val result = snackbarHostState.showSnackbar(
                                        message = "已连接 \"${room.name}\"",
                                        actionLabel = "断开"
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        deviceState.disconnectWebRtcRoom()
                                    }
                                }
                            } else {
                                pendingConnectRoom = room
                            }
                        }
                    )
                }
            }
        }

        pendingConnectRoom?.let { room ->
            AlertDialog(
                onDismissRequest = { pendingConnectRoom = null },
                title = { Text("连接房间") },
                text = {
                    Text(
                        buildString {
                            append("是否连接“")
                            append(room.name)
                            append("”？")
                            append('\n')
                            append('\n')
                            append("信令：")
                            append(room.wssUrl)
                            append('\n')
                            append("Room ID：")
                            append(room.roomId)
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingConnectRoom = null
                            deviceState.connectWebRtcRoom(room.toWebRtcConfig())
                        }
                    ) {
                        Text("连接")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingConnectRoom = null }) {
                        Text("取消")
                    }
                }
            )
        }

        pendingDeleteRoom?.let { room ->
            AlertDialog(
                onDismissRequest = { pendingDeleteRoom = null },
                title = { Text("删除房间") },
                text = { Text("确认删除“${room.name}”吗？") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDeleteRoom = null
                            scope.launch {
                                if (room.matchesActiveConfig(activeConfig) && connectionStatus.isBusy()) {
                                    deviceState.disconnectWebRtcRoom()
                                }
                                roomState.deleteRoom(room.id)
                                snackbarHostState.showSnackbar("已删除 \"${room.name}\"")
                            }
                        }
                    ) {
                        Text("删除")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteRoom = null }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}

@Composable
private fun WebRtcRoomListContent(
    room: WebRtcRoomProfile,
    connectionStatus: WebRtcConnectionStatus,
    isActiveRoom: Boolean,
    deviceCount: Int,
    lastError: String?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val connectionLabel = when {
        isActiveRoom -> connectionStatus.toRoomChineseLabel()
        !room.roomIdValid -> "配置异常"
        else -> "未连接"
    }
    val supportText = buildString {
        append(room.wssUrl)
        append('\n')
        append("Room：")
        append(room.roomId)
        append('\n')
        append("设备数：")
        append(deviceCount)
        if (!lastError.isNullOrBlank()) {
            append('\n')
            append("错误：")
            append(lastError)
        }
    }

    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = ListItemDefaults.colors(
            containerColor = if (isActiveRoom) {
                colorScheme.secondaryContainer
            } else {
                colorScheme.surface
            },
            headlineColor = if (isActiveRoom) {
                colorScheme.onSecondaryContainer
            } else {
                colorScheme.onSurface
            },
            supportingColor = if (isActiveRoom) {
                colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
            } else {
                colorScheme.outline
            }
        ),
        overlineContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(connectionLabel)
                if (isActiveRoom) {
                    Text("在线 ${deviceCount} 台")
                }
            }
        },
        headlineContent = {
            Text(
                text = room.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Text(
                text = supportText,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            var menuExpanded by remember(room.id) { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "更多")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("编辑") },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Edit, contentDescription = null)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("删除") },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                            leadingIcon = {
                                Icon(Icons.Outlined.Delete, contentDescription = null)
                            }
                        )
                    }
                }
            }
        }
    )
}
