package app.filemanager.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.filemanager.ui.components.drawer.DeviceConnectNewDialog
import app.filemanager.ui.state.main.DeviceState
import org.koin.compose.koinInject

@Composable
fun DeviceWidgetDialogs() {
    val deviceState = koinInject<DeviceState>()
    val pendingDevice by deviceState.pendingConnectNewDevice.collectAsState()

    if (pendingDevice != null) {
        DeviceConnectNewDialog(
            socketDevice = pendingDevice!!,
            onCancel = { deviceState.consumeConnectNewDevice() }
        )
    }
}

