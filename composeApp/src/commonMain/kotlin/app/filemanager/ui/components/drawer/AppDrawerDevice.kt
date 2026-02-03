package app.filemanager.ui.components.drawer

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.DeviceIcon
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.ConnectType.*
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.components.buttons.IpsButton
import app.filemanager.ui.screen.device.DeviceConnectionManagementScreen
import app.filemanager.ui.screen.device.DeviceConnectionManagementTab
import app.filemanager.ui.screen.device.DeviceSettingsScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.utils.SettingsUtils
import app.filemanager.utils.awaitDatabaseReady
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

// 通用的设备状态更新函数
private fun updateDeviceStateAndConnect(
    fileState: FileState,
    deviceState: DeviceState,
    scope: CoroutineScope,
    device: SocketDevice,
    connectType: ConnectType,
    shouldConnect: Boolean = false
) {
    // 通用的设备状态更新逻辑
    fun updateDeviceConnectType(deviceId: String, newConnectType: ConnectType) {
        deviceState.devices.removeAll { item -> item.id == deviceId }
        val updatedDevices = deviceState.socketDevices.map { item ->
            if (item.id == deviceId) {
                val keepClient = newConnectType == Connect || newConnectType == Loading
                item.withCopy(connectType = newConnectType, httpClient = if (keepClient) item.httpClient else null)
            } else {
                item
            }
        }
        deviceState.socketDevices.clear()
        deviceState.socketDevices.addAll(updatedDevices)
    }

    updateDeviceConnectType(device.id, connectType)

    if (shouldConnect) {
        scope.launch {
            try {
                deviceState.connect(device)
            } catch (e: Exception) {
                updateDeviceConnectType(device.id, Fail)
                fileState.updateDesk(FileProtocol.Local, Local())
            }
        }
    }
}

@Composable
fun AppDrawerDevice() {
    val mainState = koinInject<MainState>()
    val fileState = koinInject<FileState>()

    val drawerState = koinInject<DrawerState>()
    val isExpandDevice by drawerState.isExpandDevice.collectAsState()

    val deviceState = koinInject<DeviceState>()
    val networkState = koinInject<NetworkState>()
    val loadingDevices by deviceState.loadingDevices.collectAsState()

    val infiniteTransition = rememberInfiniteTransition()
    val rotation by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = if (loadingDevices) 0f else 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 1500,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        )
    )

    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        networkState.loadPersisted()
    }

    var socketDevice by remember {
        mutableStateOf<SocketDevice?>(null)
    }

    AppDrawerItem(
        "设备(${deviceState.socketDevices.size})",
        actions = {
            Row {
                Icon(
                    Icons.Default.Add,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp)).clickable {
                        deviceState.updateDeviceAdd(true)
                    }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Sync,
                    null,
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .graphicsLayer {
                            rotationZ = rotation
                        }
                        .alpha(if (loadingDevices) 0.5f else 1f)
                        .clickable {
                            if (loadingDevices) return@clickable
                            scope.launch(Dispatchers.Default) {
                                deviceState.scanner(
                                    getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                                    SettingsUtils.fileShare.getPort()
                                )
                            }
                        }
                )
                Spacer(Modifier.width(8.dp))
                IpsButton()
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Settings,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable {
                            mainState.pushScreen(DeviceSettingsScreen())
                        }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.AutoMirrored.Default.List,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable {
                            mainState.pushScreen(DeviceConnectionManagementScreen(DeviceConnectionManagementTab.Devices))
                        }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (isExpandDevice) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { drawerState.updateExpandDevice(!isExpandDevice) }
                )
            }
        }
    ) {
        if (!isExpandDevice) return@AppDrawerItem
        for ((index, device) in deviceState.socketDevices.sortedByDescending { item -> item.httpClient != null }
            .withIndex()) {
            NavigationDrawerItem(
                icon = {
                    if (device.connectType == Loading) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        return@NavigationDrawerItem
                    }

                    device.type.DeviceIcon()
                },
                badge = {
                    when (device.connectType) {
                        Connect -> Icon(
                            Icons.Default.Close,
                            "取消连接",
                            Modifier
                                .clip(RoundedCornerShape(25.dp))
                                .clickable {
                                    if (device.httpClient?.disconnect() == true) {
                                        // 安全地更新设备状态，避免索引越界
                                        updateDeviceStateAndConnect(fileState, deviceState, scope, device, UnConnect)
                                        deviceState.devices.remove(deviceState.devices.firstOrNull { item -> item.id == device.id })
                                    }
                                }
                        )

                        Fail -> Badge { Text("连接失败") }
                        UnConnect -> Badge { Text("未连接") }
                        Loading -> Badge(
                            containerColor = MaterialTheme.colorScheme.tertiary
                        ) { Text("连接中") }

                        New -> Badge { Text("新-未连接") }
                        Rejected -> Badge { Text("拒绝连接") }
                    }
                },
                label = { Text(device.name) },
                selected = false,
                onClick = {
                    when (device.connectType) {
                        UnConnect, Fail, Rejected -> {
                            // 连接设备并更新状态
                            updateDeviceStateAndConnect(
                                fileState,
                                deviceState,
                                scope,
                                device,
                                Loading,
                                shouldConnect = true
                            )
                        }

                        New -> {
                            socketDevice = device
                        }

                        Connect -> {
                            deviceState.devices.firstOrNull { item -> item.id == device.id }?.let { item ->
                                fileState.updateDesk(FileProtocol.Device, item)
                            }
                        }

                        Loading -> {
                            // 取消连接中的状态
                            device.httpClient?.disconnect()
                            updateDeviceStateAndConnect(fileState, deviceState, scope, device, UnConnect)
                        }
                    }
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }
    }

    if (socketDevice != null) {
        DeviceConnectNewDialog(
            socketDevice!!,
            onCancel = { socketDevice = null },
        )
    }
}

@Composable
fun DeviceConnectNewDialog(
    socketDevice: SocketDevice,
    onCancel: () -> Unit
) {
    val database = koinInject<FileManagerDatabase>()
    val fileState = koinInject<FileState>()
    val deviceState = koinInject<DeviceState>()
    val scope = rememberCoroutineScope()

    val onConnect: (Boolean) -> Unit = { isAuto ->
        scope.launch {
            database.deviceConnectQueries.insert(
                id = socketDevice.id,
                connectionType = if (isAuto) DeviceConnectType.AUTO_CONNECT else DeviceConnectType.WAITING,
                category = DeviceCategory.CLIENT,
                -1
            ).awaitDatabaseReady()
            // 连接设备并更新状态
            updateDeviceStateAndConnect(fileState, deviceState, scope, socketDevice, Loading, shouldConnect = true)
            onCancel()
        }
    }

    AlertDialog(
        onDismissRequest = { onCancel() },
        title = {
            Text(text = "连接新设备")
        },
        text = {
            Text(text = "发现新设备「${socketDevice.name}」，是否要进行连接？")
        },
        confirmButton = {
            TextButton(onClick = { onConnect(false) }) {
                Text("连接")
            }
            TextButton(onClick = { onConnect(true) }) {
                Text("自动连接")
            }
        },
        dismissButton = {
            TextButton(onClick = { onCancel() }) {
                Text("取消")
            }
        },
    )
}
