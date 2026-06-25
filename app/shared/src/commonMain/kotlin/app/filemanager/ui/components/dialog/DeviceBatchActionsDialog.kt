package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.components.model.DeviceConnectOptionsUiState
import app.filemanager.ui.components.model.StringListUiState
import app.filemanager.ui.components.model.buildDeviceRoleOptionsUiState
import app.filemanager.ui.state.device.DeviceRoleState
import org.koin.compose.koinInject

data class DeviceBatchServerAccessResult(
    val connectionType: DeviceConnectType,
    val roleId: Long?,
)

@Composable
fun DeviceBatchServerAccessDialog(
    count: Int,
    eligibleCount: Int,
    connectionOptions: DeviceConnectOptionsUiState,
    onDismissRequest: () -> Unit,
    onConfirm: (DeviceBatchServerAccessResult) -> Unit
) {
    val roleState = koinInject<DeviceRoleState>()
    LaunchedEffect(roleState) {
        roleState.refresh()
    }
    val roleOptions = buildDeviceRoleOptionsUiState(roleState.roles)
    val roleNames = roleOptions.names
    var selectedConnection by remember(connectionOptions) {
        mutableStateOf(connectionOptions.labels.firstOrNull().orEmpty())
    }
    var selectedRoleName by remember(roleNames) {
        mutableStateOf(roleNames.firstOrNull().orEmpty())
    }
    val selectedConnectionType = connectionOptions.typeFor(selectedConnection)
    val selectedRoleId = roleOptions.idForName(selectedRoleName)

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("批量修改被访问") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (eligibleCount == count) {
                        "将修改已选 $count 台设备的被访问设置。"
                    } else {
                        "将修改 $eligibleCount / $count 台已选设备的被访问设置。"
                    }
                )

                DeviceBatchConnectionSection(
                    icon = Icons.AutoMirrored.Filled.CallReceived,
                    title = "被访问",
                    subtitle = "其他设备连接这些设备时",
                    iconTint = MaterialTheme.colorScheme.primary
                ) {
                    EditableExposedDropdownMenu(
                        optionsUiState = StringListUiState(connectionOptions.labels),
                        value = selectedConnection,
                        onValueChange = { value -> selectedConnection = value },
                        label = { Text("授权方式") },
                        modifier = Modifier.fillMaxWidth(),
                        readOnly = true,
                        isError = selectedConnection.isEmpty()
                    )

                    EditableExposedDropdownMenu(
                        optionsUiState = StringListUiState(roleNames),
                        value = selectedRoleName,
                        onValueChange = { value -> selectedRoleName = value },
                        label = { Text("访问角色") },
                        modifier = Modifier.fillMaxWidth(),
                        isError = roleNames.isNotEmpty() && selectedRoleName.isEmpty()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = eligibleCount > 0
                    && selectedConnectionType != null
                    && (roleNames.isEmpty() || selectedRoleId != null),
                onClick = {
                    val connectionType = selectedConnectionType ?: return@TextButton
                    onConfirm(
                        DeviceBatchServerAccessResult(
                            connectionType = connectionType,
                            roleId = selectedRoleId
                        )
                    )
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("取消")
            }
        }
    )
}

@Composable
fun DeviceBatchClientAccessDialog(
    count: Int,
    eligibleCount: Int,
    connectionOptions: DeviceConnectOptionsUiState,
    onDismissRequest: () -> Unit,
    onConfirm: (DeviceConnectType) -> Unit
) {
    var selectedConnection by remember(connectionOptions) {
        mutableStateOf(connectionOptions.labels.firstOrNull().orEmpty())
    }
    val selectedConnectionType = connectionOptions.typeFor(selectedConnection)

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("批量修改访问其他设备") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (eligibleCount == count) {
                        "将修改已选 $count 台设备访问其他设备时的连接方式。"
                    } else {
                        "将修改 $eligibleCount / $count 台已选设备访问其他设备时的连接方式。"
                    }
                )

                DeviceBatchConnectionSection(
                    icon = Icons.AutoMirrored.Filled.CallMade,
                    title = "访问其他设备",
                    subtitle = "这些设备主动连接其他设备时",
                    iconTint = MaterialTheme.colorScheme.tertiary
                ) {
                    EditableExposedDropdownMenu(
                        optionsUiState = StringListUiState(connectionOptions.labels),
                        value = selectedConnection,
                        onValueChange = { value -> selectedConnection = value },
                        label = { Text("连接方式") },
                        modifier = Modifier.fillMaxWidth(),
                        readOnly = true,
                        isError = selectedConnection.isEmpty()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = eligibleCount > 0 && selectedConnectionType != null,
                onClick = {
                    val connectionType = selectedConnectionType ?: return@TextButton
                    onConfirm(connectionType)
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun DeviceBatchConnectionSection(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}

@Composable
fun DeviceBatchDeleteDialog(
    count: Int,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("批量删除设备") },
        text = { Text("确定要删除已选 $count 台设备吗？") },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("取消")
            }
        }
    )
}
