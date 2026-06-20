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
import app.filemanager.ui.components.dialog.SeedColorPickerDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.ui.state.settings.ThemeMode
import app.filemanager.ui.theme.parseHexColor
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import org.koin.compose.koinInject
import kotlin.math.*

class AppearanceSettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()

        val themeMode by settingsState.themeMode.collectAsState()
        val dynamicColorEnabled by settingsState.dynamicColorEnabled.collectAsState()
        val customColorEnabled by settingsState.customColorEnabled.collectAsState()
        val customSeedColor by settingsState.customSeedColor.collectAsState()
        val isAndroid = remember { PlatformType == DeviceType.Android }

        LaunchedEffect(isAndroid, dynamicColorEnabled) {
            if (!isAndroid && dynamicColorEnabled) {
                settingsState.setDynamicColorEnabled(false, sync = false)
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
