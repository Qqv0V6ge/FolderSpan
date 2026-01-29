package app.filemanager.ui.screen.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.filemanager.PlatformType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.ui.state.settings.ThemeMode
import app.filemanager.ui.theme.parseHexColor
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject
import kotlin.math.*

class AppearanceSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()

        val themeMode by settingsState.themeMode.collectAsState()
        val dynamicColorEnabled by settingsState.dynamicColorEnabled.collectAsState()
        val customColorEnabled by settingsState.customColorEnabled.collectAsState()
        val customSeedColor by settingsState.customSeedColor.collectAsState()
        val isAndroid = remember { PlatformType == DeviceType.Android }

        LaunchedEffect(isAndroid, dynamicColorEnabled) {
            if (!isAndroid && dynamicColorEnabled) {
                settingsState.setDynamicColorEnabled(false)
            }
        }

        var showColorPicker by remember { mutableStateOf(false) }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("外观") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "主题模式",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier
                                .fillMaxWidth()
                        ) {
                            ThemeMode.entries.forEachIndexed { index, mode ->
                                SegmentedButton(
                                    selected = mode == themeMode,
                                    onClick = { settingsState.setThemeMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size)
                                ) {
                                    Text(mode.title)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = themeMode.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("动态取色") },
                        supportingContent = {
                            Text(
                                if (isAndroid) "在支持的平台上使用系统取色生成配色方案"
                                else "仅限 Android 平台支持"
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = dynamicColorEnabled && isAndroid,
                                onCheckedChange = { item ->
                                    if (isAndroid) settingsState.setDynamicColorEnabled(item)
                                },
                                enabled = isAndroid && !customColorEnabled
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("自定义颜色") },
                        supportingContent = { Text("使用种子色自动生成符合 Material 3 的完整配色") },
                        trailingContent = {
                            Switch(
                                checked = customColorEnabled,
                                onCheckedChange = settingsState::setCustomColorEnabled
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        PresetSeedPalette(
                            enabled = customColorEnabled,
                            currentHex = customSeedColor
                        ) { hex ->
                            settingsState.setCustomSeedColor(hex)
                        }
                        SeedColorRow(
                            enabled = customColorEnabled,
                            colorHex = customSeedColor,
                            onEdit = { showColorPicker = true }
                        )
                    }
                }
            }
        }

        if (showColorPicker) {
            SeedColorPickerDialog(
                currentHex = customSeedColor,
                onDismiss = { showColorPicker = false },
                onConfirm = { hex ->
                    settingsState.setCustomSeedColor(hex)
                    showColorPicker = false
                }
            )
        }
    }
}

private data class SeedPreset(val name: String, val hex: String)

private val presetSeedColors = listOf(
    SeedPreset("暮紫", "#6750A4"),
    SeedPreset("湖蓝", "#1E88E5"),
    SeedPreset("鲜橙", "#FF6F00"),
    SeedPreset("翠绿", "#2E7D32"),
    SeedPreset("珊瑚", "#E64A19"),
    SeedPreset("青荷", "#00897B"),
    SeedPreset("月白", "#607D8B")
)

@Composable
private fun PresetSeedPalette(
    enabled: Boolean,
    currentHex: String,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "快速选择",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            presetSeedColors.forEach { preset ->
                val color = parseHexColor(preset.hex) ?: MaterialTheme.colorScheme.primary
                val isSelected = currentHex.equals(preset.hex, ignoreCase = true)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .alpha(if (enabled) 1f else 0.6f)
                        .clickable { onSelect(preset.hex) }
                ) {
                    Surface(
                        color = color,
                        shape = CircleShape,
                        border = if (isSelected) {
                            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                        modifier = Modifier.size(44.dp)
                    ) {}
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SeedColorRow(
    enabled: Boolean,
    colorHex: String,
    onEdit: () -> Unit
) {
    val previewColor = parseHexColor(colorHex) ?: MaterialTheme.colorScheme.surfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text("手动调色", style = MaterialTheme.typography.bodyMedium)
            Text(
                text = colorHex,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                color = previewColor,
                shape = CircleShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(36.dp)
            ) {}
            Spacer(modifier = Modifier.width(12.dp))
            Button(onClick = onEdit, enabled = enabled) {
                Icon(Icons.Filled.ColorLens, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("调节")
            }
        }
    }

}

@Composable
private fun SeedColorPickerDialog(
    currentHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val initialColor = parseHexColor(currentHex) ?: MaterialTheme.colorScheme.primary
    val initialHsv = remember(initialColor) { initialColor.toHsv() }

    var hue by remember { mutableStateOf(initialHsv[0]) }
    var saturation by remember { mutableStateOf(initialHsv[1]) }
    var value by remember { mutableStateOf(initialHsv[2]) }

    var customHex by remember { mutableStateOf(currentHex.uppercase()) }

    val previewColor = remember(hue, saturation, value) {
        hsvToColor(hue, saturation, value)
    }
    val previewHex = remember(previewColor) { previewColor.toHexString() }
    val hexIsValid = remember(customHex) { parseHexColor(customHex) != null }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = hexIsValid,
                onClick = {
                    val targetHex = if (hexIsValid) customHex.uppercase() else previewHex
                    onConfirm(targetHex)
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        title = { Text("选择主题颜色") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Surface(
                        color = previewColor,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.size(56.dp)
                    ) {}
                    Column {
                        Text(
                            text = previewHex,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Hue ${hue.toInt()} • Sat ${(saturation * 100).toInt()}% • Tone ${(value * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                ColorWheel(
                    hue = hue,
                    saturation = saturation,
                    enabled = true,
                    onChange = { h, s ->
                        hue = h
                        saturation = s
                        customHex = hsvToColor(h, s, value).toHexString()
                    }
                )

                SliderGroup(
                    label = "亮度",
                    value = value,
                    valueRange = 0f..1f,
                    onValueChange = { item ->
                        value = item
                        customHex = hsvToColor(hue, saturation, value).toHexString()
                    }
                )
            }
        }
    )
}

@Composable
private fun ColorWheel(
    hue: Float,
    saturation: Float,
    enabled: Boolean,
    onChange: (Float, Float) -> Unit
) {
    val wheelColors = remember {
        buildList {
            for (angle in 0..360 step 15) {
                add(hsvToColor(angle.toFloat(), 1f, 1f))
            }
            add(hsvToColor(0f, 1f, 1f))
        }
    }

    Box(
        modifier = Modifier
            .size(220.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val dimension = min(this.size.width, this.size.height).toFloat()
                    handlePointer(offset, dimension, onChange)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        val dimension = min(this.size.width, this.size.height).toFloat()
                        handlePointer(offset, dimension, onChange)
                    },
                    onDrag = { change, _ ->
                        val dimension = min(this.size.width, this.size.height).toFloat()
                        handlePointer(change.position, dimension, onChange)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)

            drawCircle(
                brush = Brush.sweepGradient(colors = wheelColors),
                radius = radius,
                center = center
            )
            drawCircle(
                brush = Brush.radialGradient(listOf(Color.White, Color.Transparent)),
                radius = radius,
                center = center
            )

            val indicatorRadius = radius * saturation
            val angleRad = hue.toDouble() * PI / 180.0
            val indicatorCenter = Offset(
                x = center.x + (indicatorRadius * cos(angleRad)).toFloat(),
                y = center.y + (indicatorRadius * sin(angleRad)).toFloat()
            )
            drawCircle(color = Color.White, center = indicatorCenter, radius = 10f)
            drawCircle(
                color = Color.Black.copy(alpha = 0.4f),
                center = indicatorCenter,
                radius = 10f,
                style = Stroke(2f)
            )
        }
    }
}

private fun handlePointer(offset: Offset, dimension: Float, onChange: (Float, Float) -> Unit) {
    if (dimension <= 0f) return
    val radius = dimension / 2f
    val center = Offset(radius, radius)
    val dx = offset.x - center.x
    val dy = offset.y - center.y
    val distance = hypot(dx.toDouble(), dy.toDouble()).coerceIn(0.0, radius.toDouble())
    val angleDegrees = atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI
    val hue = ((angleDegrees + 360.0) % 360.0).toFloat()
    val saturation = (distance / radius).toFloat().coerceIn(0f, 1f)
    onChange(hue, saturation)
}

@Composable
private fun SliderGroup(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    val displayValue = if (valueRange.endInclusive <= 1f) (value * 100f).toInt() else value.toInt()
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(
                text = displayValue.toString(),
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        )
    }
}

private fun Color.toHexString(): String {
    fun channel(value: Float): String {
        val intValue = (value * 255f).roundToInt().coerceIn(0, 255)
        return intValue.toString(16).padStart(2, '0').uppercase()
    }
    return "#${channel(red)}${channel(green)}${channel(blue)}"
}

private fun Color.toHsv(): FloatArray {
    val r = red
    val g = green
    val b = blue
    val max = max(r, max(g, b))
    val min = min(r, min(g, b))
    val delta = max - min

    val hueSector = when {
        delta == 0f -> 0f
        max == r -> ((g - b) / delta).let { item ->  if (item < 0f) item + 6f else item }
        max == g -> ((b - r) / delta) + 2f
        else -> ((r - g) / delta) + 4f
    }
    val rawHue = hueSector * 60f

    val saturation = if (max == 0f) 0f else delta / max
    val normalizedHue = ((rawHue.toDouble() + 360.0) % 360.0).toFloat()

    return floatArrayOf(normalizedHue, saturation.coerceIn(0f, 1f), max.coerceIn(0f, 1f))
}

private fun hsvToColor(hue: Float, saturation: Float, value: Float): Color {
    val h = (hue % 360f + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    if (s == 0f) return Color(v, v, v)

    val c = v * s
    val x = c * (1 - abs((h / 60f) % 2 - 1))
    val m = v - c

    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }

    return Color(r1 + m, g1 + m, b1 + m)
}
