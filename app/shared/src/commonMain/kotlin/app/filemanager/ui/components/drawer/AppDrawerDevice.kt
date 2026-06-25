package app.filemanager.ui.components.drawer

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.DeviceIcon
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.ConnectType.*
import app.filemanager.service.data.DeviceTransportType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.components.buttons.IpsButton
import app.filemanager.ui.screen.device.DeviceScreen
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

internal fun appDrawerSocketDevicesInDisplayOrder(devices: List<SocketDevice>): List<SocketDevice> {
    val sortedDevices = devices.sortedWith(
        compareByDescending<SocketDevice> { item -> item.hasActiveConnection() }
            .thenBy { item -> item.transportType != DeviceTransportType.Http }
            .thenBy { item -> item.name.lowercase() }
    )

    return sortedDevices.filter { item -> item.transportType == DeviceTransportType.Http } +
        sortedDevices.filter { item -> item.transportType == DeviceTransportType.WebRtc }
}

internal fun appDrawerDeviceNetworkActionsVisible(ipAddresses: List<String>): Boolean {
    return ipAddresses.any { item -> item.isNotBlank() }
}

// 通用的设备状态更新函数
private fun updateDeviceStateAndConnect(
    fileState: FileState,
    deviceState: DeviceState,
    scope: CoroutineScope,
    device: SocketDevice,
    connectType: ConnectType,
    shouldConnect: Boolean = false
) {
    deviceState.updateSocketDeviceConnectType(device, connectType)

    if (shouldConnect) {
        scope.launch {
            try {
                deviceState.connect(device)
            } catch (e: Exception) {
                deviceState.updateSocketDeviceConnectType(device, Fail)
                fileState.updateDesk(FileProtocol.Local, Local())
            }
        }
    }
}

@Composable
fun AppDrawerDevice() {
    val mainState = koinInject<MainState>()
    val fileState = koinInject<FileState>()
    val currentDesk by fileState.deskType.collectAsState()

    val drawerState = koinInject<DrawerState>()
    val isExpandDevice by drawerState.isExpandDevice.collectAsState()

    val deviceState = koinInject<DeviceState>()
    val networkState = koinInject<NetworkState>()
    val loadingDevices by deviceState.loadingDevices.collectAsState()
    val scanIpAddresses = getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP)
    val showNetworkActions = appDrawerDeviceNetworkActionsVisible(scanIpAddresses)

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
    val scannerScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (loadingDevices) 1.35f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 650,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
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
                if (showNetworkActions) {
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        if (loadingDevices) Icons.Default.Pause else Icons.Default.Sync,
                        if (loadingDevices) "暂停扫描" else "扫描设备",
                        Modifier
                            .clip(RoundedCornerShape(25.dp))
                            .graphicsLayer {
                                rotationZ = if (loadingDevices) 0f else rotation
                                scaleX = scannerScale
                                scaleY = scannerScale
                            }
                            .clickable {
                                if (loadingDevices) {
                                    deviceState.pauseScanner()
                                    return@clickable
                                }
                                scope.launch(Dispatchers.Default) {
                                    deviceState.scanner(
                                        scanIpAddresses,
                                        SettingsUtils.fileShare.getPort(),
                                        resumeIfPaused = true
                                    )
                                }
                            }
                    )
                    Spacer(Modifier.width(8.dp))
                    IpsButton(scanIpAddresses)
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Settings,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable {
                            mainState.pushScreen(DeviceScreen())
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
        val sortedDevices = appDrawerSocketDevicesInDisplayOrder(deviceState.socketDevices)
        val httpDevices = sortedDevices.filter { item -> item.transportType == DeviceTransportType.Http }
        val webRtcDevices = sortedDevices.filter { item -> item.transportType == DeviceTransportType.WebRtc }

        if (httpDevices.isNotEmpty()) {
            DeviceTransportSectionLabel("HTTP")
            for (device in httpDevices) {
                DeviceDrawerStateListItem(
                    device = device,
                    selected = isSelectedDevice(currentDesk, device),
                    fileState = fileState,
                    deviceState = deviceState,
                    onRequireNewDeviceDialog = { socketDevice = it }
                )
            }
        }

        if (webRtcDevices.isNotEmpty()) {
            DeviceTransportSectionLabel("WebRTC")
            for (device in webRtcDevices) {
                DeviceDrawerStateListItem(
                    device = device,
                    selected = isSelectedDevice(currentDesk, device),
                    fileState = fileState,
                    deviceState = deviceState,
                    onRequireNewDeviceDialog = { socketDevice = it }
                )
            }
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
private fun DeviceTransportSectionLabel(
    title: String
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
internal fun DeviceDrawerListItem(
    device: SocketDevice,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCancelConnectionClick: () -> Unit = {},
) {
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
                        .clickable { onCancelConnectionClick() }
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
        selected = selected,
        onClick = onClick,
        modifier = modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
    )
}

@Composable
private fun DeviceDrawerStateListItem(
    device: SocketDevice,
    selected: Boolean,
    fileState: FileState,
    deviceState: DeviceState,
    onRequireNewDeviceDialog: (SocketDevice) -> Unit
) {
    val scope = rememberCoroutineScope()
    DeviceDrawerListItem(
        device = device,
        selected = selected,
        onClick = {
            when (device.connectType) {
                UnConnect, Fail, Rejected -> {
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
                    onRequireNewDeviceDialog(device)
                }

                Connect -> {
                    deviceState.devices.firstOrNull { item -> item.id == device.id }?.let { item ->
                        fileState.updateDesk(FileProtocol.Device, item)
                    }
                }

                Loading -> {
                    deviceState.disconnectSocketDevice(device)
                    updateDeviceStateAndConnect(fileState, deviceState, scope, device, UnConnect)
                }
            }
        },
        onCancelConnectionClick = {
            if (deviceState.disconnectSocketDevice(device)) {
                updateDeviceStateAndConnect(fileState, deviceState, scope, device, UnConnect)
                deviceState.devices.remove(deviceState.devices.firstOrNull { item -> item.id == device.id })
            }
        }
    )
}

private fun isSelectedDevice(
    currentDesk: DiskBase,
    device: SocketDevice
): Boolean {
    val currentDevice = currentDesk as? Device ?: return false
    if (currentDevice.id != device.id) return false

    return when (device.transportType) {
        DeviceTransportType.Http -> currentDevice.host.isNotEmpty()
        DeviceTransportType.WebRtc -> currentDevice.host.isEmpty()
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
            database.deviceConnectQueries.upsert(
                id = socketDevice.id,
                connectionType = if (isAuto) DeviceConnectType.AUTO_CONNECT else DeviceConnectType.WAITING,
                category = DeviceCategory.CLIENT,
                roleId = -1L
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
