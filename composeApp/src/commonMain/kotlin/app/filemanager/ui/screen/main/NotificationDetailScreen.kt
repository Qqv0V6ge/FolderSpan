package app.filemanager.ui.screen.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Markunread
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.Local
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.timestampToAdaptiveDateTime
import app.filemanager.notification.DeviceConnectActionResult
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.notification.RequestNotificationKind
import app.filemanager.notification.handleDeviceConnectRequest
import app.filemanager.notification.handleDeviceShareRequest
import app.filemanager.service.data.SocketDevice
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.notification.RequestNotificationInfo
import app.filemanager.ui.notification.toRequestInfo
import app.filemanager.ui.state.device.DeviceRoleState
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.Notification
import app.filemanager.ui.state.main.NotificationState
import app.filemanager.ui.state.main.NotificationType
import app.filemanager.utils.PathUtils
import app.filemanager.utils.executeAsOneOrNullAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

// 通知详情页面
data class NotificationDetailScreen(
    val notification: Notification
) : Screen {
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val notificationState = koinInject<NotificationState>()
        val deviceState = koinInject<DeviceState>()
        val fileShareState = koinInject<FileShareState>()
        val database = koinInject<FileManagerDatabase>()
        val roleState = koinInject<DeviceRoleState>()
        val scope = rememberCoroutineScope()
        var pendingRoleRequest by remember { mutableStateOf<PendingRoleRequest?>(null) }
        var pendingShareAutoApprove by remember { mutableStateOf<PendingShareAutoApprove?>(null) }
        val requestInfo = notification.toRequestInfo()
        var shareSavePath by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(requestInfo?.deviceId, requestInfo?.kind) {
            if (requestInfo?.kind == RequestNotificationKind.DeviceShare) {
                val cachedPath = database.deviceReceiveShareQueries.selectById(requestInfo.deviceId)
                    .executeAsOneOrNullAwait()
                    ?.path
                    ?.takeIf { item ->  item.isNotBlank() }
                shareSavePath = cachedPath ?: PathUtils.getHomePath()
            } else {
                shareSavePath = null
            }
        }

        fun resolveSocketDevice(deviceId: String): SocketDevice? {
            return deviceState.socketDevices.firstOrNull { item ->  item.id == deviceId }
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
                    val shareAction = action.toShareRequestAction() ?: return
                    scope.launch {
                        handleDeviceShareRequest(
                            socketDevice = socketDevice,
                            action = shareAction,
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
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        val iconColor = when (notification.type) {
                            NotificationType.Info -> colorScheme.primary
                            NotificationType.Warning -> colorScheme.tertiary
                            NotificationType.Error -> colorScheme.error
                            NotificationType.Success -> colorScheme.primary
                            NotificationType.Promotion -> colorScheme.secondary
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
                                text = notification.timestamp.timestampToAdaptiveDateTime(),
                                style = typography.bodyMedium,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        text = notification.title,
                        style = typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Surface(
                        color = colorScheme.surfaceContainerHighest,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = buildNotificationMessage(notification, requestInfo, shareSavePath),
                            style = typography.bodyLarge,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                if (requestInfo != null) {
                    RequestActionRow(
                        requestInfo = requestInfo,
                        onAction = { info, action -> handleRequestAction(info, action) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 24.dp)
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 24.dp)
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
            var fileSimpleInfo by remember { mutableStateOf<FileSimpleInfo?>(null) }
            val targetDevice = pendingShareAutoApprove?.socketDevice
            AlertDialog(
                title = { Text("请选择要保存的目录") },
                text = {
                    FileSelector(
                        deskType = Local(),
                        openPath = PathUtils.getHomePath(),
                        defaultCheckedFiles = fileSimpleInfo?.let { item ->  listOf(item) } ?: emptyList(),
                        isSingleSelection = true,
                        fileFilterTypes = arrayOf(FileFilterType.Folder),
                        onFilesSelected = { item ->
                            fileSimpleInfo = null
                            if (item.isNotEmpty()) {
                                fileSimpleInfo = item.last()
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
                                    action = DeviceShareRequestAction.AutoSave,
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
    }
}

@OptIn(kotlin.time.ExperimentalTime::class)
private fun buildNotificationMessage(
    notification: Notification,
    requestInfo: RequestNotificationInfo?,
    shareSavePath: String?
): String {
    val lines = mutableListOf(notification.message)
    if (requestInfo?.kind == RequestNotificationKind.DeviceShare) {
        val resolvedPath = shareSavePath?.takeIf { item ->  item.isNotBlank() } ?: PathUtils.getHomePath()
        lines.add("保存：使用保存路径 $resolvedPath")
        lines.add("查看：仅打开共享，不会自动保存")
    }
    val autoRejectHint = requestInfo?.let { item ->  buildAutoRejectHint(item, notification.timestamp) }
    if (!autoRejectHint.isNullOrBlank()) {
        lines.add(autoRejectHint)
    }
    return lines.joinToString("\n")
}
