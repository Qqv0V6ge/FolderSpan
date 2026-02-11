package app.filemanager.widget.device

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.glance.appwidget.updateAll
import app.filemanager.androidContext
import app.filemanager.ui.components.drawer.DeviceConnectNewDialog
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.ui.theme.WidgetSnapshot
import app.filemanager.ui.theme.WidgetThemeRepository
import app.filemanager.ui.theme.WidgetThemeSnapshot
import app.filemanager.ui.theme.WidgetTypographySnapshot
import app.filemanager.ui.theme.toSerializable
import app.filemanager.widget.DeviceWidgetSnapshotRepository
import app.filemanager.widget.toWidgetSnapshotDevice
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
@Composable
fun DeviceWidgetSupport() {
    val deviceState = koinInject<DeviceState>()
    val mainState = koinInject<MainState>()
    val settingsState = koinInject<SettingsState>()
    val pendingDevice by deviceState.pendingConnectNewDevice.collectAsState()
    val colorSchemes by mainState.currentColorSchemes.collectAsState()
    val themeMode by settingsState.themeMode.collectAsState()
    val typographySnapshot = currentWidgetTypographySnapshot()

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
                val snapshot = WidgetSnapshot(
                    updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
                    isScanning = isScanning,
                    devices = devices.map { item ->  item.toWidgetSnapshotDevice() }
                )
                DeviceWidgetSnapshotRepository.write(snapshot)
                DeviceGlanceWidget().updateAll(androidContext())
            }
    }

    LaunchedEffect(colorSchemes, themeMode, typographySnapshot) {
        val schemes = colorSchemes ?: return@LaunchedEffect
        val snapshot = WidgetThemeSnapshot(
            updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
            themeMode = themeMode.name,
            light = schemes.light.toSerializable(),
            dark = schemes.dark.toSerializable(),
            typography = typographySnapshot
        )
        WidgetThemeRepository.write(snapshot)
        DeviceGlanceWidget().updateAll(androidContext())
    }

    if (pendingDevice != null) {
        DeviceConnectNewDialog(
            socketDevice = pendingDevice!!,
            onCancel = { deviceState.consumeConnectNewDevice() }
        )
    }
}

@Composable
private fun currentWidgetTypographySnapshot(): WidgetTypographySnapshot {
    val typography = MaterialTheme.typography
    return remember(
        typography.labelSmall.fontSize,
        typography.labelMedium.fontSize,
        typography.bodySmall.fontSize,
        typography.bodyMedium.fontSize
    ) {
        val labelSmall = sanitizeFontSize(typography.labelSmall.fontSize.value, 12f)
        val labelMedium = sanitizeFontSize(typography.labelMedium.fontSize.value, 12f)
        val bodySmall = sanitizeFontSize(typography.bodySmall.fontSize.value, 12f)
        val bodyMedium = sanitizeFontSize(typography.bodyMedium.fontSize.value, 14f)
        WidgetTypographySnapshot(
            labelSmallSp = labelSmall,
            labelMediumSp = labelMedium,
            bodySmallSp = bodySmall,
            bodyMediumSp = bodyMedium
        )
    }
}

private fun sanitizeFontSize(value: Float, fallback: Float): Float {
    return if (value.isNaN() || value <= 0f) fallback else value
}
