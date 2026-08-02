package com.folderspan.ui.components.drawer

import strings.AppStrings

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.extensions.DeviceIcon
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.ConnectType.*
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.ui.components.buttons.IpsButton
import com.folderspan.ui.screen.device.DeviceScreen
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.DrawerState
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.awaitDatabaseReady
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

internal data class AppDrawerDeviceUiState(
    val mainState: MainState,
    val fileState: FileState,
    val deviceState: DeviceState,
    val drawerState: DrawerState,
    val currentDesk: DiskBase,
    val isExpanded: Boolean,
    val loadingDevices: Boolean,
    val scanIpAddresses: List<String>,
    val socketDeviceCount: Int,
    val httpDevices: List<SocketDevice>,
    val webRtcDevices: List<SocketDevice>,
    val pendingSocketDevice: SocketDevice?,
    val onRequireNewDeviceDialog: (SocketDevice) -> Unit,
    val onDismissNewDeviceDialog: () -> Unit,
)

@Composable
internal fun rememberAppDrawerDeviceUiState(): AppDrawerDeviceUiState {
    val mainState = koinInject<MainState>()
    val fileState = koinInject<FileState>()
    val currentDesk by fileState.deskType.collectAsState()

    val drawerState = koinInject<DrawerState>()
    val isExpandDevice by drawerState.isExpandDevice.collectAsState()

    val deviceState = koinInject<DeviceState>()
    val networkState = koinInject<NetworkState>()
    val loadingDevices by deviceState.loadingDevices.collectAsState()
    val scanIpAddresses by produceState<List<String>>(
        initialValue = emptyList(),
        key1 = isExpandDevice,
    ) {
        value = withContext(Dispatchers.Default) {
            getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP)
        }
    }

    LaunchedEffect(networkState) {
        networkState.loadPersisted()
    }

    var pendingSocketDevice by remember {
        mutableStateOf<SocketDevice?>(null)
    }
    val socketDevices = deviceState.socketDevices.toList()
    val groupedDevices = remember(socketDevices) {
        val sortedDevices = appDrawerSocketDevicesInDisplayOrder(socketDevices)
        sortedDevices.filter { item -> item.transportType == DeviceTransportType.Http } to
            sortedDevices.filter { item -> item.transportType == DeviceTransportType.WebRtc }
    }

    return AppDrawerDeviceUiState(
        mainState = mainState,
        fileState = fileState,
        deviceState = deviceState,
        drawerState = drawerState,
        currentDesk = currentDesk,
        isExpanded = isExpandDevice,
        loadingDevices = loadingDevices,
        scanIpAddresses = scanIpAddresses,
        socketDeviceCount = socketDevices.size,
        httpDevices = groupedDevices.first,
        webRtcDevices = groupedDevices.second,
        pendingSocketDevice = pendingSocketDevice,
        onRequireNewDeviceDialog = { device -> pendingSocketDevice = device },
        onDismissNewDeviceDialog = { pendingSocketDevice = null },
    )
}

internal fun LazyListScope.appDrawerDevice(uiState: AppDrawerDeviceUiState) {
    item(
        key = "drawer_device_header",
        contentType = "drawer_group_header",
    ) {
        AppDrawerHeader(
            title = AppStrings.ui_device_arg0.format(arg0 = (uiState.socketDeviceCount).toString()),
            actions = { AppDrawerDeviceActions(uiState) },
        )
    }

    if (uiState.isExpanded && uiState.httpDevices.isNotEmpty()) {
        item(
            key = "drawer_device_http_label",
            contentType = "drawer_device_section_label",
        ) {
            DeviceTransportSectionLabel("HTTP")
        }
        items(
            items = uiState.httpDevices,
            key = { device -> "drawer_device_http_${device.id}" },
            contentType = { "drawer_device_row" },
        ) { device ->
            DeviceDrawerStateListItem(
                device = device,
                selected = isSelectedDevice(uiState.currentDesk, device),
                fileState = uiState.fileState,
                deviceState = uiState.deviceState,
                onRequireNewDeviceDialog = uiState.onRequireNewDeviceDialog,
            )
        }
    }

    if (uiState.isExpanded && uiState.webRtcDevices.isNotEmpty()) {
        item(
            key = "drawer_device_webrtc_label",
            contentType = "drawer_device_section_label",
        ) {
            DeviceTransportSectionLabel("WebRTC")
        }
        items(
            items = uiState.webRtcDevices,
            key = { device -> "drawer_device_webrtc_${device.id}" },
            contentType = { "drawer_device_row" },
        ) { device ->
            DeviceDrawerStateListItem(
                device = device,
                selected = isSelectedDevice(uiState.currentDesk, device),
                fileState = uiState.fileState,
                deviceState = uiState.deviceState,
                onRequireNewDeviceDialog = uiState.onRequireNewDeviceDialog,
            )
        }
    }

    item(
        key = "drawer_device_footer",
        contentType = "drawer_group_spacing",
    ) {
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AppDrawerDeviceActions(uiState: AppDrawerDeviceUiState) {
    val showNetworkActions = appDrawerDeviceNetworkActionsVisible(uiState.scanIpAddresses)
    val infiniteTransition = rememberInfiniteTransition()
    val rotation by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = if (uiState.loadingDevices) 0f else 360f,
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
        targetValue = if (uiState.loadingDevices) 1.35f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 650,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        )
    )
    val scope = rememberCoroutineScope()

    Row {
        Icon(
            Icons.Default.Add,
            null,
            Modifier.clip(RoundedCornerShape(25.dp)).clickable {
                uiState.deviceState.updateDeviceAdd(true)
            }
        )
        if (showNetworkActions) {
            Spacer(Modifier.width(8.dp))
            Icon(
                if (uiState.loadingDevices) Icons.Default.Pause else Icons.Default.Sync,
                if (uiState.loadingDevices) AppStrings.ui_pause_scanning else AppStrings.ui_scanning_device,
                Modifier
                    .clip(RoundedCornerShape(25.dp))
                    .graphicsLayer {
                        rotationZ = if (uiState.loadingDevices) 0f else rotation
                        scaleX = scannerScale
                        scaleY = scannerScale
                    }
                    .clickable {
                        if (uiState.loadingDevices) {
                            uiState.deviceState.pauseScanner()
                            return@clickable
                        }
                        scope.launch(Dispatchers.Default) {
                            val latestIpAddresses = getAllIPAddresses(
                                type = SocketClientIPEnum.IPV4_UP
                            )
                            uiState.deviceState.scanner(
                                latestIpAddresses,
                                SettingsUtils.fileShare.getPort(),
                                resumeIfPaused = true
                            )
                        }
                    }
            )
            Spacer(Modifier.width(8.dp))
            IpsButton(uiState.scanIpAddresses)
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Default.Settings,
            null,
            Modifier.clip(RoundedCornerShape(25.dp))
                .clickable {
                    uiState.mainState.pushScreen(DeviceScreen())
                }
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            if (uiState.isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            null,
            Modifier.clip(RoundedCornerShape(25.dp))
                .clickable { uiState.drawerState.updateExpandDevice(!uiState.isExpanded) }
        )
    }
}

@Composable
internal fun AppDrawerDeviceDialog(uiState: AppDrawerDeviceUiState) {
    uiState.pendingSocketDevice?.let { socketDevice ->
        DeviceConnectNewDialog(
            socketDevice,
            onCancel = uiState.onDismissNewDeviceDialog,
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
                    AppStrings.ui_cancel_connection,
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable { onCancelConnectionClick() }
                )

                Fail -> Badge { Text(AppStrings.ui_connection_failed) }
                UnConnect -> Badge { Text(AppStrings.ui_not_connected) }
                Loading -> Badge(
                    containerColor = MaterialTheme.colorScheme.tertiary
                ) { Text(AppStrings.ui_connecting) }

                New -> Badge { Text(AppStrings.ui_new_not_connected) }
                Rejected -> Badge { Text(AppStrings.ui_connection_refused) }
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
    return currentDevice.id == device.id && when (device.transportType) {
        DeviceTransportType.Http -> currentDevice.host.isNotEmpty()
        DeviceTransportType.WebRtc -> currentDevice.host.isEmpty()
    }
}

@Composable
fun DeviceConnectNewDialog(
    socketDevice: SocketDevice,
    onCancel: () -> Unit
) {
    val database = koinInject<FolderSpanDatabase>()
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
            Text(text = AppStrings.ui_connect_new_devices)
        },
        text = {
            Text(text = AppStrings.ui_new_device_arg0_was_found_do_you_want_connect.format(arg0 = (socketDevice.name).toString()))
        },
        confirmButton = {
            TextButton(onClick = { onConnect(false) }) {
                Text(AppStrings.ui_connect)
            }
            TextButton(onClick = { onConnect(true) }) {
                Text(AppStrings.ui_automatically_connect)
            }
        },
        dismissButton = {
            TextButton(onClick = { onCancel() }) {
                Text(AppStrings.ui_cancel)
            }
        },
    )
}
