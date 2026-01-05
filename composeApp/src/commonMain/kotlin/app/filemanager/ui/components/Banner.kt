package app.filemanager.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DeviceConnectType
import app.filemanager.data.main.DeviceConnectType.*
import app.filemanager.data.main.Local
import app.filemanager.db.FileManagerDatabase
import app.filemanager.notification.DeviceConnectActionResult
import app.filemanager.notification.handleDeviceConnectRequest
import app.filemanager.notification.handleDeviceShareRequest
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.ui.state.device.DeviceRoleState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime


@OptIn(ExperimentalTime::class)
@Composable
fun MaterialBannerDeviceShare(socketDevice: SocketDevice) {
    val database = koinInject<FileManagerDatabase>()
    val deviceState = koinInject<DeviceState>()
    val scope = rememberCoroutineScope()

    var expanded by remember { mutableStateOf(false) }

    val remainingConnectionTime =
        (CONNECT_TIMEOUT + ((deviceState.shareRequest[socketDevice.id]!!.second - Clock.System.now()
            .toEpochMilliseconds()) / 1000L)).toInt()
    var timeRemaining by remember { mutableStateOf(remainingConnectionTime) } // 10 minutes in seconds


    LaunchedEffect(socketDevice.id) {
        while (deviceState.shareRequest[socketDevice.id]?.first == WAITING && timeRemaining > 0) {
            delay(1000)
            timeRemaining =
                (CONNECT_TIMEOUT + ((deviceState.shareRequest[socketDevice.id]!!.second - Clock.System.now()
                    .toEpochMilliseconds()) / 1000L)).toInt()
        }
    }

    val timeText = remember(timeRemaining) {
        val minutes = timeRemaining / 60
        val seconds = timeRemaining % 60
        if (minutes == 0) "${seconds}秒" else "${minutes}分${seconds}秒"
    }

    var isSelectPathDialog by remember { mutableStateOf(false) }

    fun updateShareRequest(deviceType: DeviceConnectType, path: String? = null) {
        scope.launch {
            handleDeviceShareRequest(
                socketDevice = socketDevice,
                connectionType = deviceType,
                database = database,
                deviceState = deviceState,
                savePath = path
            )
            expanded = false
        }
    }

    MaterialBanner(
        message = "${socketDevice.name} 请求向您发送文件或文件夹\n${timeText} 后将会自动拒绝。",
        actionLabel = "同意",
        onActionClick = { updateShareRequest(APPROVED) },
        menu = {
            Box(modifier = Modifier.wrapContentSize(Alignment.TopStart)) {
                IconButton({ expanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "菜单",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("自动同意") },
                        onClick = {
                            isSelectPathDialog = true
                            expanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("自动拒绝") },
                        onClick = { updateShareRequest(PERMANENTLY_BANNED) }
                    )
                    DropdownMenuItem(
                        text = { Text("拒绝") },
                        onClick = { updateShareRequest(REJECTED) }
                    )
                }
            }
        }
    )



    if (isSelectPathDialog) {
        var fileSimpleInfo by remember { mutableStateOf<FileSimpleInfo?>(null) }

        AlertDialog(
            title = { Text("请选择要保存的目录") },
            text = {
                FileSelector(
                    deskType = Local(),
                    openPath = PathUtils.getHomePath(),
                    defaultCheckedFiles = fileSimpleInfo?.let { listOf(it) } ?: emptyList(),
                    isSingleSelection = true,
                    fileFilterTypes = arrayOf(FileFilterType.Folder),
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
                TextButton({
                    updateShareRequest(AUTO_CONNECT, fileSimpleInfo?.path)
                }, enabled = fileSimpleInfo != null) {
                    Text("确认")
                }
            },
            dismissButton = {
                TextButton({ isSelectPathDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

/**
 * 显示一个 Material 设计风格的横幅，用于处理设备的连接请求。
 *
 * @param socketDevice 表示请求连接的设备实例，包含设备的详细信息。
 */
@OptIn(ExperimentalTime::class)
@Composable
fun MaterialBannerDeviceConnect(socketDevice: SocketDevice) {
    val database = koinInject<FileManagerDatabase>()
    val deviceState = koinInject<DeviceState>()
    val roleState = koinInject<DeviceRoleState>()
    val scope = rememberCoroutineScope()

    var expanded by remember { mutableStateOf(false) }
    var showRoleDialog by remember { mutableStateOf(false) }
    var pendingConnectionType by remember { mutableStateOf(APPROVED) }

    val remainingConnectionTime =
        (CONNECT_TIMEOUT + ((deviceState.connectionRequest[socketDevice.id]!!.second - Clock.System.now()
            .toEpochMilliseconds()) / 1000L)).toInt()
    var timeRemaining by remember { mutableStateOf(remainingConnectionTime) } // 10 minutes in seconds


    LaunchedEffect(socketDevice.id) {
        while (deviceState.connectionRequest[socketDevice.id]?.first == WAITING && timeRemaining > 0) {
            delay(1000)
            timeRemaining =
                (CONNECT_TIMEOUT + ((deviceState.connectionRequest[socketDevice.id]!!.second - Clock.System.now()
                    .toEpochMilliseconds()) / 1000L)).toInt()
        }
    }

    val timeText = remember(timeRemaining) {
        val minutes = timeRemaining / 60
        val seconds = timeRemaining % 60
        if (minutes == 0) "${seconds}秒" else "${minutes}分${seconds}秒"
    }

    fun handleConnectionRequest(connectionType: DeviceConnectType) {
        scope.launch {
            when (
                val result = handleDeviceConnectRequest(
                    socketDevice = socketDevice,
                    connectionType = connectionType,
                    database = database,
                    deviceState = deviceState
                )
            ) {
                is DeviceConnectActionResult.RequiresRoleSelection -> {
                    pendingConnectionType = result.pendingType
                    showRoleDialog = true
                }

                DeviceConnectActionResult.Completed -> Unit
            }
            expanded = false
        }
    }

    MaterialBanner(
        message = "${socketDevice.name} 请求和您创建连接。\n${timeText} 后将会自动拒绝。",
        actionLabel = "同意",
        onActionClick = { handleConnectionRequest(APPROVED) },
        menu = {
            Box(modifier = Modifier.wrapContentSize(Alignment.TopStart)) {
                IconButton({ expanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "菜单",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("自动同意") },
                        onClick = { handleConnectionRequest(AUTO_CONNECT) }
                    )
                    DropdownMenuItem(
                        text = { Text("自动拒绝") },
                        onClick = { handleConnectionRequest(PERMANENTLY_BANNED) }
                    )
                    DropdownMenuItem(
                        text = { Text("拒绝") },
                        onClick = {
                            deviceState.updateConnectionRequest(
                                deviceId = socketDevice.id,
                                connectionType = REJECTED,
                                requestedAt = deviceState.connectionRequest[socketDevice.id]!!.second,
                                deviceName = socketDevice.name
                            )
                            expanded = false
                        }
                    )
                }
            }
        }
    )

    // 角色选择弹窗
    if (showRoleDialog) {
        var selectedRole by remember { mutableStateOf("") }

        AlertDialog(
            title = { Text("选择设备角色") },
            text = {
                Column {
                    Text("请为设备 \"${socketDevice.name}\" 选择一个角色：")
                    Spacer(modifier = Modifier.height(16.dp))

                    roleState.roles.forEach { role ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedRole = role.name },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedRole == role.name,
                                onClick = { selectedRole = role.name }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(role.name)
                        }
                    }
                }
            },
            onDismissRequest = {
                showRoleDialog = false
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            // 找到选中的角色ID
                            val selectedRoleId = roleState.roles.find { it.name == selectedRole }?.id ?: -1

                            handleDeviceConnectRequest(
                                socketDevice = socketDevice,
                                connectionType = pendingConnectionType,
                                database = database,
                                deviceState = deviceState,
                                roleId = selectedRoleId
                            )

                            showRoleDialog = false
                        }
                    },
                    enabled = selectedRole.isNotEmpty()
                ) {
                    Text("确认")
                }
            },
            dismissButton = {
                TextButton({
                    deviceState.updateConnectionRequest(
                        deviceId = socketDevice.id,
                        connectionType = REJECTED,
                        requestedAt = deviceState.connectionRequest[socketDevice.id]!!.second,
                        deviceName = socketDevice.name
                    )
                    showRoleDialog = false
                }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
fun MaterialBanner(
    icon: @Composable (() -> Unit)? = null,
    menu: @Composable (() -> Unit)? = null,
    message: String,
    actionLabel: String,
    onActionClick: () -> Unit,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(0.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                icon()

                Spacer(modifier = Modifier.width(8.dp))
            }

            // 中间文本
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(8.dp))

            // 操作按钮
            TextButton(onClick = onActionClick) {
                Text(text = actionLabel)
            }

            if (menu != null) {
                menu()
            }

            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss Banner"
                    )
                }
            }
        }
    }
}
