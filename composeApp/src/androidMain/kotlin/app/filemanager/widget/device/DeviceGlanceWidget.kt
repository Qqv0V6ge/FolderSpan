package app.filemanager.widget.device

import android.content.Context
import android.content.Intent
import androidx.annotation.Keep
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.glance.ColorFilter
import androidx.glance.color.ColorProviders
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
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
import androidx.glance.appwidget.updateAll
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.filemanager.MainActivity
import app.filemanager.R
import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.ui.state.settings.ThemeMode
import app.filemanager.ui.state.settings.toThemeMode
import app.filemanager.ui.theme.WidgetSnapshot
import app.filemanager.ui.theme.WidgetSnapshotDevice
import app.filemanager.ui.theme.WidgetThemeRepository
import app.filemanager.ui.theme.WidgetThemeSnapshot
import app.filemanager.ui.theme.toColorScheme
import androidx.glance.material3.ColorProviders as Material3ColorProviders
import androidx.core.content.edit
import androidx.glance.action.Action
import app.filemanager.widget.DeviceWidgetConstants
import app.filemanager.widget.DeviceWidgetLinks
import app.filemanager.widget.DeviceWidgetSnapshotRepository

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

private data class DeviceWidgetTypography(
    val labelSmall: TextUnit,
    val labelMedium: TextUnit,
    val bodySmall: TextUnit,
    val bodyMedium: TextUnit
)

private data class DeviceWidgetCardColors(
    val background: ColorProvider,
    val content: ColorProvider,
    val secondary: ColorProvider
)

private sealed interface DeviceGridItem {
    data class Device(val device: WidgetSnapshotDevice) : DeviceGridItem
    data class More(val hiddenCount: Int) : DeviceGridItem
}

private const val DeviceWidgetPrefsName = "device_widget"
private val DeviceWidgetTabActionKey = ActionParameters.Key<Int>(DeviceWidgetConstants.SELECTED_TAB_STORAGE_KEY)

private fun defaultTab(snapshot: WidgetSnapshot?): Int {
    val connected = snapshot?.devices.orEmpty().any { item ->  item.connectType == ConnectType.Connect.name }
    return if (connected) DeviceWidgetTab.Connected.id else DeviceWidgetTab.Unconnected.id
}

private fun widgetPrefs(context: Context) =
    context.getSharedPreferences(DeviceWidgetPrefsName, Context.MODE_PRIVATE)

private fun readSelectedTab(context: Context, snapshot: WidgetSnapshot?): Int {
    val prefs = widgetPrefs(context)
    return if (prefs.contains(DeviceWidgetConstants.SELECTED_TAB_STORAGE_KEY)) {
        prefs.getInt(DeviceWidgetConstants.SELECTED_TAB_STORAGE_KEY, defaultTab(snapshot))
    } else {
        defaultTab(snapshot)
    }
}

private fun writeSelectedTab(context: Context, tabId: Int) {
    widgetPrefs(context)
        .edit {
            putInt(DeviceWidgetConstants.SELECTED_TAB_STORAGE_KEY, DeviceWidgetTab.fromId(tabId).id)
        }
}

@Keep
class SetDeviceWidgetTabAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val tab = parameters[DeviceWidgetTabActionKey] ?: DeviceWidgetTab.Connected.id
        writeSelectedTab(context, tab)
        DeviceGlanceWidget().updateAll(context)
    }
}

class DeviceGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val snapshot = DeviceWidgetSnapshotRepository.read()
            val themeSnapshot = WidgetThemeRepository.read()
            val resolvedTab = DeviceWidgetTab.fromId(readSelectedTab(context, snapshot))
            val typography = resolveWidgetTypography(themeSnapshot)
            GlanceTheme(colors = resolveWidgetColors(themeSnapshot)) {
                DeviceWidgetContent(
                    snapshot = snapshot,
                    context = context,
                    selectedTab = resolvedTab,
                    typography = typography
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
    snapshot: WidgetSnapshot?,
    context: Context,
    selectedTab: DeviceWidgetTab,
    typography: DeviceWidgetTypography
) {
    val devices = snapshot?.devices.orEmpty()
    val connected = devices.filter { item ->  item.connectType == ConnectType.Connect.name }
    val unconnected = devices.filter { item ->  item.connectType != ConnectType.Connect.name }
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
            selectedTab = selectedTab,
            typography = typography
        )

        Spacer(GlanceModifier.size(10.dp))

        DeviceGrid(
            devices = visibleDevices,
            context = context,
            isConnectedSection = selectedTab == DeviceWidgetTab.Connected,
            typography = typography,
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
    selectedTab: DeviceWidgetTab,
    typography: DeviceWidgetTypography
) {
    val totalCount = connectedCount + unconnectedCount
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = GlanceModifier.fillMaxWidth()
        ) {
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = "设备($totalCount)",
                    style = TextStyle(
                        fontWeight = FontWeight.Medium,
                        fontSize = typography.bodyMedium,
                        color = GlanceTheme.colors.onSurface
                    )
                )
                Text(
                    text = "已连接 $connectedCount · 未连接 $unconnectedCount",
                    style = TextStyle(
                        fontSize = typography.labelSmall,
                        color = GlanceTheme.colors.onSurfaceVariant
                    )
                )
            }

            ScanButton(
                context = context,
                isScanning = isScanning,
                typography = typography
            )
        }

        Spacer(GlanceModifier.size(8.dp))

        SegmentedTabs(
            connectedCount = connectedCount,
            unconnectedCount = unconnectedCount,
            selectedTab = selectedTab,
            typography = typography,
            modifier = GlanceModifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SegmentedTabs(
    connectedCount: Int,
    unconnectedCount: Int,
    selectedTab: DeviceWidgetTab,
    typography: DeviceWidgetTypography,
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
            typography = typography,
            modifier = GlanceModifier.defaultWeight()
        )
        TabChip(
            label = "未连接($unconnectedCount)",
            selected = selectedTab == DeviceWidgetTab.Unconnected,
            onClick = actionRunCallback<SetDeviceWidgetTabAction>(
                actionParametersOf(DeviceWidgetTabActionKey to DeviceWidgetTab.Unconnected.id)
            ),
            typography = typography,
            modifier = GlanceModifier.defaultWeight()
        )
    }
}

@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    onClick: Action,
    typography: DeviceWidgetTypography,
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
                fontSize = typography.labelMedium,
                color = if (selected) GlanceTheme.colors.onPrimaryContainer else GlanceTheme.colors.onSurfaceVariant
            )
        )
    }
}

@Composable
private fun ScanButton(
    context: Context,
    isScanning: Boolean,
    typography: DeviceWidgetTypography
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
            style = TextStyle(fontWeight = FontWeight.Medium, fontSize = typography.labelMedium, color = content)
        )
    }
}

@Composable
private fun DeviceGrid(
    devices: List<WidgetSnapshotDevice>,
    context: Context,
    isConnectedSection: Boolean,
    typography: DeviceWidgetTypography,
    modifier: GlanceModifier
) {
    if (devices.isEmpty()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.fillMaxSize()
        ) {
            Text(
                text = if (isConnectedSection) "暂无已连接设备" else "暂无未连接设备",
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = typography.bodySmall)
            )
        }
        return
    }

    val columns = 2
    val maxRows = resolveMaxRows(LocalSize.current)
    val maxItems = maxRows * columns
    val hasOverflow = devices.size > maxItems
    val visibleDevices = if (hasOverflow) devices.take(maxItems - 1) else devices.take(maxItems)
    val hiddenCount = if (hasOverflow) devices.size - visibleDevices.size else 0
    val items = buildList {
        addAll(visibleDevices.map { item ->  DeviceGridItem.Device(item) })
        if (hasOverflow) {
            add(DeviceGridItem.More(hiddenCount))
        }
    }
    val rows = items.chunked(columns)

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
                rowDevices.forEachIndexed { deviceIndex, item ->
                    when (item) {
                        is DeviceGridItem.Device -> DeviceTile(
                            device = item.device,
                            context = context,
                            modifier = GlanceModifier.defaultWeight(),
                            isConnectedSection = isConnectedSection,
                            typography = typography
                        )
                        is DeviceGridItem.More -> MoreTile(
                            hiddenCount = item.hiddenCount,
                            context = context,
                            typography = typography,
                            modifier = GlanceModifier.defaultWeight()
                        )
                    }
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
private fun MoreTile(
    hiddenCount: Int,
    context: Context,
    typography: DeviceWidgetTypography,
    modifier: GlanceModifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(16.dp)
            .clickable(actionStartActivity(mainActivityIntent(context)))
            .padding(10.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "查看更多",
                style = TextStyle(
                    fontWeight = FontWeight.Medium,
                    fontSize = typography.bodyMedium,
                    color = GlanceTheme.colors.onSurfaceVariant
                )
            )
            Text(
                text = "还有${hiddenCount}台",
                style = TextStyle(
                    fontSize = typography.labelSmall,
                    color = GlanceTheme.colors.onSurfaceVariant
                )
            )
        }
    }
}

@Composable
private fun DeviceTile(
    device: WidgetSnapshotDevice,
    context: Context,
    modifier: GlanceModifier,
    isConnectedSection: Boolean,
    typography: DeviceWidgetTypography
) {
    val cardColors = deviceCardColors(device.connectType)
    val action = if (isConnectedSection) {
        null
    } else {
        val verb = verbForUnconnected(device.connectType)
        actionStartActivity(mainActivityIntent(context, DeviceWidgetLinks.deviceUrl(device.id, verb)))
    }

    val tileModifier = if (action != null) {
        modifier
            .background(cardColors.background)
            .cornerRadius(16.dp)
            .clickable(action)
            .padding(10.dp)
    } else {
        modifier
            .background(cardColors.background)
            .cornerRadius(16.dp)
            .padding(10.dp)
    }

    Column(modifier = tileModifier) {
        if (isConnectedSection) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DeviceTypeIcon(type = device.type, tint = cardColors.content)
                Spacer(GlanceModifier.size(6.dp))
                Text(
                    text = device.name,
                    style = TextStyle(
                        fontWeight = FontWeight.Medium,
                        fontSize = typography.bodyMedium,
                        color = cardColors.content
                    ),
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
                            fontSize = typography.labelSmall,
                            color = GlanceTheme.colors.onSecondaryContainer
                        )
                    )
                }
            }
        } else {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DeviceTypeIcon(type = device.type, tint = cardColors.content)
                Spacer(GlanceModifier.size(6.dp))
                Text(
                    text = device.name,
                    style = TextStyle(
                        fontWeight = FontWeight.Medium,
                        fontSize = typography.bodyMedium,
                        color = cardColors.content
                    ),
                    modifier = GlanceModifier.defaultWeight()
                )
            }
        }

        Spacer(GlanceModifier.size(4.dp))
        Text(
            text = statusLabel(device.connectType),
            style = TextStyle(color = cardColors.secondary, fontSize = typography.labelSmall)
        )
    }
}

private fun resolveMaxRows(size: DpSize): Int {
    return when {
        size.height < 170.dp -> 1
        size.height < 240.dp -> 2
        else -> 3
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

@Composable
private fun DeviceTypeIcon(type: String, tint: ColorProvider) {
    Image(
        provider = ImageProvider(deviceTypeIconRes(type)),
        contentDescription = deviceTypeDescription(type),
        modifier = GlanceModifier.size(20.dp),
        colorFilter = ColorFilter.tint(tint)
    )
}

private fun deviceTypeIconRes(type: String): Int {
    return when (runCatching { DeviceType.valueOf(type) }.getOrNull()) {
        DeviceType.Android -> R.drawable.ic_device_android
        DeviceType.IOS -> R.drawable.ic_device_ios
        DeviceType.JVM -> R.drawable.ic_device_jvm
        DeviceType.JS -> R.drawable.ic_device_js
        null -> R.drawable.ic_device_jvm
    }
}

private fun deviceTypeDescription(type: String): String {
    return when (runCatching { DeviceType.valueOf(type) }.getOrNull()) {
        DeviceType.Android -> "Android device"
        DeviceType.IOS -> "iOS device"
        DeviceType.JVM -> "Desktop device"
        DeviceType.JS -> "Web device"
        null -> "Device"
    }
}

@Composable
private fun deviceCardColors(connectType: String): DeviceWidgetCardColors {
    val colors = GlanceTheme.colors
    return when (connectType) {
        ConnectType.Connect.name -> DeviceWidgetCardColors(
            background = colors.primaryContainer,
            content = colors.onPrimaryContainer,
            secondary = colors.onPrimaryContainer
        )
        ConnectType.Loading.name -> DeviceWidgetCardColors(
            background = colors.tertiaryContainer,
            content = colors.onTertiaryContainer,
            secondary = colors.onTertiaryContainer
        )
        ConnectType.Fail.name, ConnectType.Rejected.name -> DeviceWidgetCardColors(
            background = colors.errorContainer,
            content = colors.onErrorContainer,
            secondary = colors.onErrorContainer
        )
        ConnectType.New.name -> DeviceWidgetCardColors(
            background = colors.secondaryContainer,
            content = colors.onSecondaryContainer,
            secondary = colors.onSecondaryContainer
        )
        else -> DeviceWidgetCardColors(
            background = colors.surfaceVariant,
            content = colors.onSurface,
            secondary = colors.onSurfaceVariant
        )
    }
}

private fun resolveWidgetTypography(themeSnapshot: WidgetThemeSnapshot?): DeviceWidgetTypography {
    val snapshot = themeSnapshot?.typography
    return DeviceWidgetTypography(
        labelSmall = snapshot?.labelSmallSp.toSpOrNull() ?: 12.sp,
        labelMedium = snapshot?.labelMediumSp.toSpOrNull() ?: 12.sp,
        bodySmall = snapshot?.bodySmallSp.toSpOrNull() ?: 12.sp,
        bodyMedium = snapshot?.bodyMediumSp.toSpOrNull() ?: 14.sp
    )
}

private fun Float?.toSpOrNull(): TextUnit? {
    val value = this ?: return null
    if (value.isNaN() || value <= 0f) return null
    return value.sp
}

private fun resolveWidgetColors(themeSnapshot: WidgetThemeSnapshot?): ColorProviders {
    val lightScheme = themeSnapshot?.light?.toColorScheme()
    val darkScheme = themeSnapshot?.dark?.toColorScheme()
    val themeMode = themeSnapshot?.themeMode.toThemeMode(ThemeMode.System)

    val fromSnapshot = when (themeMode) {
        ThemeMode.Light -> lightScheme?.let { item ->  Material3ColorProviders(item) }
        ThemeMode.Dark -> darkScheme?.let { item ->  Material3ColorProviders(item) }
        ThemeMode.System -> if (lightScheme != null && darkScheme != null) {
            Material3ColorProviders(lightScheme, darkScheme)
        } else {
            null
        }
    }

    return fromSnapshot ?: Material3ColorProviders(lightColorScheme(), darkColorScheme())
}

private fun mainActivityIntent(context: Context, widgetUrl: String? = null): Intent {
    return Intent(context, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (widgetUrl != null) {
            putExtra(MainActivity.EXTRA_WIDGET_URL, widgetUrl)
        }
    }
}
