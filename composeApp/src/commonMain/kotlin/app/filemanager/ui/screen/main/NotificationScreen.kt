package app.filemanager.ui.screen.main

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.extensions.pushSafe
import app.filemanager.notification.DeviceConnectActionResult
import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.notification.RequestNotificationKind
import app.filemanager.notification.handleDeviceConnectRequest
import app.filemanager.notification.handleDeviceShareRequest
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.data.main.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.timestampToLocalDateTime
import app.filemanager.ui.state.device.DeviceRoleState
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.main.NotificationState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class NotificationScreen(private val openRequestId: String? = null) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val notificationState = koinInject<NotificationState>()
        val deviceState = koinInject<app.filemanager.ui.state.main.DeviceState>()
        val fileShareState = koinInject<FileShareState>()
        val database = koinInject<FileManagerDatabase>()
        val roleState = koinInject<DeviceRoleState>()
        val scope = rememberCoroutineScope()

        var selectedFilter by remember { mutableStateOf<Boolean?>(null) } // null=全部, false=未读, true=已读
        var selectionMode by remember { mutableStateOf(false) }
        var selectedNotifications by remember { mutableStateOf(setOf<Long>()) }
        var checkedNotification by remember { mutableStateOf<app.filemanager.ui.state.main.Notification?>(null) }
        var pendingRoleRequest by remember { mutableStateOf<PendingRoleRequest?>(null) }
        var pendingShareAutoApprove by remember { mutableStateOf<PendingShareAutoApprove?>(null) }
        var pendingOpenRequestId by remember { mutableStateOf(openRequestId) }

        val revision = notificationState.revision
        val allNotifications = remember(revision) { notificationState.notifications.toList() }
        val notifications = remember(revision) {
            // 暂时仅展示请求类通知，其他类型先注释掉。
            allNotifications.filter { it.toRequestInfo() != null }
        }
        val hasSelectableNotifications = notifications.any { it.toRequestInfo() == null }

        LaunchedEffect(pendingOpenRequestId, revision) {
            val requestId = pendingOpenRequestId ?: return@LaunchedEffect
            val target = notificationState.findByRequestId(requestId) ?: return@LaunchedEffect
            if (!target.isRead) {
                notificationState.markAsRead(target.id)
            }
            checkedNotification = target
            pendingOpenRequestId = null
        }

        val filteredNotifications = when (selectedFilter) {
            null -> notifications // 全部
            false -> notifications.filter { !it.isRead } // 未读
            true -> notifications.filter { it.isRead } // 已读
        }
        val selectableNotifications = filteredNotifications.filter { it.toRequestInfo() == null }

        val unreadCount = notifications.count { !it.isRead }
        val readCount = notifications.count { it.isRead }

        fun resolveSocketDevice(deviceId: String): app.filemanager.service.data.SocketDevice? {
            return deviceState.socketDevices.firstOrNull { it.id == deviceId }
        }

        fun handleRequestAction(info: RequestNotificationInfo, action: RequestAction) {
            when (info.kind) {
                RequestNotificationKind.DeviceConnect -> {
                    if (action == RequestAction.Reject) {
                        val requestedAt = deviceState.connectionRequest[info.deviceId]?.second
                            ?: kotlin.time.Clock.System.now().toEpochMilliseconds()
                        deviceState.updateConnectionRequest(
                            deviceId = info.deviceId,
                            connectionType = DeviceConnectType.REJECTED,
                            requestedAt = requestedAt,
                            deviceName = info.deviceName
                        )
                        navigator.pop()
                        return
                    }
                    val socketDevice = resolveSocketDevice(info.deviceId) ?: return
                    val connectType = action.toConnectType() ?: return
                    scope.launch {
                        when (
                            val result = handleDeviceConnectRequest(
                                socketDevice = socketDevice,
                                connectionType = connectType,
                                database = database,
                                deviceState = deviceState
                            )
                        ) {
                            is DeviceConnectActionResult.RequiresRoleSelection -> {
                                pendingRoleRequest = PendingRoleRequest(socketDevice, result.pendingType)
                            }

                            DeviceConnectActionResult.Completed -> navigator.pop()
                        }
                    }
                }

                RequestNotificationKind.DeviceShare -> {
                    val socketDevice = resolveSocketDevice(info.deviceId) ?: return
                    if (action == RequestAction.AutoApprove) {
                        pendingShareAutoApprove = PendingShareAutoApprove(socketDevice)
                        return
                    }
                    val connectType = action.toConnectType() ?: return
                    scope.launch {
                        handleDeviceShareRequest(
                            socketDevice = socketDevice,
                            connectionType = connectType,
                            database = database,
                            deviceState = deviceState
                        )
                        navigator.pop()
                    }
                }

                RequestNotificationKind.LinkShare -> {
                    when (action) {
                        RequestAction.Approve -> {
                            fileShareState.approveLinkShareDevice(info.deviceId)
                            navigator.pop()
                        }

                        RequestAction.Reject -> {
                            fileShareState.rejectLinkShareDevice(info.deviceId)
                            navigator.pop()
                        }

                        else -> Unit
                    }
                }
            }
        }

        // 当进入选择模式但过滤后没有通知时，退出选择模式
        LaunchedEffect(filteredNotifications.size, selectionMode) {
            if (selectionMode && filteredNotifications.isEmpty()) {
                selectionMode = false
                selectedNotifications = emptySet()
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (selectionMode) {
                            Text("已选 ${selectedNotifications.size} 项")
                        } else {
                            Text("通知")
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectionMode) {
                                selectionMode = false
                                selectedNotifications = emptySet()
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
                        if (!selectionMode && hasSelectableNotifications) {
                            // 全部标记为已读
                            if (unreadCount > 0) {
                                IconButton(onClick = { notificationState.markAllAsRead() }) {
                                    Icon(Icons.Default.DoneAll, contentDescription = "全部已读")
                                }
                            }
                            // 批量选择
                            IconButton(onClick = { selectionMode = true }) {
                                Icon(Icons.Default.Checklist, contentDescription = "批量操作")
                            }
                        }
                        if (selectionMode) {
                            // 全选/取消全选
                            TextButton(onClick = {
                                selectedNotifications = if (selectedNotifications.size == selectableNotifications.size) {
                                    emptySet()
                                } else {
                                    selectableNotifications.map { it.id }.toSet()
                                }
                            }) {
                                Text(if (selectedNotifications.size == selectableNotifications.size) "取消全选" else "全选")
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                if (selectionMode && selectedNotifications.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(8.dp)
                    ) {
                        // 标记为已读按钮
                        val hasUnread = selectedNotifications.any { id ->
                            notifications.find { it.id == id }?.isRead == false
                        }
                        if (hasUnread) {
                            FloatingActionButton(
                                onClick = {
                                    notificationState.markMultipleAsRead(selectedNotifications)
                                },
                                containerColor = colorScheme.primary
                            ) {
                                Icon(Icons.Default.Done, "标记已读")
                            }
                        }

                        // 标记为未读按钮
                        val hasRead = selectedNotifications.any { id ->
                            notifications.find { it.id == id }?.isRead == true
                        }
                        if (hasRead) {
                            FloatingActionButton(
                                onClick = {
                                    notificationState.markMultipleAsUnread(selectedNotifications)
                                },
                                containerColor = colorScheme.secondary
                            ) {
                                Icon(Icons.Default.Markunread, "标记未读")
                            }
                        }

                        // 删除按钮
                        FloatingActionButton(
                            onClick = {
                                notificationState.deleteMultiple(selectedNotifications)
                                selectedNotifications = emptySet()
                                selectionMode = false
                            },
                            containerColor = colorScheme.error
                        ) {
                            Icon(Icons.Default.Delete, "删除")
                        }
                    }
                }
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize()
            ) {
                // 分组过滤按钮
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    SegmentedButton(
                        selected = selectedFilter == null,
                        onClick = { selectedFilter = null },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                    ) {
                        Text("全部 (${notifications.size})")
                    }
                    SegmentedButton(
                        selected = selectedFilter == false,
                        onClick = {
                            selectedFilter = if (selectedFilter == false) null else false
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                    ) {
                        Text("未读 ($unreadCount)")
                    }
                    SegmentedButton(
                        selected = selectedFilter == true,
                        onClick = {
                            selectedFilter = if (selectedFilter == true) null else true
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                    ) {
                        Text("已读 ($readCount)")
                    }
                }

                // 通知列表
                if (filteredNotifications.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Notifications,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = colorScheme.outline
                            )
                            Text(
                                text = "暂无通知",
                                style = typography.bodyLarge,
                                color = colorScheme.outline
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredNotifications, key = { it.id }) { notification ->
                            val requestInfo = notification.toRequestInfo()
                            val isSelectable = requestInfo == null
                            NotificationItem(
                                notification = notification,
                                requestInfo = requestInfo,
                                selected = notification.id in selectedNotifications,
                                selectionMode = selectionMode,
                                onClick = {
                                    if (selectionMode) {
                                        if (isSelectable) {
                                            selectedNotifications = if (notification.id in selectedNotifications) {
                                                selectedNotifications - notification.id
                                            } else {
                                                selectedNotifications + notification.id
                                            }
                                        }
                                    } else {
                                        // 点击查看详情
                                        if (!notification.isRead) {
                                            notificationState.markAsRead(notification.id)
                                        }
                                        checkedNotification = notification
                                    }
                                },
                                onLongClick = {
                                    if (!selectionMode && isSelectable) {
                                        selectionMode = true
                                        selectedNotifications = setOf(notification.id)
                                    }
                                },
                                onMarkRead = {
                                    notificationState.markAsRead(notification.id)
                                },
                                onMarkUnread = {
                                    notificationState.markAsUnread(notification.id)
                                },
                                onDelete = {
                                    notificationState.delete(notification.id)
                                },
                                onRequestAction = { info, action ->
                                    handleRequestAction(info, action)
                                }
                            )
                        }
                    }
                }
            }
        }

        if (pendingShareAutoApprove != null) {
            var fileSimpleInfo by remember { mutableStateOf<app.filemanager.data.file.FileSimpleInfo?>(null) }
            val targetDevice = pendingShareAutoApprove?.socketDevice
            AlertDialog(
                title = { Text("请选择要保存的目录") },
                text = {
                    app.filemanager.ui.components.FileSelector(
                        deskType = app.filemanager.data.main.Local(),
                        openPath = app.filemanager.utils.PathUtils.getHomePath(),
                        defaultCheckedFiles = fileSimpleInfo?.let { listOf(it) } ?: emptyList(),
                        isSingleSelection = true,
                        fileFilterTypes = arrayOf(app.filemanager.data.file.FileFilterType.Folder),
                        onFilesSelected = {
                            fileSimpleInfo = null
                            if (it.isNotEmpty()) {
                                fileSimpleInfo = it.last()
                            }
                        }
                    )
                },
                onDismissRequest = {},
                confirmButton = {
                    TextButton(
                        onClick = {
                            val device = targetDevice ?: return@TextButton
                            scope.launch {
                                handleDeviceShareRequest(
                                    socketDevice = device,
                                    connectionType = DeviceConnectType.AUTO_CONNECT,
                                    database = database,
                                    deviceState = deviceState,
                                    savePath = fileSimpleInfo?.path
                                )
                                pendingShareAutoApprove = null
                                navigator.pop()
                            }
                        },
                        enabled = fileSimpleInfo != null
                    ) {
                        Text("确认")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingShareAutoApprove = null }) {
                        Text("取消")
                    }
                }
            )
        }

        if (pendingRoleRequest != null) {
            val request = pendingRoleRequest!!
            var selectedRoleId by remember(request.socketDevice.id) { mutableStateOf<Long?>(null) }

            AlertDialog(
                title = { Text("选择设备角色") },
                text = {
                    Column {
                        Text("请为设备 \"${request.socketDevice.name}\" 选择一个角色：")
                        Spacer(modifier = Modifier.height(16.dp))

                        roleState.roles.forEach { role ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedRoleId = role.id },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedRoleId == role.id,
                                    onClick = { selectedRoleId = role.id }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(role.name)
                            }
                        }
                    }
                },
                onDismissRequest = {},
                confirmButton = {
                    TextButton(
                        onClick = {
                            val roleId = selectedRoleId ?: return@TextButton
                            scope.launch {
                                handleDeviceConnectRequest(
                                    socketDevice = request.socketDevice,
                                    connectionType = request.connectionType,
                                    database = database,
                                    deviceState = deviceState,
                                    roleId = roleId
                                )
                                pendingRoleRequest = null
                                navigator.pop()
                            }
                        },
                        enabled = selectedRoleId != null
                    ) {
                        Text("确认")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            deviceState.updateConnectionRequest(
                                deviceId = request.socketDevice.id,
                                connectionType = DeviceConnectType.REJECTED,
                                requestedAt = deviceState.connectionRequest[request.socketDevice.id]?.second
                                    ?: kotlin.time.Clock.System.now().toEpochMilliseconds(),
                                deviceName = request.socketDevice.name
                            )
                            pendingRoleRequest = null
                            navigator.pop()
                        }
                    ) {
                        Text("取消")
                    }
                }
            )
        }

        // 通知详情对话框
        if (checkedNotification != null) {
            navigator.pushSafe(NotificationDetailScreen(checkedNotification!!))
            checkedNotification = null
        }
    }
}

private data class RequestNotificationInfo(
    val requestId: String,
    val kind: RequestNotificationKind,
    val deviceId: String,
    val deviceName: String
)

private data class PendingRoleRequest(
    val socketDevice: app.filemanager.service.data.SocketDevice,
    val connectionType: DeviceConnectType
)

private data class PendingShareAutoApprove(
    val socketDevice: app.filemanager.service.data.SocketDevice
)

private enum class RequestAction {
    Approve,
    Reject,
    AutoApprove,
    AutoReject
}

private fun RequestAction.toConnectType(): DeviceConnectType? {
    return when (this) {
        RequestAction.Approve -> DeviceConnectType.APPROVED
        RequestAction.Reject -> DeviceConnectType.REJECTED
        RequestAction.AutoApprove -> DeviceConnectType.AUTO_CONNECT
        RequestAction.AutoReject -> DeviceConnectType.PERMANENTLY_BANNED
    }
}

private fun app.filemanager.ui.state.main.Notification.toRequestInfo(): RequestNotificationInfo? {
    val requestId = metadata[RequestNotificationFactory.META_REQUEST_ID] ?: return null
    val kindName = metadata[RequestNotificationFactory.META_REQUEST_KIND] ?: return null
    val kind = runCatching { RequestNotificationKind.valueOf(kindName) }.getOrNull() ?: return null
    val deviceId = metadata[RequestNotificationFactory.META_DEVICE_ID] ?: return null
    val deviceName = metadata[RequestNotificationFactory.META_DEVICE_NAME] ?: deviceId
    return RequestNotificationInfo(requestId, kind, deviceId, deviceName)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotificationItem(
    notification: app.filemanager.ui.state.main.Notification,
    requestInfo: RequestNotificationInfo?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    onDelete: () -> Unit,
    onRequestAction: (RequestNotificationInfo, RequestAction) -> Unit
) {
    val containerColor = when {
        selected -> colorScheme.primaryContainer
        !notification.isRead -> colorScheme.surfaceContainerHighest
        else -> colorScheme.surface
    }

    val iconColor = when (notification.type) {
        app.filemanager.ui.state.main.NotificationType.Info -> colorScheme.primary
        app.filemanager.ui.state.main.NotificationType.Warning -> colorScheme.tertiary
        app.filemanager.ui.state.main.NotificationType.Error -> colorScheme.error
        app.filemanager.ui.state.main.NotificationType.Success -> colorScheme.primary
        app.filemanager.ui.state.main.NotificationType.Promotion -> colorScheme.secondary
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        colors = CardDefaults.cardColors(
            containerColor = containerColor
        ),
        border = if (selected) {
            androidx.compose.foundation.BorderStroke(2.dp, colorScheme.primary)
        } else null,
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (selected) 4.dp else 1.dp
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 左侧：选择框或图标
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.align(Alignment.Top)
                )
            } else {
                Surface(
                    modifier = Modifier
                        .size(48.dp)
                        .align(Alignment.Top),
                    shape = CircleShape,
                    color = iconColor.copy(alpha = 0.15f)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Icon(
                            imageVector = notification.getIcon(),
                            contentDescription = null,
                            tint = iconColor,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            // 中间：内容
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // 分类和时间
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (notification.category.isNotEmpty()) {
                        Text(
                            text = notification.category,
                            style = typography.labelMedium,
                            color = colorScheme.primary
                        )
                    }
                    Text(
                        text = formatTimestamp(notification.timestamp),
                        style = typography.labelSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                // 标题
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = notification.title,
                        style = typography.titleMedium,
                        fontWeight = if (!notification.isRead) {
                            androidx.compose.ui.text.font.FontWeight.Bold
                        } else {
                            androidx.compose.ui.text.font.FontWeight.Normal
                        },
                        modifier = Modifier.weight(1f)
                    )
                    // 未读标记
                    if (!notification.isRead && !selectionMode) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(colorScheme.primary)
                        )
                    }
                }

                // 消息内容
                val autoRejectHint = requestInfo?.let { buildAutoRejectHint(it, notification.timestamp) }
                Text(
                    text = notification.message,
                    style = typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (autoRejectHint != null) {
                    Text(
                        text = autoRejectHint,
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!selectionMode && requestInfo != null) {
                    RequestActionRow(
                        requestInfo = requestInfo,
                        onAction = onRequestAction,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // 操作按钮（非选择模式时显示）
                if (!selectionMode && requestInfo == null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // 已读/未读按钮
                        FilledTonalButton(
                            onClick = if (notification.isRead) onMarkUnread else onMarkRead,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (notification.isRead) {
                                    colorScheme.secondaryContainer
                                } else {
                                    colorScheme.primaryContainer
                                },
                                contentColor = if (notification.isRead) {
                                    colorScheme.onSecondaryContainer
                                } else {
                                    colorScheme.onPrimaryContainer
                                }
                            )
                        ) {
                            Icon(
                                imageVector = if (notification.isRead) {
                                    Icons.Default.Markunread
                                } else {
                                    Icons.Default.Done
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (notification.isRead) "标记未读" else "标记已读")
                        }

                        // 删除按钮
                        FilledTonalButton(
                            onClick = onDelete,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = colorScheme.errorContainer,
                                contentColor = colorScheme.onErrorContainer
                            )
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("删除")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RequestActionRow(
    requestInfo: RequestNotificationInfo,
    onAction: (RequestNotificationInfo, RequestAction) -> Unit,
    modifier: Modifier = Modifier
) {
    when (requestInfo.kind) {
        RequestNotificationKind.DeviceConnect,
        RequestNotificationKind.DeviceShare -> {
            var expanded by remember { mutableStateOf(false) }
            Row(
                modifier = modifier,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = { onAction(requestInfo, RequestAction.Approve) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("同意")
                }

                FilledTonalButton(
                    onClick = { onAction(requestInfo, RequestAction.Reject) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colorScheme.errorContainer,
                        contentColor = colorScheme.onErrorContainer
                    )
                ) {
                    Text("拒绝")
                }

                Box {
                    IconButton(onClick = { expanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
                    }
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("自动同意") },
                            onClick = {
                                expanded = false
                                onAction(requestInfo, RequestAction.AutoApprove)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("自动拒绝") },
                            onClick = {
                                expanded = false
                                onAction(requestInfo, RequestAction.AutoReject)
                            }
                        )
                    }
                }
            }
        }

        RequestNotificationKind.LinkShare -> {
            Row(
                modifier = modifier,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = { onAction(requestInfo, RequestAction.Approve) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("允许")
                }
                FilledTonalButton(
                    onClick = { onAction(requestInfo, RequestAction.Reject) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colorScheme.errorContainer,
                        contentColor = colorScheme.onErrorContainer
                    )
                ) {
                    Text("拒绝")
                }
            }
        }
    }
}

// 格式化时间戳
@OptIn(kotlin.time.ExperimentalTime::class)
private fun formatTimestamp(timestamp: Long): String {
    val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
    val diff = now - timestamp

    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000}分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000}小时前"
        diff < 2_592_000_000 -> "${diff / 86_400_000}天前"
        else -> "${diff / 2_592_000_000}个月前"
    }
}

@OptIn(kotlin.time.ExperimentalTime::class)
private fun buildNotificationMessage(
    notification: app.filemanager.ui.state.main.Notification,
    requestInfo: RequestNotificationInfo?
): String {
    val autoRejectHint = requestInfo?.let { buildAutoRejectHint(it, notification.timestamp) }
        ?: return notification.message
    return "${notification.message}\n$autoRejectHint"
}

@OptIn(kotlin.time.ExperimentalTime::class)
private fun buildAutoRejectHint(
    requestInfo: RequestNotificationInfo,
    requestTimestamp: Long
): String? {
    if (requestInfo.kind != RequestNotificationKind.DeviceConnect &&
        requestInfo.kind != RequestNotificationKind.DeviceShare
    ) {
        return null
    }
    val deadline = requestTimestamp + CONNECT_TIMEOUT * 1000L
    val localDateTime = deadline.timestampToLocalDateTime()
    val nowDateTime = kotlin.time.Clock.System.now().toEpochMilliseconds().timestampToLocalDateTime()
    val isSameDay = localDateTime.year == nowDateTime.year &&
        localDateTime.month == nowDateTime.month &&
        localDateTime.day == nowDateTime.day
    val dateText = if (isSameDay) "今天 " else "明天 "
    val timeText = "${localDateTime.hour.toString().padStart(2, '0')}:" +
        localDateTime.minute.toString().padStart(2, '0')
    return "${dateText}${timeText}后自动拒绝。"
}

// 通知详情页面
data class NotificationDetailScreen(
    val notification: app.filemanager.ui.state.main.Notification
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val notificationState = koinInject<NotificationState>()
        val deviceState = koinInject<app.filemanager.ui.state.main.DeviceState>()
        val fileShareState = koinInject<FileShareState>()
        val database = koinInject<FileManagerDatabase>()
        val roleState = koinInject<DeviceRoleState>()
        val scope = rememberCoroutineScope()
        var pendingRoleRequest by remember { mutableStateOf<PendingRoleRequest?>(null) }
        var pendingShareAutoApprove by remember { mutableStateOf<PendingShareAutoApprove?>(null) }
        val requestInfo = notification.toRequestInfo()

        fun resolveSocketDevice(deviceId: String): app.filemanager.service.data.SocketDevice? {
            return deviceState.socketDevices.firstOrNull { it.id == deviceId }
        }

        fun handleRequestAction(info: RequestNotificationInfo, action: RequestAction) {
            when (info.kind) {
                RequestNotificationKind.DeviceConnect -> {
                    if (action == RequestAction.Reject) {
                        val requestedAt = deviceState.connectionRequest[info.deviceId]?.second
                            ?: kotlin.time.Clock.System.now().toEpochMilliseconds()
                        deviceState.updateConnectionRequest(
                            deviceId = info.deviceId,
                            connectionType = DeviceConnectType.REJECTED,
                            requestedAt = requestedAt,
                            deviceName = info.deviceName
                        )
                        return
                    }
                    val socketDevice = resolveSocketDevice(info.deviceId) ?: return
                    val connectType = action.toConnectType() ?: return
                    scope.launch {
                        when (
                            val result = handleDeviceConnectRequest(
                                socketDevice = socketDevice,
                                connectionType = connectType,
                                database = database,
                                deviceState = deviceState
                            )
                        ) {
                            is DeviceConnectActionResult.RequiresRoleSelection -> {
                                pendingRoleRequest = PendingRoleRequest(socketDevice, result.pendingType)
                            }

                            DeviceConnectActionResult.Completed -> Unit
                        }
                    }
                }

                RequestNotificationKind.DeviceShare -> {
                    val socketDevice = resolveSocketDevice(info.deviceId) ?: return
                    if (action == RequestAction.AutoApprove) {
                        pendingShareAutoApprove = PendingShareAutoApprove(socketDevice)
                        return
                    }
                    val connectType = action.toConnectType() ?: return
                    scope.launch {
                        handleDeviceShareRequest(
                            socketDevice = socketDevice,
                            connectionType = connectType,
                            database = database,
                            deviceState = deviceState
                        )
                    }
                }

                RequestNotificationKind.LinkShare -> {
                    when (action) {
                        RequestAction.Approve -> fileShareState.approveLinkShareDevice(info.deviceId)
                        RequestAction.Reject -> fileShareState.rejectLinkShareDevice(info.deviceId)
                        else -> Unit
                    }
                }
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("通知详情") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        if (requestInfo == null) {
                            // 删除按钮
                            IconButton(onClick = {
                                notificationState.delete(notification.id)
                                navigator.pop()
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除")
                            }
                        }
                    }
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // 图标和类型
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val iconColor = when (notification.type) {
                        app.filemanager.ui.state.main.NotificationType.Info -> colorScheme.primary
                        app.filemanager.ui.state.main.NotificationType.Warning -> colorScheme.tertiary
                        app.filemanager.ui.state.main.NotificationType.Error -> colorScheme.error
                        app.filemanager.ui.state.main.NotificationType.Success -> colorScheme.primary
                        app.filemanager.ui.state.main.NotificationType.Promotion -> colorScheme.secondary
                    }

                    Surface(
                        modifier = Modifier.size(72.dp),
                        shape = CircleShape,
                        color = iconColor.copy(alpha = 0.15f)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Icon(
                                imageVector = notification.getIcon(),
                                contentDescription = null,
                                tint = iconColor,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                    }

                    Column {
                        if (notification.category.isNotEmpty()) {
                            Text(
                                text = notification.category,
                                style = typography.labelLarge,
                                color = colorScheme.primary
                            )
                        }
                        Text(
                            text = formatTimestamp(notification.timestamp),
                            style = typography.bodyMedium,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 标题
                Text(
                    text = notification.title,
                    style = typography.headlineMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )

                // 消息内容
                Surface(
                    color = colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = buildNotificationMessage(notification, requestInfo),
                        style = typography.bodyLarge,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                Spacer(Modifier.weight(1f))

                // 操作按钮
                if (requestInfo != null) {
                    RequestActionRow(
                        requestInfo = requestInfo,
                        onAction = { info, action -> handleRequestAction(info, action) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    FilledTonalButton(
                        onClick = {
                            if (notification.isRead) {
                                notificationState.markAsUnread(notification.id)
                            } else {
                                notificationState.markAsRead(notification.id)
                            }
                            navigator.pop()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            if (notification.isRead) Icons.Default.Markunread else Icons.Default.Done,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (notification.isRead) "标记未读" else "标记已读")
                    }
                }
            }
        }

        if (pendingShareAutoApprove != null) {
            var fileSimpleInfo by remember { mutableStateOf<app.filemanager.data.file.FileSimpleInfo?>(null) }
            val targetDevice = pendingShareAutoApprove?.socketDevice
            AlertDialog(
                title = { Text("请选择要保存的目录") },
                text = {
                    app.filemanager.ui.components.FileSelector(
                        deskType = app.filemanager.data.main.Local(),
                        openPath = app.filemanager.utils.PathUtils.getHomePath(),
                        defaultCheckedFiles = fileSimpleInfo?.let { listOf(it) } ?: emptyList(),
                        isSingleSelection = true,
                        fileFilterTypes = arrayOf(app.filemanager.data.file.FileFilterType.Folder),
                        onFilesSelected = {
                            fileSimpleInfo = null
                            if (it.isNotEmpty()) {
                                fileSimpleInfo = it.last()
                            }
                        }
                    )
                },
                onDismissRequest = {},
                confirmButton = {
                    TextButton(
                        onClick = {
                            val device = targetDevice ?: return@TextButton
                            scope.launch {
                                handleDeviceShareRequest(
                                    socketDevice = device,
                                    connectionType = DeviceConnectType.AUTO_CONNECT,
                                    database = database,
                                    deviceState = deviceState,
                                    savePath = fileSimpleInfo?.path
                                )
                                pendingShareAutoApprove = null
                            }
                        },
                        enabled = fileSimpleInfo != null
                    ) {
                        Text("确认")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingShareAutoApprove = null }) {
                        Text("取消")
                    }
                }
            )
        }

        if (pendingRoleRequest != null) {
            val request = pendingRoleRequest!!
            var selectedRoleId by remember(request.socketDevice.id) { mutableStateOf<Long?>(null) }

            AlertDialog(
                title = { Text("选择设备角色") },
                text = {
                    Column {
                        Text("请为设备 \"${request.socketDevice.name}\" 选择一个角色：")
                        Spacer(modifier = Modifier.height(16.dp))

                        roleState.roles.forEach { role ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedRoleId = role.id },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedRoleId == role.id,
                                    onClick = { selectedRoleId = role.id }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(role.name)
                            }
                        }
                    }
                },
                onDismissRequest = {},
                confirmButton = {
                    TextButton(
                        onClick = {
                            val roleId = selectedRoleId ?: return@TextButton
                            scope.launch {
                                handleDeviceConnectRequest(
                                    socketDevice = request.socketDevice,
                                    connectionType = request.connectionType,
                                    database = database,
                                    deviceState = deviceState,
                                    roleId = roleId
                                )
                                pendingRoleRequest = null
                            }
                        },
                        enabled = selectedRoleId != null
                    ) {
                        Text("确认")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            deviceState.updateConnectionRequest(
                                deviceId = request.socketDevice.id,
                                connectionType = DeviceConnectType.REJECTED,
                                requestedAt = deviceState.connectionRequest[request.socketDevice.id]?.second
                                    ?: kotlin.time.Clock.System.now().toEpochMilliseconds(),
                                deviceName = request.socketDevice.name
                            )
                            pendingRoleRequest = null
                        }
                    ) {
                        Text("取消")
                    }
                }
            )
        }
    }
}
