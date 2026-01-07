package app.filemanager.widget

import android.content.Context
import android.content.Intent
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.filemanager.MainActivity
import app.filemanager.service.data.ConnectType
import androidx.glance.material3.ColorProviders as Material3ColorProviders

private enum class DeviceWidgetTab(val id: Int) {
    Connected(0),
    Unconnected(1);

    companion object {
        fun fromId(id: Int): DeviceWidgetTab {
            return when (id) {
                Unconnected.id -> Unconnected
                else -> Connected
            }
        }
    }
}

private val DeviceWidgetTabStorageKey: Preferences.Key<Int> = intPreferencesKey("device_widget_tab")
private val DeviceWidgetTabActionKey = ActionParameters.Key<Int>("device_widget_tab")

private fun defaultTab(snapshot: DeviceWidgetSnapshot?): Int {
    val connected = snapshot?.devices.orEmpty().any { it.connectType == ConnectType.Connect.name }
    return if (connected) DeviceWidgetTab.Connected.id else DeviceWidgetTab.Unconnected.id
}

class SetDeviceWidgetTabAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val tab = parameters[DeviceWidgetTabActionKey] ?: DeviceWidgetTab.Connected.id
        updateAppWidgetState(context, glanceId) { prefs ->
            prefs[DeviceWidgetTabStorageKey] = DeviceWidgetTab.fromId(tab).id
        }
        DeviceGlanceWidget().update(context, glanceId)
    }
}

class DeviceGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = DeviceWidgetSnapshotRepository.read()
        val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, id)
        val resolvedTab = DeviceWidgetTab.fromId(prefs[DeviceWidgetTabStorageKey] ?: defaultTab(snapshot))
        provideContent {
            GlanceTheme(colors = Material3ColorProviders(lightColorScheme(), darkColorScheme())) {
                DeviceWidgetContent(
                    snapshot = snapshot,
                    context = context,
                    selectedTab = resolvedTab
                )
            }
        }
    }
}

class DeviceGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DeviceGlanceWidget()
}

@Composable
private fun DeviceWidgetContent(
    snapshot: DeviceWidgetSnapshot?,
    context: Context,
    selectedTab: DeviceWidgetTab
) {
    val devices = snapshot?.devices.orEmpty()
    val connected = devices.filter { it.connectType == ConnectType.Connect.name }
    val unconnected = devices.filter { it.connectType != ConnectType.Connect.name }
    val visibleDevices = when (selectedTab) {
        DeviceWidgetTab.Connected -> connected
        DeviceWidgetTab.Unconnected -> unconnected
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .padding(12.dp)
    ) {
        Header(
            context = context,
            isScanning = snapshot?.isScanning == true,
            connectedCount = connected.size,
            unconnectedCount = unconnected.size,
            selectedTab = selectedTab
        )

        Spacer(GlanceModifier.size(10.dp))

        DeviceGrid(
            devices = visibleDevices,
            context = context,
            isConnectedSection = selectedTab == DeviceWidgetTab.Connected,
            modifier = GlanceModifier.defaultWeight()
        )
    }
}

@Composable
private fun Header(
    context: Context,
    isScanning: Boolean,
    connectedCount: Int,
    unconnectedCount: Int,
    selectedTab: DeviceWidgetTab
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = GlanceModifier.fillMaxWidth()
    ) {
        SegmentedTabs(
            connectedCount = connectedCount,
            unconnectedCount = unconnectedCount,
            selectedTab = selectedTab,
            modifier = GlanceModifier
                .defaultWeight()
                .padding(end = 10.dp)
        )

        ScanButton(
            context = context,
            isScanning = isScanning
        )
    }
}

@Composable
private fun SegmentedTabs(
    connectedCount: Int,
    unconnectedCount: Int,
    selectedTab: DeviceWidgetTab,
    modifier: GlanceModifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(18.dp)
            .padding(2.dp)
    ) {
        TabChip(
            label = "已连接($connectedCount)",
            selected = selectedTab == DeviceWidgetTab.Connected,
            onClick = actionRunCallback<SetDeviceWidgetTabAction>(
                actionParametersOf(DeviceWidgetTabActionKey to DeviceWidgetTab.Connected.id)
            ),
            modifier = GlanceModifier.defaultWeight()
        )
        TabChip(
            label = "未连接($unconnectedCount)",
            selected = selectedTab == DeviceWidgetTab.Unconnected,
            onClick = actionRunCallback<SetDeviceWidgetTabAction>(
                actionParametersOf(DeviceWidgetTabActionKey to DeviceWidgetTab.Unconnected.id)
            ),
            modifier = GlanceModifier.defaultWeight()
        )
    }
}

@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    onClick: androidx.glance.action.Action,
    modifier: GlanceModifier
) {
    val chipStyleModifier = if (selected) {
        GlanceModifier
            .background(GlanceTheme.colors.primaryContainer)
            .cornerRadius(16.dp)
    } else {
        GlanceModifier
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(chipStyleModifier)
            .clickable(onClick)
            .padding(vertical = 6.dp, horizontal = 8.dp)
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                color = if (selected) GlanceTheme.colors.onPrimaryContainer else GlanceTheme.colors.onSurfaceVariant
            )
        )
    }
}

@Composable
private fun ScanButton(
    context: Context,
    isScanning: Boolean
) {
    val label = if (isScanning) "扫描中" else "扫描"
    val container = if (isScanning) GlanceTheme.colors.surfaceVariant else GlanceTheme.colors.primaryContainer
    val content = if (isScanning) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.onPrimaryContainer
    val modifier = if (isScanning) {
        GlanceModifier
    } else {
        GlanceModifier.clickable(
            actionStartActivity(mainActivityIntent(context, DeviceWidgetLinks.scanUrl()))
        )
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(container)
            .cornerRadius(18.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, color = content)
        )
    }
}

@Composable
private fun DeviceGrid(
    devices: List<DeviceWidgetSnapshotDevice>,
    context: Context,
    isConnectedSection: Boolean,
    modifier: GlanceModifier
) {
    if (devices.isEmpty()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.fillMaxSize()
        ) {
            Text(
                text = if (isConnectedSection) "暂无已连接设备" else "暂无未连接设备",
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp)
            )
        }
        return
    }

    val columns = 2
    val rows = devices.chunked(columns)

    Column(modifier = modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, rowDevices ->
            val rowModifier = if (index == rows.lastIndex) {
                GlanceModifier.fillMaxWidth()
            } else {
                GlanceModifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            }

            Row(
                modifier = rowModifier,
                verticalAlignment = Alignment.Top
            ) {
                rowDevices.forEachIndexed { deviceIndex, device ->
                    DeviceTile(
                        device = device,
                        context = context,
                        modifier = GlanceModifier.defaultWeight(),
                        isConnectedSection = isConnectedSection
                    )
                    if (deviceIndex < columns - 1) {
                        Spacer(GlanceModifier.size(8.dp))
                    }
                }
                repeat(columns - rowDevices.size) {
                    Spacer(GlanceModifier.defaultWeight())
                }
            }
        }
    }
}

@Composable
private fun DeviceTile(
    device: DeviceWidgetSnapshotDevice,
    context: Context,
    modifier: GlanceModifier,
    isConnectedSection: Boolean
) {
    val action = if (isConnectedSection) {
        null
    } else {
        val verb = verbForUnconnected(device.connectType)
        actionStartActivity(mainActivityIntent(context, DeviceWidgetLinks.deviceUrl(device.id, verb)))
    }

    val tileModifier = if (action != null) {
        modifier
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(16.dp)
            .clickable(action)
            .padding(10.dp)
    } else {
        modifier
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(16.dp)
            .padding(10.dp)
    }

    Column(modifier = tileModifier) {
        if (isConnectedSection) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = device.name,
                    style = TextStyle(fontWeight = FontWeight.Medium, color = GlanceTheme.colors.onSurface),
                    modifier = GlanceModifier
                        .defaultWeight()
                        .clickable(
                            actionStartActivity(
                                mainActivityIntent(
                                    context,
                                    DeviceWidgetLinks.deviceUrl(device.id, DeviceWidgetConstants.VERB_OPEN)
                                )
                            )
                        )
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = GlanceModifier
                        .background(GlanceTheme.colors.secondaryContainer)
                        .cornerRadius(14.dp)
                        .clickable(
                            actionStartActivity(
                                mainActivityIntent(
                                    context,
                                    DeviceWidgetLinks.deviceUrl(device.id, DeviceWidgetConstants.VERB_DISCONNECT)
                                )
                            )
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "断开",
                        style = TextStyle(
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            color = GlanceTheme.colors.onSecondaryContainer
                        )
                    )
                }
            }
        } else {
            Text(
                text = device.name,
                style = TextStyle(fontWeight = FontWeight.Medium, color = GlanceTheme.colors.onSurface)
            )
        }

        Spacer(GlanceModifier.size(4.dp))
        Text(
            text = statusLabel(device.connectType),
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp)
        )
    }
}

private fun statusLabel(connectType: String): String {
    return when (connectType) {
        ConnectType.UnConnect.name -> "未连接"
        ConnectType.Fail.name -> "连接失败"
        ConnectType.Loading.name -> "连接中"
        ConnectType.New.name -> "新"
        ConnectType.Rejected.name -> "拒绝连接"
        ConnectType.Connect.name -> "已连接"
        else -> connectType
    }
}

private fun verbForUnconnected(connectType: String): String {
    return when (connectType) {
        ConnectType.New.name -> DeviceWidgetConstants.VERB_NEW
        ConnectType.Loading.name -> DeviceWidgetConstants.VERB_CANCEL
        else -> DeviceWidgetConstants.VERB_CONNECT
    }
}

private fun mainActivityIntent(context: Context, widgetUrl: String? = null): Intent {
    return Intent(context, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (widgetUrl != null) {
            putExtra(MainActivity.EXTRA_WIDGET_URL, widgetUrl)
        }
    }
}
