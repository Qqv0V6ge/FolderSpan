package app.filemanager.ui.screen.webrtc

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.webrtc.WebRtcRoomProfile
import app.filemanager.data.main.webrtc.WebRtcRoomSource
import app.filemanager.data.main.webrtc.isBusy
import app.filemanager.data.main.webrtc.matchesActiveConfig
import app.filemanager.service.webrtc.models.WebRtcConfig
import app.filemanager.service.webrtc.models.WebRtcConnectionStatus
import app.filemanager.service.webrtc.models.toRoomChineseLabel
import app.filemanager.ui.components.filter.FilterOptionChip
import app.filemanager.ui.components.filter.FilterSectionCard
import app.filemanager.ui.components.filter.FilterSheetFrame
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.WebRtcRoomState
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private val WebRtcRoomIdSetSaver = listSaver<Set<Long>, Long>(
    save = { ids -> ids.toList() },
    restore = { values -> values.toSet() }
)

class WebRtcRoomManageScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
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
        var pendingBatchDelete by rememberSaveable { mutableStateOf(false) }
        var showFilterSheet by rememberSaveable { mutableStateOf(false) }
        var searchQuery by rememberSaveable { mutableStateOf("") }
        var searchDraft by rememberSaveable { mutableStateOf("") }
        var connectionFilter by rememberSaveable { mutableStateOf(WebRtcRoomConnectionFilter.All) }
        var connectionFilterDraft by rememberSaveable { mutableStateOf(WebRtcRoomConnectionFilter.All) }
        var pinFilter by rememberSaveable { mutableStateOf(WebRtcRoomPinFilter.All) }
        var pinFilterDraft by rememberSaveable { mutableStateOf(WebRtcRoomPinFilter.All) }
        var sourceFilter by rememberSaveable { mutableStateOf(WebRtcRoomSourceFilter.All) }
        var sourceFilterDraft by rememberSaveable { mutableStateOf(WebRtcRoomSourceFilter.All) }
        var selectionMode by rememberSaveable { mutableStateOf(false) }
        var selectedRoomIds by rememberSaveable(stateSaver = WebRtcRoomIdSetSaver) {
            mutableStateOf(emptySet())
        }

        val keyword = searchQuery.trim()
        val activeFilterCount =
            (if (searchQuery.isNotBlank()) 1 else 0) +
                (if (connectionFilter != WebRtcRoomConnectionFilter.All) 1 else 0) +
                (if (pinFilter != WebRtcRoomPinFilter.All) 1 else 0) +
                (if (sourceFilter != WebRtcRoomSourceFilter.All) 1 else 0)
        val hasActiveFilter = activeFilterCount > 0
        val filteredRooms = roomState.rooms.filter { room ->
            val matchesSearch = webRtcRoomMatchesSearch(
                name = room.name,
                wssUrl = room.wssUrl,
                roomId = room.roomId,
                source = room.source,
                keyword = keyword
            )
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
            val matchesSource = sourceFilter.matches(room.source)
            matchesSearch && matchesConnection && matchesPin && matchesSource
        }
        val filteredRoomIds = filteredRooms.map { room -> room.id }.toSet()
        val selectedRooms = filteredRooms.filter { room -> room.id in selectedRoomIds }
        val allVisibleSelected = filteredRoomIds.isNotEmpty() && selectedRoomIds.size == filteredRoomIds.size

        fun openFilterSheet() {
            searchDraft = searchQuery
            connectionFilterDraft = connectionFilter
            pinFilterDraft = pinFilter
            sourceFilterDraft = sourceFilter
            showFilterSheet = true
        }

        fun clearSelection() {
            selectionMode = false
            selectedRoomIds = emptySet()
        }

        fun toggleSelection(id: Long) {
            val updatedSelection = if (id in selectedRoomIds) {
                selectedRoomIds - id
            } else {
                selectedRoomIds + id
            }
            selectedRoomIds = updatedSelection
        }

        fun resetFilters() {
            searchQuery = ""
            searchDraft = ""
            connectionFilter = WebRtcRoomConnectionFilter.All
            connectionFilterDraft = WebRtcRoomConnectionFilter.All
            pinFilter = WebRtcRoomPinFilter.All
            pinFilterDraft = WebRtcRoomPinFilter.All
            sourceFilter = WebRtcRoomSourceFilter.All
            sourceFilterDraft = WebRtcRoomSourceFilter.All
        }

        suspend fun performBatchPinned(pinned: Boolean) {
            val updated = roomState.setPinned(selectedRoomIds, pinned)
            clearSelection()
            snackbarHostState.showSnackbar(
                when {
                    updated > 0 && pinned -> "已置顶 $updated 项"
                    updated > 0 -> "已取消置顶 $updated 项"
                    pinned -> "所选房间已全部置顶"
                    else -> "所选房间已全部取消置顶"
                }
            )
        }

        LaunchedEffect(Unit) {
            roomState.loadPersisted()
        }

        LaunchedEffect(filteredRoomIds, selectionMode) {
            if (!selectionMode) return@LaunchedEffect
            val previousSelection = selectedRoomIds
            val updatedSelection = previousSelection.filter { id -> id in filteredRoomIds }.toSet()
            if (updatedSelection != previousSelection) {
                selectedRoomIds = updatedSelection
            }
            if (previousSelection.isNotEmpty() && updatedSelection.isEmpty()) {
                selectionMode = false
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (selectionMode) {
                                "已选 ${selectedRoomIds.size} 项"
                            } else {
                                "WebRTC 房间"
                            }
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectionMode) {
                                clearSelection()
                            } else {
                                navigator.pop()
                            }
                        }) {
                            Icon(
                                if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Default.ArrowBack,
                                contentDescription = null
                            )
                        }
                    },
                    actions = {
                        if (selectionMode) {
                            TextButton(
                                onClick = {
                                    if (allVisibleSelected) {
                                        clearSelection()
                                    } else {
                                        selectionMode = true
                                        selectedRoomIds = filteredRoomIds
                                    }
                                },
                                enabled = filteredRoomIds.isNotEmpty()
                            ) {
                                Text(if (allVisibleSelected) "取消全选" else "全选")
                            }
                        } else {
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
                            if (filteredRooms.isNotEmpty()) {
                                IconButton(onClick = { selectionMode = true }) {
                                    Icon(Icons.Default.Checklist, contentDescription = "批量操作")
                                }
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (selectionMode) {
                    WebRtcRoomBatchBottomBar(
                        hasSelection = selectedRooms.isNotEmpty(),
                        canConnect = selectedRooms.size == 1,
                        onConnect = {
                            selectedRooms.singleOrNull()?.let { room ->
                                pendingConnectRoom = room
                            }
                        },
                        onPin = {
                            scope.launch {
                                performBatchPinned(true)
                            }
                        },
                        onUnpin = {
                            scope.launch {
                                performBatchPinned(false)
                            }
                        },
                        onDelete = { pendingBatchDelete = true }
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (!selectionMode) {
                    ExtendedFloatingActionButton(
                        onClick = { navigator.push(WebRtcRoomEditScreen()) },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("新增房间") }
                    )
                }
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                errorState = if (filteredRooms.isEmpty()) {
                    GridListErrorState.EmptyData()
                } else {
                    null
                },
                floatingActionButtonPadding = if (!selectionMode) GridListFabPadding else 0.dp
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
                        isSelected = room.id in selectedRoomIds,
                        selectionMode = selectionMode,
                        connectionStatus = connectionStatus,
                        isActiveRoom = isActiveRoom,
                        isConnectedRoom = isConnectedRoom,
                        deviceCount = if (isActiveRoom) peerSessionStates.size else 0,
                        lastError = if (isActiveRoom) lastError else null,
                        onSelectionToggle = { toggleSelection(room.id) },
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
                            if (selectionMode) {
                                toggleSelection(room.id)
                            } else {
                                if (isConnectedRoom) {
                                    navigator.push(WebRtcRoomDevicesScreen())
                                } else {
                                    pendingConnectRoom = room
                                }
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
                sourceFilter = sourceFilterDraft,
                onSourceFilterChange = { sourceFilterDraft = it },
                activeFilterCount = activeFilterCount,
                onApply = {
                    searchQuery = searchDraft.trim()
                    connectionFilter = connectionFilterDraft
                    pinFilter = pinFilterDraft
                    sourceFilter = sourceFilterDraft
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
                            append('\n')
                            append("来源：")
                            append(room.source.label)
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val shouldClearSelection = selectionMode
                            pendingConnectRoom = null
                            if (shouldClearSelection) {
                                clearSelection()
                            }
                            deviceState.connectWebRtcRoom(room)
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

        if (pendingBatchDelete) {
            AlertDialog(
                onDismissRequest = { pendingBatchDelete = false },
                title = { Text("批量删除房间") },
                text = { Text("确认删除已选 ${selectedRooms.size} 个房间吗？") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val roomsToDelete = selectedRooms.toList()
                            pendingBatchDelete = false
                            scope.launch {
                                if (
                                    roomsToDelete.any { room -> room.matchesActiveConfig(activeConfig) } &&
                                        connectionStatus.isBusy()
                                ) {
                                    deviceState.disconnectWebRtcRoom()
                                }
                                val deleted = roomState.deleteRooms(roomsToDelete.map { room -> room.id })
                                clearSelection()
                                snackbarHostState.showSnackbar(
                                    if (deleted > 0) {
                                        "已删除 $deleted 项"
                                    } else {
                                        "未删除任何房间"
                                    }
                                )
                            }
                        }
                    ) {
                        Text("删除")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingBatchDelete = false }) {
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
    isSelected: Boolean,
    selectionMode: Boolean,
    connectionStatus: WebRtcConnectionStatus,
    isActiveRoom: Boolean,
    isConnectedRoom: Boolean,
    deviceCount: Int,
    lastError: String?,
    onSelectionToggle: () -> Unit,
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
            .clickable(onClick = if (selectionMode) onSelectionToggle else onClick),
        colors = ListItemDefaults.colors(
            containerColor = when {
                isSelected -> colorScheme.tertiaryContainer
                isActiveRoom -> colorScheme.secondaryContainer
                else -> colorScheme.surface
            },
            headlineColor = when {
                isSelected -> colorScheme.onTertiaryContainer
                isActiveRoom -> colorScheme.onSecondaryContainer
                else -> colorScheme.onSurface
            },
            supportingColor = when {
                isSelected -> colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                isActiveRoom -> colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                else -> colorScheme.outline
            }
        ),
        leadingContent = when {
            selectionMode -> {
                {
                    IconButton(onClick = onSelectionToggle) {
                        Icon(
                            imageVector = if (isSelected) {
                                Icons.Default.CheckCircle
                            } else {
                                Icons.Default.RadioButtonUnchecked
                            },
                            contentDescription = if (isSelected) "取消选择" else "选择房间"
                        )
                    }
                }
            }

            room.pinned -> {
                {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = "置顶",
                        tint = colorScheme.primary
                    )
                }
            }

            else -> null
        },
        overlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(connectionLabel)
                WebRtcRoomSourceBadge(room.source)
                if (selectionMode && room.pinned) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = "置顶",
                        tint = colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                }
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
        trailingContent = if (!selectionMode) {
            {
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
        } else {
            null
        }
    )
}

@Composable
private fun WebRtcRoomBatchBottomBar(
    hasSelection: Boolean,
    canConnect: Boolean,
    onConnect: () -> Unit,
    onPin: () -> Unit,
    onUnpin: () -> Unit,
    onDelete: () -> Unit
) {
    BottomAppBar(
        modifier = Modifier.fillMaxWidth()
    ) {
        WebRtcRoomBottomBarAction(
            label = "连接",
            icon = Icons.Default.Link,
            enabled = canConnect,
            onClick = onConnect
        )
        WebRtcRoomBottomBarAction(
            label = "置顶",
            icon = Icons.Default.PushPin,
            enabled = hasSelection,
            onClick = onPin
        )
        WebRtcRoomBottomBarAction(
            label = "取消置顶",
            icon = Icons.Default.PushPin,
            enabled = hasSelection,
            onClick = onUnpin
        )
        WebRtcRoomBottomBarAction(
            label = "删除",
            icon = Icons.Default.Delete,
            enabled = hasSelection,
            isDestructive = true,
            onClick = onDelete
        )
    }
}

@Composable
private fun RowScope.WebRtcRoomBottomBarAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (isDestructive) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
        ),
        modifier = Modifier.weight(1f)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(icon, contentDescription = null)
            Text(label, maxLines = 1)
        }
    }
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
    sourceFilter: WebRtcRoomSourceFilter,
    onSourceFilterChange: (WebRtcRoomSourceFilter) -> Unit,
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
            searchPlaceholder = "搜索房间名、WebSocket 地址、Room ID 或来源",
            onReset = onReset,
            onApply = onApply
        ) {
            FilterSectionCard(
                title = "来源",
                icon = Icons.Default.Info
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WebRtcRoomSourceFilter.entries.forEach { option ->
                        FilterOptionChip(
                            selected = sourceFilter == option,
                            label = option.label,
                            onClick = { onSourceFilterChange(option) }
                        )
                    }
                }
            }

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

internal enum class WebRtcRoomSourceFilter(val label: String) {
    All("全部"),
    Other(WebRtcRoomSource.Other.label),
    Official(WebRtcRoomSource.Official.label);

    fun matches(source: WebRtcRoomSource): Boolean = when (this) {
        All -> true
        Other -> source == WebRtcRoomSource.Other
        Official -> source == WebRtcRoomSource.Official
    }
}

internal fun webRtcRoomMatchesSearch(
    name: String,
    wssUrl: String,
    roomId: String,
    source: WebRtcRoomSource,
    keyword: String
): Boolean {
    val normalizedKeyword = keyword.trim()
    if (normalizedKeyword.isBlank()) return true

    return name.contains(normalizedKeyword, ignoreCase = true) ||
        wssUrl.contains(normalizedKeyword, ignoreCase = true) ||
        roomId.contains(normalizedKeyword, ignoreCase = true) ||
        source.label.contains(normalizedKeyword, ignoreCase = true) ||
        source.name.contains(normalizedKeyword, ignoreCase = true)
}

private fun WebRtcRoomProfile.matchesConnectedState(
    activeConfig: WebRtcConfig?,
    connectionStatus: WebRtcConnectionStatus
): Boolean {
    return matchesActiveConfig(activeConfig) && connectionStatus.isBusy()
}
