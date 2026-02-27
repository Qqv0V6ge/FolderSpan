package app.filemanager.ui.screen.device

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.DeviceType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.DeviceIcon
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.ConnectType.Connect
import app.filemanager.service.data.ConnectType.Fail
import app.filemanager.service.data.ConnectType.Loading
import app.filemanager.service.data.ConnectType.New
import app.filemanager.service.data.ConnectType.Rejected
import app.filemanager.service.data.ConnectType.UnConnect
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.buttons.IpsButton
import app.filemanager.ui.components.drawer.DeviceConnectNewDialog
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.SettingsUtils
import app.filemanager.utils.executeAsOneOrNullAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import app.filemanager.db.Device as DatabaseDevice

enum class DeviceConnectionManagementTab {
    Devices,
    Connected
}

class DeviceConnectionManagementScreen(
    private val initialTab: DeviceConnectionManagementTab = DeviceConnectionManagementTab.Devices
) : Screen {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val mainState = koinInject<MainState>()
        val fileState = koinInject<FileState>()
        val deviceState = koinInject<DeviceState>()
        val deviceCertificateState = koinInject<DeviceCertificateState>()
        val database = koinInject<FileManagerDatabase>()

        var tab by rememberSaveable { mutableStateOf(initialTab) }
        val loadingDevices by deviceState.loadingDevices.collectAsState()
        val scope = rememberCoroutineScope()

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

        val pendingNewDevice by deviceState.pendingConnectNewDevice.collectAsState()

        var incomingConnectedDevices by remember { mutableStateOf(emptyList<DatabaseDevice>()) }
        LaunchedEffect(deviceState.remoteDeviceConnections.keys.toList()) {
            val devices = withContext(Dispatchers.Default) {
                val deviceIds = deviceState.remoteDeviceConnections.keys.toList()
                deviceIds.mapNotNull { deviceId ->
                    database.deviceQueries.queryById(deviceId).executeAsOneOrNullAwait()
                }
            }
            incomingConnectedDevices = devices
        }

        fun updateSocketDevice(deviceId: String, connectType: ConnectType) {
            val updated = deviceState.socketDevices.map { device ->
                if (device.id != deviceId) return@map device
                val keepClient = connectType == Connect || connectType == Loading
                device.withCopy(
                    connectType = connectType,
                    httpClient = if (keepClient) device.httpClient else null
                )
            }
            deviceState.socketDevices.clear()
            deviceState.socketDevices.addAll(updated)
            if (connectType != Connect && connectType != Loading) {
                deviceState.devices.removeAll { item ->  item.id == deviceId }
            }
        }

        fun connectDevice(device: SocketDevice) {
            updateSocketDevice(device.id, Loading)
            scope.launch {
                try {
                    deviceState.connect(device)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    updateSocketDevice(device.id, Fail)
                    fileState.updateDesk(FileProtocol.Local, Local())
                }
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("设备连接管理") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (tab == DeviceConnectionManagementTab.Devices) {
                            IconButton(
                                onClick = {
                                    if (loadingDevices) return@IconButton
                                    scope.launch(Dispatchers.Default) {
                                        deviceState.scanner(
                                            getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                                            SettingsUtils.fileShare.getPort()
                                        )
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Default.Sync,
                                    contentDescription = "扫描",
                                    modifier = Modifier
                                        .graphicsLayer { rotationZ = rotation }
                                        .alpha(if (loadingDevices) 0.5f else 1f)
                                )
                            }
                            IconButton(onClick = { deviceState.updateDeviceAdd(true) }) {
                                Icon(Icons.Default.Add, contentDescription = "添加设备")
                            }
                            IpsButton()
                        }
                        IconButton(onClick = { mainState.pushScreen(DeviceSettingsScreen()) }) {
                            Icon(Icons.Default.Settings, contentDescription = "设备设置")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors()
                )
            }
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    listOf(
                        DeviceConnectionManagementTab.Devices to "我访问对方",
                        DeviceConnectionManagementTab.Connected to "对方访问我"
                    ).forEachIndexed { index, (value, label) ->
                        SegmentedButton(
                            selected = tab == value,
                            onClick = { tab = value },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                        ) {
                            Text(label)
                        }
                    }
                }

                when (tab) {
                    DeviceConnectionManagementTab.Devices -> {
                        val devices by remember {
                            derivedStateOf {
                                deviceState.socketDevices.sortedByDescending { item ->  item.httpClient != null }
                            }
                        }
                        GridList(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            exception = if (devices.isEmpty()) EmptyDataException() else null
                        ) {
                            items(devices, key = { item ->  item.id }) { device ->
                                val disconnectAction = if (device.connectType == Connect) {
                                    {
                                        if (device.httpClient?.disconnect() == true) {
                                            updateSocketDevice(device.id, UnConnect)
                                            deviceState.devices.remove(
                                                deviceState.devices.firstOrNull { item ->  item.id == device.id }
                                            )
                                        }
                                    }
                                } else {
                                    null
                                }
                                DeviceConnectionListItem(
                                    device = device,
                                    onDisconnect = disconnectAction,
                                    onClick = {
                                        when (device.connectType) {
                                            UnConnect, Fail, Rejected -> connectDevice(device)
                                            New -> deviceState.requestConnectNewDevice(device)
                                            Connect -> {
                                                deviceState.devices.firstOrNull { item ->  item.id == device.id }?.let { item ->
                                                    fileState.updateDesk(FileProtocol.Device, item)
                                                }
                                            }

                                            Loading -> {
                                                device.httpClient?.disconnect()
                                                updateSocketDevice(device.id, UnConnect)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }

                    DeviceConnectionManagementTab.Connected -> {
                        val connectedSocketDevices by remember {
                            derivedStateOf {
                                deviceState.socketDevices.filter { device ->
                                    deviceState.remoteDeviceConnections.containsKey(device.id)
                                }
                            }
                        }
                        val connectedSocketDeviceIds = remember(connectedSocketDevices) {
                            connectedSocketDevices.map { item ->  item.id }.toSet()
                        }
                        val connectedDatabaseDevices = remember(incomingConnectedDevices, connectedSocketDeviceIds) {
                            incomingConnectedDevices.filterNot { item ->  item.id in connectedSocketDeviceIds }
                        }
                        val hasConnectedDevices = connectedSocketDevices.isNotEmpty() || connectedDatabaseDevices.isNotEmpty()

                        GridList(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            exception = if (hasConnectedDevices) null else EmptyDataException()
                        ) {
                            if (hasConnectedDevices) {
                                items(connectedSocketDevices, key = { item ->  item.id }) { device ->
                                    ConnectedDeviceListItem(
                                        name = device.name,
                                        onDisconnect = {
                                            scope.launch {
                                                deviceCertificateState.removeDeviceToken(device.id)
                                                deviceState.remoteDeviceConnections.remove(device.id)
                                            }
                                        },
                                        type = device.type
                                    )
                                }

                                items(connectedDatabaseDevices, key = { item ->  item.id }) { device ->
                                    ConnectedDeviceListItem(
                                        name = device.name,
                                        onDisconnect = {
                                            scope.launch {
                                                deviceCertificateState.removeDeviceToken(device.id)
                                                deviceState.remoteDeviceConnections.remove(device.id)
                                            }
                                        },
                                        type = device.type
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (pendingNewDevice != null) {
            DeviceConnectNewDialog(
                socketDevice = pendingNewDevice!!,
                onCancel = { deviceState.consumeConnectNewDevice() }
            )
        }
    }

    @Composable
    private fun DeviceConnectionListItem(
        device: SocketDevice,
        onClick: () -> Unit,
        onDisconnect: (() -> Unit)?
    ) {
        val statusText = when (device.connectType) {
            Connect -> "已连接"
            Fail -> "连接失败"
            UnConnect -> "未连接"
            Loading -> "连接中"
            New -> "新-未连接"
            Rejected -> "拒绝连接"
        }

        ListItem(
            headlineContent = { Text(device.name) },
            supportingContent = { Text(statusText) },
            leadingContent = {
                if (device.connectType == Loading) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                } else {
                    device.type.DeviceIcon()
                }
            },
            trailingContent = {
                when (device.connectType) {
                    Connect -> {
                        if (onDisconnect != null) {
                            IconButton(onClick = onDisconnect) {
                                Icon(Icons.Default.Close, contentDescription = "取消连接")
                            }
                        }
                    }

                    Fail -> Badge { Text("连接失败") }
                    UnConnect -> Badge { Text("未连接") }
                    Loading -> Badge(
                        containerColor = MaterialTheme.colorScheme.tertiary
                    ) { Text("连接中") }

                    New -> Badge { Text("新-未连接") }
                    Rejected -> Badge { Text("拒绝连接") }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() }
        )
    }

    @Composable
    private fun ConnectedDeviceListItem(
        name: String,
        type: DeviceType,
        onDisconnect: () -> Unit
    ) {
        ListItem(
            headlineContent = { Text(name) },
            supportingContent = {
                Text(
                    "已连接",
                    maxLines = 1,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            leadingContent = { type.DeviceIcon() },
            trailingContent = {
                IconButton(onClick = onDisconnect) {
                    Icon(Icons.Default.Close, contentDescription = "断开连接")
                }
            },
            modifier = Modifier
                .fillMaxWidth()
        )
    }
}
