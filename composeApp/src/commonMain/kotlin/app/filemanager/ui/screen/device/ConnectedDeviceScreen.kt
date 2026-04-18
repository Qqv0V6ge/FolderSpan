package app.filemanager.ui.screen.device

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.components.dialog.DisconnectAllDevicesDialog
import app.filemanager.ui.components.dialog.DisconnectDeviceDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.executeAsOneOrNullAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import app.filemanager.db.Device as DatabaseDevice

/**
 * 正在连接的设备屏幕
 * 显示当前连接到服务器的远程设备列表
 *
 * 主要功能：
 * - 显示远程连接设备列表：展示通过remoteDeviceConnections连接的设备
 * - 连接状态显示：显示设备的连接状态和信息
 * - 断开连接：允许手动断开特定设备的连接
 * - 实时更新：实时显示连接状态变化
 */
class ConnectedDeviceScreen : Screen {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val deviceCertificateState = koinInject<DeviceCertificateState>()
        val database = koinInject<FileManagerDatabase>()
        val scope = rememberCoroutineScope()

        // 连接设备相关状态
        var showDisconnectDialog by remember { mutableStateOf(false) } // 是否显示断开连接确认对话框
        var selectedDevice by remember { mutableStateOf<DatabaseDevice?>(null) } // 当前选中的设备
        var showDisconnectAllDialog by remember { mutableStateOf(false) } // 是否显示断开所有连接确认对话框

        // 通过数据库获取连接的设备列表，而不是通过socketDevices
        var connectedDevices by remember { mutableStateOf(emptyList<DatabaseDevice>()) }

        // 加载连接的设备数据
        LaunchedEffect(deviceState.remoteDeviceConnections.keys.toList()) {
            scope.launch(Dispatchers.Default) {
                val connectedDeviceIds = deviceState.remoteDeviceConnections.keys.toList()
                if (connectedDeviceIds.isNotEmpty()) {
                    // 通过数据库查询获取设备信息，避免依赖内存中的socketDevices
                    val devices = connectedDeviceIds.mapNotNull { deviceId ->
                        database.deviceQueries.queryById(deviceId).executeAsOneOrNullAwait()
                    }
                    connectedDevices = devices
                } else {
                    connectedDevices = emptyList()
                }
            }
        }

        /**
         * 断开设备连接的处理逻辑
         * 关闭RPC连接并从连接映射中移除设备
         */
        fun disconnectDevice() {
            selectedDevice?.let { device ->
                scope.launch {
                    deviceCertificateState.removeDeviceToken(device.id)
                    // 从连接列表中移除设备ID
                    deviceState.remoteDeviceConnections.remove(device.id)

                    // 从connectedDevices列表中移除设备
                    connectedDevices = connectedDevices.filter { item -> item.id != device.id }

                    // 重置对话框状态
                    showDisconnectDialog = false
                    selectedDevice = null
                }
            }
        }

        // 断开连接确认对话框
        if (showDisconnectDialog && selectedDevice != null) {
            DisconnectDeviceDialog(
                selectedDevice = selectedDevice!!,
                onConfirm = { disconnectDevice() },
                onDismiss = { showDisconnectDialog = false }
            )
        }

        // 断开所有连接确认对话框
        if (showDisconnectAllDialog) {
            DisconnectAllDevicesDialog(
                onConfirm = {
                    scope.launch {
                        // 清空连接列表
                        deviceState.remoteDeviceConnections.clear()
                        // 清空connectedDevices列表
                        connectedDevices = emptyList()
                    }
                    showDisconnectAllDialog = false
                },
                onDismiss = { showDisconnectAllDialog = false }
            )
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("正在连接的设备") },
                    navigationIcon = {
                        IconButton(
                            onClick = { navigator.pop() }
                        ) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (connectedDevices.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    showDisconnectAllDialog = true
                                }
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "关闭所有连接")
                            }
                        }
                    }
                )
            }
        ) { padding ->
            // 设备列表
            GridList(
                modifier = Modifier.padding(padding),
                errorState = if (connectedDevices.isEmpty()) {
                    GridListErrorState.EmptyData()
                } else {
                    null
                }
            ) {
                items(
                    items = connectedDevices,
                    key = { device -> device.id }
                ) { device ->
                    ConnectedDeviceListItem(
                        device = device,
                        onDisconnectClick = {
                            selectedDevice = device
                            showDisconnectDialog = true
                        }
                    )
                }
            }
        }
    }

    /**
     * 连接设备列表项
     * 显示设备图标、名称、设备ID、连接时长和断开连接按钮
     *
     * @param device 连接的设备信息
     * @param onDisconnectClick 断开连接点击回调
     */
    @Composable
    private fun ConnectedDeviceListItem(
        device: DatabaseDevice,
        onDisconnectClick: () -> Unit
    ) {
        ListItem(
            headlineContent = { Text(device.name) },
            leadingContent = {
                device.type.DeviceIcon()
            },
            trailingContent = {
                IconButton(
                    onClick = onDisconnectClick
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "断开连接"
                    )
                }
            }
        )
    }

}
