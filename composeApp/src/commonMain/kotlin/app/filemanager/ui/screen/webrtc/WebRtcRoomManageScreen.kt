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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetState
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
import app.filemanager.service.webrtc.WebRtcConfig
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.toRoomChineseLabel
import app.filemanager.ui.components.filter.FilterOptionChip
import app.filemanager.ui.components.filter.FilterSectionCard
import app.filemanager.ui.components.filter.FilterSheetFrame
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
        val filterSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        val connectionStatus by deviceState.webRtcConnectionStatus.collectAsState()
        val activeConfig by deviceState.webRtcRoomConfig.collectAsState()
        val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()
        val lastError by deviceState.webRtcLastError.collectAsState()

        var pendingConnectRoom by remember { mutableStateOf<WebRtcRoomProfile?>(null) }
        var pendingDeleteRoom by remember { mutableStateOf<WebRtcRoomProfile?>(null) }
        var showFilterSheet by remember { mutableStateOf(false) }
        var searchQuery by remember { mutableStateOf("") }
        var searchDraft by remember { mutableStateOf("") }
        var connectionFilter by remember { mutableStateOf(WebRtcRoomConnectionFilter.All) }
        var connectionFilterDraft by remember { mutableStateOf(WebRtcRoomConnectionFilter.All) }
        var pinFilter by remember { mutableStateOf(WebRtcRoomPinFilter.All) }
        var pinFilterDraft by remember { mutableStateOf(WebRtcRoomPinFilter.All) }

        val keyword = searchQuery.trim()
        val activeFilterCount =
            (if (searchQuery.isNotBlank()) 1 else 0) +
                (if (connectionFilter != WebRtcRoomConnectionFilter.All) 1 else 0) +
                (if (pinFilter != WebRtcRoomPinFilter.All) 1 else 0)
        val hasActiveFilter = activeFilterCount > 0
        val filteredRooms = roomState.rooms.filter { room ->
            val matchesSearch = if (keyword.isBlank()) {
                true
            } else {
                room.name.contains(keyword, ignoreCase = true) ||
                    room.wssUrl.contains(keyword, ignoreCase = true)
            }
            val isConnectedRoom = room.matchesConnectedState(activeConfig, connectionStatus)
            val matchesConnection = when (connectionFilter) {
                WebRtcRoomConnectionFilter.All -> true
                WebRtcRoomConnectionFilter.Connected -> isConnectedRoom
                WebRtcRoomConnectionFilter.Unconnected -> !isConnectedRoom
            }
            val matchesPin = when (pinFilter) {
                WebRtcRoomPinFilter.All -> true
                WebRtcRoomPinFilter.Pinned -> room.pinned
                WebRtcRoomPinFilter.Unpinned -> !room.pinned
            }
            matchesSearch && matchesConnection && matchesPin
        }

        fun openFilterSheet() {
            searchDraft = searchQuery
            connectionFilterDraft = connectionFilter
            pinFilterDraft = pinFilter
            showFilterSheet = true
        }

        fun resetFilters() {
            searchQuery = ""
            searchDraft = ""
            connectionFilter = WebRtcRoomConnectionFilter.All
            connectionFilterDraft = WebRtcRoomConnectionFilter.All
            pinFilter = WebRtcRoomPinFilter.All
            pinFilterDraft = WebRtcRoomPinFilter.All
        }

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
                    },
                    actions = {
                        if (hasActiveFilter) {
                            FilledTonalIconButton(onClick = { openFilterSheet() }) {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = "搜索与筛选房间，当前${activeFilterCount}个条件"
                                )
                            }
                        } else {
                            IconButton(onClick = { openFilterSheet() }) {
                                Icon(Icons.Default.Search, contentDescription = "搜索与筛选房间")
                            }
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
                exception = if (filteredRooms.isEmpty()) EmptyDataException() else null,
                floatingActionButtonPadding = GridListFabPadding
            ) {
                items(
                    count = filteredRooms.size,
                    key = { index -> filteredRooms[index].id }
                ) { index ->
                    val room = filteredRooms[index]
                    val isActiveRoom = room.matchesActiveConfig(activeConfig)
                    val isConnectedRoom = isActiveRoom && connectionStatus.isBusy()
                    WebRtcRoomListContent(
                        room = room,
                        connectionStatus = connectionStatus,
                        isActiveRoom = isActiveRoom,
                        isConnectedRoom = isConnectedRoom,
                        deviceCount = if (isActiveRoom) peerSessionStates.size else 0,
                        lastError = if (isActiveRoom) lastError else null,
                        onEdit = { navigator.push(WebRtcRoomEditScreen(room)) },
                        onDelete = { pendingDeleteRoom = room },
                        onTogglePinned = {
                            scope.launch {
                                roomState.togglePinned(room.id)
                            }
                        },
                        onOpenDevices = { navigator.push(WebRtcRoomDevicesScreen()) },
                        onDisconnect = { deviceState.disconnectWebRtcRoom() },
                        onClick = {
                            if (isConnectedRoom) {
                                navigator.push(WebRtcRoomDevicesScreen())
                            } else {
                                pendingConnectRoom = room
                            }
                        }
                    )
                }
            }
        }

        if (showFilterSheet) {
            WebRtcRoomFilterSheet(
                sheetState = filterSheetState,
                searchQuery = searchDraft,
                onSearchQueryChange = { searchDraft = it },
                connectionFilter = connectionFilterDraft,
                onConnectionFilterChange = { connectionFilterDraft = it },
                pinFilter = pinFilterDraft,
                onPinFilterChange = { pinFilterDraft = it },
                activeFilterCount = activeFilterCount,
                onApply = {
                    searchQuery = searchDraft.trim()
                    connectionFilter = connectionFilterDraft
                    pinFilter = pinFilterDraft
                    showFilterSheet = false
                },
                onDismissRequest = { showFilterSheet = false },
                onReset = { resetFilters() }
            )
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
    isConnectedRoom: Boolean,
    deviceCount: Int,
    lastError: String?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTogglePinned: () -> Unit,
    onOpenDevices: () -> Unit,
    onDisconnect: () -> Unit,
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
        leadingContent = if (room.pinned) {
            {
                Icon(
                    imageVector = Icons.Default.PushPin,
                    contentDescription = "置顶",
                    tint = colorScheme.primary
                )
            }
        } else {
            null
        },
        overlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                            text = { Text(if (room.pinned) "取消置顶" else "置顶") },
                            onClick = {
                                menuExpanded = false
                                onTogglePinned()
                            },
                            leadingIcon = {
                                Icon(Icons.Default.PushPin, contentDescription = null)
                            }
                        )
                        if (isConnectedRoom) {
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
                                text = { Text("设备") },
                                onClick = {
                                    menuExpanded = false
                                    onOpenDevices()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Devices, contentDescription = null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("关闭") },
                                onClick = {
                                    menuExpanded = false
                                    onDisconnect()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Close, contentDescription = null)
                                }
                            )
                        } else {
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
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WebRtcRoomFilterSheet(
    sheetState: SheetState,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    connectionFilter: WebRtcRoomConnectionFilter,
    onConnectionFilterChange: (WebRtcRoomConnectionFilter) -> Unit,
    pinFilter: WebRtcRoomPinFilter,
    onPinFilterChange: (WebRtcRoomPinFilter) -> Unit,
    activeFilterCount: Int,
    onApply: () -> Unit,
    onDismissRequest: () -> Unit,
    onReset: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState
    ) {
        FilterSheetFrame(
            activeFilterCount = activeFilterCount,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            searchPlaceholder = "搜索房间名或 WebSocket 地址",
            onReset = onReset,
            onApply = onApply
        ) {
            FilterSectionCard(
                title = "连接状态",
                icon = Icons.Default.Link
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WebRtcRoomConnectionFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = connectionFilter == option,
                            label = option.label,
                            onClick = { onConnectionFilterChange(option) }
                        )
                    }
                }
            }

            FilterSectionCard(
                title = "置顶状态",
                icon = Icons.Default.PushPin
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WebRtcRoomPinFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = pinFilter == option,
                            label = option.label,
                            onClick = { onPinFilterChange(option) }
                        )
                    }
                }
            }
        }
    }
}

private enum class WebRtcRoomConnectionFilter(val label: String) {
    All("全部"),
    Connected("已连接"),
    Unconnected("未连接")
}

private enum class WebRtcRoomPinFilter(val label: String) {
    All("全部"),
    Pinned("已置顶"),
    Unpinned("未置顶")
}

private fun WebRtcRoomProfile.matchesConnectedState(
    activeConfig: WebRtcConfig?,
    connectionStatus: WebRtcConnectionStatus
): Boolean {
    return matchesActiveConfig(activeConfig) && connectionStatus.isBusy()
}
