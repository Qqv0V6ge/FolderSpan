package app.filemanager.ui.screen.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.db.FileManagerDatabase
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
import app.filemanager.ui.components.AppScaffold
import app.filemanager.ui.components.IpsButton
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

        var pendingNewDevice by remember { mutableStateOf<SocketDevice?>(null) }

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
                deviceState.devices.removeAll { it.id == deviceId }
            }
        }

        fun connectDevice(device: SocketDevice) {
            updateSocketDevice(device.id, Loading)
            scope.launch {
                try {
                    deviceState.connect(device)
                } catch (_: Exception) {
                    updateSocketDevice(device.id, Fail)
                    fileState.updateDesk(FileProtocol.Local, Local())
                }
            }
        }

        fun disconnectDevice(device: SocketDevice) {
            if (device.httpClient?.disconnect() == true) {
                updateSocketDevice(device.id, UnConnect)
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
                                    scope.launch {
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
                                    modifier = Modifier.alpha(if (loadingDevices) 0.5f else 1f)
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
                        DeviceConnectionManagementTab.Devices to "设备",
                        DeviceConnectionManagementTab.Connected to "连接设备"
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
                        val devices = deviceState.socketDevices.sortedByDescending { it.httpClient != null }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(devices, key = { it.id }) { device ->
                                ListItem(
                                    headlineContent = { Text(device.name) },
                                    supportingContent = {
                                        Text(
                                            when (device.connectType) {
                                                Connect -> "已连接"
                                                UnConnect -> "未连接"
                                                Fail -> "连接失败"
                                                Loading -> "连接中"
                                                New -> "新设备"
                                                Rejected -> "拒绝连接"
                                            }
                                        )
                                    },
                                    leadingContent = {
                                        if (device.connectType == Loading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.padding(4.dp),
                                                strokeWidth = 3.dp
                                            )
                                        } else {
                                            device.type.DeviceIcon()
                                        }
                                    },
                                    trailingContent = {
                                        Row {
                                            when (device.connectType) {
                                                Connect -> IconButton(onClick = { disconnectDevice(device) }) {
                                                    Icon(Icons.Default.Close, contentDescription = "断开连接")
                                                }
                                                UnConnect, Fail, Rejected -> IconButton(onClick = { connectDevice(device) }) {
                                                    Icon(Icons.Default.Link, contentDescription = "连接")
                                                }
                                                Loading -> IconButton(
                                                    onClick = {
                                                        device.httpClient?.disconnect()
                                                        updateSocketDevice(device.id, UnConnect)
                                                    }
                                                ) {
                                                    Icon(Icons.Default.Close, contentDescription = "取消连接")
                                                }
                                                New -> IconButton(onClick = { pendingNewDevice = device }) {
                                                    Icon(Icons.Default.Add, contentDescription = "连接新设备")
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.clickable {
                                        when (device.connectType) {
                                            Connect -> {
                                                deviceState.devices.firstOrNull { it.id == device.id }?.let {
                                                    fileState.updateDesk(FileProtocol.Device, it)
                                                }
                                            }
                                            UnConnect, Fail, Rejected -> connectDevice(device)
                                            Loading -> {
                                                device.httpClient?.disconnect()
                                                updateSocketDevice(device.id, UnConnect)
                                            }
                                            New -> pendingNewDevice = device
                                        }
                                    }
                                )
                                HorizontalDivider()
                            }
                        }
                    }

                    DeviceConnectionManagementTab.Connected -> {
                        val outgoingConnected = deviceState.devices.toList()
                        val incomingConnected = incomingConnectedDevices

                        if (outgoingConnected.isEmpty() && incomingConnected.isEmpty()) {
                            Text(
                                "暂无连接设备",
                                modifier = Modifier.padding(horizontal = 16.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            return@AppScaffold
                        }

                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            if (outgoingConnected.isNotEmpty()) {
                                item {
                                    Text(
                                        "我连接的设备",
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                                items(outgoingConnected, key = { it.id }) { device ->
                                    ListItem(
                                        headlineContent = { Text(device.name) },
                                        leadingContent = { device.type.DeviceIcon() },
                                        supportingContent = { Text("可访问") },
                                        trailingContent = {
                                            IconButton(
                                                onClick = {
                                                    deviceState.socketDevices.firstOrNull { it.id == device.id }?.let {
                                                        disconnectDevice(it)
                                                    }
                                                }
                                            ) {
                                                Icon(Icons.Default.Close, contentDescription = "断开连接")
                                            }
                                        },
                                        modifier = Modifier.clickable {
                                            fileState.updateDesk(FileProtocol.Device, device)
                                        }
                                    )
                                    HorizontalDivider()
                                }
                            }

                            if (incomingConnected.isNotEmpty()) {
                                item {
                                    Text(
                                        "连接到我的设备",
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                                items(incomingConnected, key = { it.id }) { device ->
                                    ListItem(
                                        headlineContent = { Text(device.name) },
                                        leadingContent = { device.type.DeviceIcon() },
                                        supportingContent = { Text("已连接") },
                                        trailingContent = {
                                            IconButton(
                                                onClick = {
                                                    scope.launch {
                                                        deviceCertificateState.removeDeviceToken(device.id)
                                                        deviceState.remoteDeviceConnections.remove(device.id)
                                                    }
                                                }
                                            ) {
                                                Icon(Icons.Default.Close, contentDescription = "断开连接")
                                            }
                                        }
                                    )
                                    HorizontalDivider()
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
                onCancel = { pendingNewDevice = null }
            )
        }
    }
}
