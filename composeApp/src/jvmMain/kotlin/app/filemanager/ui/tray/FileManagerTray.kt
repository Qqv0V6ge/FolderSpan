package app.filemanager.ui.tray

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ApplicationScope
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.Local
import app.filemanager.extensions.randomString
import app.filemanager.openUrl
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.ConnectType.*
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.HttpShareFileServer
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.screen.settings.SettingsScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.SettingsUtils
import com.kdroid.composetray.tray.api.Tray
import filemanager.composeapp.generated.resources.Res
import filemanager.composeapp.generated.resources.tray_icon
import org.jetbrains.compose.resources.painterResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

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
    val fileShareState = koinInject<FileShareState>()
    val httpShareFileServer = HttpShareFileServer.getInstance(fileShareState)
    val loadingDevices by deviceState.loadingDevices.collectAsState()
    val isServerRunning by fileShareState.isHttpServerRunning.collectAsState()
    val autoApprove by fileShareState.autoApprove.collectAsState()
    val autoAuthorizeSameDevice by fileShareState.autoAuthorizeSameDevice.collectAsState()
    val connectPassword by fileShareState.connectPassword.collectAsState()
    var isStoppingService by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun clearDeviceAccessLog(device: Device) {
        val log = fileShareState.deviceRequestLog.remove(device) ?: return
        scope.launch(Dispatchers.Default) {
            log.clear()
        }
    }

    fun copyToClipboard(text: String) {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
    }

    fun buildLinkShareUrl(address: String): String {
        val passwordQuery = if (connectPassword.isNotEmpty()) "?pwd=$connectPassword" else ""
        return "http://$address:${SettingsUtils.easyFileShare.getPort()}/$passwordQuery"
    }

    fun approvePendingLinkDevice(device: Device) {
        fileShareState.approveLinkShareDevice(device.id)
    }

    fun rejectPendingLinkDevice(device: Device) {
        fileShareState.rejectLinkShareDevice(device.id)
    }

    fun rejectAuthorizedLinkDevice(device: Device) {
        val removedAuthorized = fileShareState.authorizedLinkShareDevices.remove(device)
        if (connectPassword.isNotEmpty() && !fileShareState.rejectedLinkShareDevices.contains(device)) {
            fileShareState.rejectedLinkShareDevices.add(device)
        }
        if (removedAuthorized != null) {
            clearDeviceAccessLog(device)
        }
    }

    fun deleteRejectedLinkDevice(device: Device) {
        fileShareState.rejectedLinkShareDevices.remove(device)
    }

    fun updateDeviceStateAndConnect(
        device: SocketDevice,
        connectType: ConnectType,
        shouldConnect: Boolean = false
    ) {
        fun updateDeviceConnectType(deviceId: String, newConnectType: ConnectType) {
            deviceState.devices.removeAll { item ->  item.id == deviceId }
            val updatedDevices = deviceState.socketDevices.map { item ->
                if (item.id == deviceId) item.withCopy(connectType = newConnectType) else item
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
                scope.launch(Dispatchers.Default) {
                    deviceState.scanner(
                        getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                        SettingsUtils.fileShare.getPort()
                    )
                }
            }
            Divider()
            val connectedDevices = deviceState.socketDevices.filter { item ->  item.connectType == Connect }
            SubMenu(label = "已连接设备(${connectedDevices.size})") {
                if (connectedDevices.isEmpty()) {
                    Item(label = "暂无已连接设备", isEnabled = false)
                } else {
                    connectedDevices.forEach { device ->
                        SubMenu(label = device.name) {
                            Item(label = "打开") {
                                onOpenApp()
                                deviceState.devices.firstOrNull { item ->  item.id == device.id }?.let { item ->
                                    fileState.updateDesk(FileProtocol.Device, item)
                                }
                            }
                            Item(label = "断开连接") {
                                if (device.httpClient?.disconnect() == true) {
                                    updateDeviceStateAndConnect(device, UnConnect)
                                    deviceState.devices.remove(
                                        deviceState.devices.firstOrNull { item ->  item.id == device.id }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val unconnectedDevices = deviceState.socketDevices.filter { item ->  item.connectType != Connect }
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
        if (!isServerRunning) {
            Item(label = "简易分享(未开启)") {
                onOpenApp()
                mainState.requestOpenScreen(FileShareScreen)
            }
        } else {
            SubMenu(label = "简易分享(已开启)") {
                Item(label = "打开页面") {
                    onOpenApp()
                    mainState.requestOpenScreen(FileShareScreen)
                }
                val addresses = getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP)
                SubMenu(label = "访问地址") {
                    if (addresses.isEmpty()) {
                        Item(label = "暂无可用地址", isEnabled = false)
                    } else {
                        addresses.forEach { address ->
                            val url = buildLinkShareUrl(address)
                            SubMenu(label = address) {
                                Item(label = "用浏览器打开") {
                                    openUrl(url)
                                }
                                Item(label = "复制到剪贴板") {
                                    copyToClipboard(url)
                                }
                            }
                        }
                    }
                }
                SubMenu(label = "授权限制") {
                    CheckableItem(
                        label = "自动允许",
                        checked = autoApprove,
                        onCheckedChange = { newValue ->
                            if (newValue && autoAuthorizeSameDevice) {
                                fileShareState.updateAutoAuthorizeSameDevice(false)
                            }
                            if (newValue && connectPassword.isNotEmpty()) {
                                fileShareState.updateConnectPassword("")
                            }
                            fileShareState.updateAutoApprove(newValue)
                        }
                    )
                    CheckableItem(
                        label = "同设备自动授权",
                        checked = autoAuthorizeSameDevice,
                        onCheckedChange = { newValue ->
                            if (newValue && autoApprove) {
                                fileShareState.updateAutoApprove(false)
                            }
                            fileShareState.updateAutoAuthorizeSameDevice(newValue)
                        }
                    )
                    CheckableItem(
                        label = "密码访问",
                        checked = connectPassword.isNotEmpty(),
                        onCheckedChange = { newValue ->
                            if (newValue && autoApprove) {
                                fileShareState.updateAutoApprove(false)
                            }
                            if (newValue) {
                                fileShareState.updateConnectPassword(6.randomString(includeSpecial = false))
                            } else {
                                fileShareState.updateConnectPassword("")
                            }
                        }
                    )
                }
                SubMenu(label = "授权设备") {
                    val pendingDevices = fileShareState.pendingLinkShareDevices.toList()
                    val authorizedDevices = fileShareState.authorizedLinkShareDevices.keys.toList()
                    val rejectedDevices = fileShareState.rejectedLinkShareDevices.toList()

                    SubMenu(label = "等待(${pendingDevices.size})") {
                        if (pendingDevices.isEmpty()) {
                            Item(label = "暂无设备", isEnabled = false)
                        } else {
                            pendingDevices.forEach { device ->
                                SubMenu(label = "${device.name} (${device.id})") {
                                    Item(label = "允许") { approvePendingLinkDevice(device) }
                                    Item(label = "拒绝") { rejectPendingLinkDevice(device) }
                                }
                            }
                        }
                    }
                    SubMenu(label = "允许(${authorizedDevices.size})") {
                        if (authorizedDevices.isEmpty()) {
                            Item(label = "暂无设备", isEnabled = false)
                        } else {
                            authorizedDevices.forEach { device ->
                                SubMenu(label = "${device.name} (${device.id})") {
                                    Item(label = "拒绝") { rejectAuthorizedLinkDevice(device) }
                                }
                            }
                        }
                    }
                    SubMenu(label = "拒绝(${rejectedDevices.size})") {
                        if (rejectedDevices.isEmpty()) {
                            Item(label = "暂无设备", isEnabled = false)
                        } else {
                            rejectedDevices.forEach { device ->
                                SubMenu(label = "${device.name} (${device.id})") {
                                    Item(label = "删除") { deleteRejectedLinkDevice(device) }
                                }
                            }
                        }
                    }
                }
                Divider()
                SubMenu(label = if (isStoppingService) "关闭服务(关闭中)" else "关闭服务") {
                    Item(label = if (isStoppingService) "关闭中..." else "确认关闭", isEnabled = !isStoppingService) {
                        if (isStoppingService) return@Item
                        scope.launch(Dispatchers.Default) {
                            isStoppingService = true
                            httpShareFileServer.stop()
                            fileShareState.authorizedLinkShareDevices.clear()
                            fileShareState.clearPendingLinkShareDevices()
                            fileShareState.rejectedLinkShareDevices.clear()
                            isStoppingService = false
                        }
                    }
                }
            }
        }
        Divider()
        Item(label = "设置") {
            onOpenApp()
            val isSettingsContext = mainState.navigator?.lastItem?.javaClass?.let { screenClass ->
                screenClass.name.startsWith("app.filemanager.ui.screen.settings.") ||
                    screenClass.simpleName.endsWith("SettingsScreen")
            } ?: false
            if (!isSettingsContext) {
                mainState.requestOpenScreen(SettingsScreen())
            }
        }
        Divider()
        Item(label = "退出") {
            dispose()
            onExit()
        }
    }
}
