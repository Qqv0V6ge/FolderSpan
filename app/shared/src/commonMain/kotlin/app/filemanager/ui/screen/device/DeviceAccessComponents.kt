@file:OptIn(kotlin.time.ExperimentalTime::class)

package app.filemanager.ui.screen.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceConnectType.APPROVED
import app.filemanager.data.main.device.DeviceConnectType.AUTO_CONNECT
import app.filemanager.data.main.device.DeviceConnectType.PERMANENTLY_BANNED
import app.filemanager.extensions.DeviceIcon
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal val serverConnectTypeNameMap = mapOf(
    AUTO_CONNECT to "自动同意",
    PERMANENTLY_BANNED to "始终拒绝",
    APPROVED to "等待授权",
)

internal val clientConnectTypeNameMap = mapOf(
    AUTO_CONNECT to "自动连接",
    APPROVED to "询问后连接",
)

private data class AccessStatus(
    val icon: ImageVector,
    val label: String,
    val tint: Color,
)

@Composable
internal fun DeviceAccessListItem(
    device: DeviceJoinDeviceRole,
    updateConnectionType: (DeviceConnectType, String) -> Unit,
    onClick: () -> Unit = {}
) {
    var expanded by remember { mutableStateOf(false) }
    val status = when (device.category) {
        DeviceCategory.SERVER -> {
            when (device.connectionType) {
                AUTO_CONNECT -> AccessStatus(Icons.Default.CheckCircle, "自动同意", colorScheme.primary)
                PERMANENTLY_BANNED -> AccessStatus(Icons.Default.Cancel, "始终拒绝", colorScheme.error)
                else -> AccessStatus(Icons.Default.Schedule, "等待授权", colorScheme.tertiary)
            }
        }

        DeviceCategory.CLIENT -> {
            when (device.connectionType) {
                AUTO_CONNECT -> AccessStatus(Icons.Default.CheckCircle, "自动连接", colorScheme.primary)
                else -> AccessStatus(Icons.Default.Schedule, "询问后连接", colorScheme.tertiary)
            }
        }
    }
    val connectionMap =
        if (device.category == DeviceCategory.SERVER) serverConnectTypeNameMap else clientConnectTypeNameMap

    ListItem(
        headlineContent = {
            Text(
                text = device.name,
                style = typography.bodyLarge
            )
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = status.icon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = status.tint
                    )
                    Text(
                        text = status.label,
                        style = typography.bodySmall,
                        color = status.tint
                    )
                }

                if (device.category == DeviceCategory.SERVER) {
                    Text(
                        text = "角色: ${device.roleName}",
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = "上次连接: ${formatAccessTime(device.lastConnection)}",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        },
        leadingContent = {
            device.type.DeviceIcon(modifier = Modifier.size(40.dp))
        },
        trailingContent = {
            IconButton(onClick = { expanded = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "更多选项")
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    connectionMap
                        .filter { item -> item.key != device.connectionType }
                        .forEach { (type, label) ->
                            DropdownMenuItem(
                                onClick = {
                                    updateConnectionType(type, device.id)
                                    expanded = false
                                },
                                text = { Text(label) }
                            )
                        }
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick)
    )
}

private fun formatAccessTime(epochSeconds: Long): String {
    return Instant.fromEpochSeconds(epochSeconds)
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .run { "$date $time" }
}
