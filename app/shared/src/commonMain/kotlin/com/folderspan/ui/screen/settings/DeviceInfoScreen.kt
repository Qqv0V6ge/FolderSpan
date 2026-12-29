package com.folderspan.ui.screen.settings

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.folderspan.currentDeviceName
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.settings.SettingsState
import org.koin.compose.koinInject
import strings.AppStrings

/**
 * 设置 -> 设备信息（二级页面）
 */
class DeviceInfoScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()

        val deviceName = currentDeviceName()
        val deviceId by settingsState.deviceId.collectAsState()
        val deviceType by settingsState.deviceType.collectAsState()

        SettingsScaffold(AppStrings.ui_device_information, navigator::pop) { modifier ->
            DeviceInfoFields(deviceName, deviceId, deviceType, modifier)
        }
    }
}

@Composable
internal fun DeviceInfoFields(name: String, id: String, type: String, modifier: Modifier = Modifier) {
    GridList(
        modifier = modifier,
        adaptiveMinCellSize = 340.dp,
        horizontalSpacing = 16.dp,
        verticalSpacing = 8.dp,
    ) {
        item { DeviceField(AppStrings.ui_device_name, name, Icons.Outlined.Devices) }
        item { DeviceField(AppStrings.ui_device_id, id, Icons.Outlined.Fingerprint) }
        item { DeviceField(AppStrings.ui_device_type, type, Icons.Outlined.Computer) }
    }
}

@Composable
private fun DeviceField(label: String, value: String, icon: ImageVector) {
    ListItem(
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        overlineContent = { Text(label, style = MaterialTheme.typography.labelLarge) },
        headlineContent = {
            SelectionContainer { Text(value, style = MaterialTheme.typography.titleMedium) }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        modifier = Modifier.clip(MaterialTheme.shapes.large),
    )
}
