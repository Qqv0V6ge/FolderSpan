package app.filemanager.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import app.filemanager.ui.state.main.DeviceState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
@Composable
fun DeviceWidgetSync() {
    val deviceState = koinInject<DeviceState>()

    LaunchedEffect(deviceState) {
        val devicesFlow = snapshotFlow { deviceState.socketDevices.toList() }
        combine(
            deviceState.loadingDevices,
            devicesFlow
        ) { isScanning, devices ->
            DeviceWidgetSnapshot(
                updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
                isScanning = isScanning,
                devices = devices.map { it.toWidgetSnapshotDevice() }
            )
        }
            .distinctUntilChanged()
            .collect { snapshot ->
                DeviceWidgetSnapshotRepository.write(snapshot)
                requestDeviceWidgetRefresh()
            }
    }
}
