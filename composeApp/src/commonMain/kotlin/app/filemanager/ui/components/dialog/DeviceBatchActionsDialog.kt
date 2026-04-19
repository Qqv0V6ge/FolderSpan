package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.components.model.DeviceConnectOptionsUiState
import app.filemanager.ui.components.model.StringListUiState
import app.filemanager.ui.components.model.buildDeviceRoleOptionsUiState
import app.filemanager.ui.state.device.DeviceRoleState
import org.koin.compose.koinInject

@Composable
fun DeviceBatchConnectionDialog(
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
        title = { Text("批量修改连接状态") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (eligibleCount == count) {
                        "将修改已选 $count 台设备的连接状态。"
                    } else {
                        "将修改 $eligibleCount / $count 台已选设备的连接状态。"
                    }
                )

                EditableExposedDropdownMenu(
                    optionsUiState = StringListUiState(connectionOptions.labels),
                    value = selectedConnection,
                    onValueChange = { value -> selectedConnection = value },
                    label = { Text("连接状态") },
                    modifier = Modifier.fillMaxWidth(),
                    isError = selectedConnection.isEmpty()
                )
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
fun DeviceBatchRoleDialog(
    count: Int,
    eligibleCount: Int,
    onDismissRequest: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    val roleState = koinInject<DeviceRoleState>()
    val roleOptions = remember(roleState.roles) {
        buildDeviceRoleOptionsUiState(roleState.roles)
    }
    val roleNames = roleOptions.names
    var selectedRoleName by remember(roleNames) {
        mutableStateOf(roleNames.firstOrNull().orEmpty())
    }
    val selectedRoleId = roleOptions.idForName(selectedRoleName)

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("批量修改角色") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (eligibleCount == count) {
                        "将修改已选 $count 台设备的角色。"
                    } else {
                        "将修改 $eligibleCount / $count 台已选设备的角色。"
                    }
                )

                EditableExposedDropdownMenu(
                    optionsUiState = StringListUiState(roleNames),
                    value = selectedRoleName,
                    onValueChange = { value -> selectedRoleName = value },
                    label = { Text("角色") },
                    modifier = Modifier.fillMaxWidth(),
                    isError = selectedRoleName.isEmpty()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = eligibleCount > 0 && selectedRoleId != null,
                onClick = {
                    val roleId = selectedRoleId ?: return@TextButton
                    onConfirm(roleId)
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
