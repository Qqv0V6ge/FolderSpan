package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.screen.device.DeviceConnectionManagementScreen
import app.filemanager.ui.screen.device.DeviceConnectionManagementTab
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun AppDrawerConnectedDevice() {
    val mainState = koinInject<MainState>()
    val deviceState = koinInject<DeviceState>()
    val deviceCertificateState = koinInject<DeviceCertificateState>()
    val scope = rememberCoroutineScope()

    // 获取连接的设备列表
    val connectedDevices by remember {
        derivedStateOf {
            deviceState.socketDevices.filter { device ->
                deviceState.remoteDeviceConnections.containsKey(device.id)
            }
        }
    }

    if (connectedDevices.isEmpty()) {
        return
    }

    AppDrawerItem(
        "连接设备",
        actions = {
            Icon(
                Icons.Default.ChevronRight,
                null,
                Modifier
                    .clip(RoundedCornerShape(25.dp))
                    .clickable {
                        mainState.pushScreen(DeviceConnectionManagementScreen(DeviceConnectionManagementTab.Connected))
                    }
            )
        }
    ) {
        if (connectedDevices.size > 1) {
            NavigationDrawerItem(
                icon = { Icon(Icons.Default.Cable, null) },
                label = {
                    Column {
                        Text(connectedDevices.first().name)
                        Text(
                            "查看更多(${connectedDevices.size})",
                            style = typography.bodySmall
                        )
                    }
                },
                selected = false,
                onClick = {
                    mainState.pushScreen(DeviceConnectionManagementScreen(DeviceConnectionManagementTab.Connected))
                },
                badge = {
                    Icon(Icons.Default.ExpandLess, null, Modifier.rotate(90f))
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
            return@AppDrawerItem
        }

        val device = connectedDevices.first()
        NavigationDrawerItem(
            icon = { device.type.DeviceIcon() },
            label = {
                Column {
                    Text(device.name)
                    Row {
                        Text(
                            "已连接",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = typography.bodySmall
                        )
                    }
                }
            },
            selected = false,
            onClick = {
                mainState.pushScreen(DeviceConnectionManagementScreen(DeviceConnectionManagementTab.Connected))
            },
            badge = {
                Icon(
                    Icons.Default.Close,
                    "断开连接",
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable {
                            scope.launch {
                                deviceCertificateState.removeDeviceToken(device.id)
                                deviceState.remoteDeviceConnections.remove(device.id)
                            }
                        }
                )
            },
            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
        )
    }
}
