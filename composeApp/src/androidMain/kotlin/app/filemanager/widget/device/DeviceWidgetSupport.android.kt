package app.filemanager.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.glance.appwidget.updateAll
import app.filemanager.androidContext
import app.filemanager.ui.components.drawer.DeviceConnectNewDialog
import app.filemanager.ui.state.main.DeviceState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
@Composable
fun DeviceWidgetSupport() {
    val deviceState = koinInject<DeviceState>()
    val pendingDevice by deviceState.pendingConnectNewDevice.collectAsState()

    LaunchedEffect(deviceState) {
        val devicesFlow = snapshotFlow { deviceState.socketDevices.toList() }
        combine(
            deviceState.loadingDevices,
            devicesFlow
        ) { isScanning, devices ->
            isScanning to devices
        }
            .distinctUntilChanged()
            .collect { (isScanning, devices) ->
                val snapshot = DeviceWidgetSnapshot(
                    updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
                    isScanning = isScanning,
                    devices = devices.map { it.toWidgetSnapshotDevice() }
                )
                DeviceWidgetSnapshotRepository.write(snapshot)
                DeviceGlanceWidget().updateAll(androidContext())
            }
    }

    if (pendingDevice != null) {
        DeviceConnectNewDialog(
            socketDevice = pendingDevice!!,
            onCancel = { deviceState.consumeConnectNewDevice() }
        )
    }
}

