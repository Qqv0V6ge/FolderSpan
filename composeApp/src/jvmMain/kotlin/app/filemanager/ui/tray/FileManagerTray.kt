package app.filemanager.ui.tray

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.ApplicationScope
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.ConnectType.*
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.SocketClientIPEnum
import app.filemanager.service.http.getAllIPAddresses
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.SettingsUtils
import com.kdroid.composetray.tray.api.Tray
import filemanager.composeapp.generated.resources.Res
import filemanager.composeapp.generated.resources.tray_icon
import org.jetbrains.compose.resources.painterResource
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
@Composable
fun ApplicationScope.FileManagerTray(
    isTraySupported: Boolean,
    onOpenApp: () -> Unit,
    onRequestNewDevice: (SocketDevice) -> Unit,
    onExit: () -> Unit
) {
    if (!isTraySupported) return
    val trayIcon = painterResource(Res.drawable.tray_icon)

    val mainState = koinInject<MainState>()
    val deviceState = koinInject<DeviceState>()
    val fileState = koinInject<FileState>()
    val loadingDevices by deviceState.loadingDevices.collectAsState()
    val scope = rememberCoroutineScope()

    fun updateDeviceStateAndConnect(
        device: SocketDevice,
        connectType: ConnectType,
        shouldConnect: Boolean = false
    ) {
        fun updateDeviceConnectType(deviceId: String, newConnectType: ConnectType) {
            deviceState.devices.removeAll { it.id == deviceId }
            val updatedDevices = deviceState.socketDevices.map {
                if (it.id == deviceId) it.withCopy(connectType = newConnectType) else it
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

    Tray(
        icon = trayIcon,
        tooltip = "FileManager",
        primaryAction = { onOpenApp() }
    ) {
        SubMenu(label = "设备(${deviceState.socketDevices.size})") {
            val scanLabel = if (loadingDevices) "扫描设备(扫描中)" else "扫描设备"
            Item(label = scanLabel, isEnabled = !loadingDevices) {
                if (loadingDevices) return@Item
                scope.launch {
                    deviceState.scanner(
                        getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                        SettingsUtils.fileShare.getPort()
                    )
                }
            }
            Divider()
            val connectedDevices = deviceState.socketDevices.filter { it.connectType == Connect }
            SubMenu(label = "已连接设备(${connectedDevices.size})") {
                if (connectedDevices.isEmpty()) {
                    Item(label = "暂无已连接设备", isEnabled = false)
                } else {
                    connectedDevices.forEach { device ->
                        SubMenu(label = device.name) {
                            Item(label = "打开") {
                                onOpenApp()
                                deviceState.devices.firstOrNull { it.id == device.id }?.let {
                                    fileState.updateDesk(FileProtocol.Device, it)
                                }
                            }
                            Item(label = "断开连接") {
                                if (device.httpClient?.disconnect() == true) {
                                    updateDeviceStateAndConnect(device, UnConnect)
                                    deviceState.devices.remove(
                                        deviceState.devices.firstOrNull { it.id == device.id }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val unconnectedDevices = deviceState.socketDevices.filter { it.connectType != Connect }
            SubMenu(label = "未连接设备(${unconnectedDevices.size})") {
                if (unconnectedDevices.isEmpty()) {
                    Item(label = "暂无未连接设备", isEnabled = false)
                } else {
                    unconnectedDevices.forEach { device ->
                        val statusLabel = when (device.connectType) {
                            UnConnect -> "未连接"
                            Fail -> "连接失败"
                            Loading -> "连接中"
                            New -> "新-未连接"
                            Rejected -> "拒绝连接"
                            Connect -> "已连接"
                        }
                        Item(label = "${device.name} ($statusLabel)") {
                            when (device.connectType) {
                                UnConnect, Fail, Rejected -> {
                                    updateDeviceStateAndConnect(
                                        device,
                                        Loading,
                                        shouldConnect = true
                                    )
                                }

                                New -> {
                                    onOpenApp()
                                    onRequestNewDevice(device)
                                }

                                Loading -> {
                                    device.httpClient?.disconnect()
                                    updateDeviceStateAndConnect(device, UnConnect)
                                }

                                Connect -> Unit
                            }
                        }
                    }
                }
            }
        }
        Item(label = "简易分享") {
            onOpenApp()
            mainState.requestOpenScreen(FileShareScreen)
        }
        Divider()
        Item(label = "退出") {
            dispose()
            onExit()
        }
    }
}
