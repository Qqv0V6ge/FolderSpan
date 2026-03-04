package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.state.device.DeviceRoleState
import org.koin.compose.koinInject

@Composable
fun EditDeviceDialog(
    device: DeviceJoinDeviceRole,
    connectionMap: Map<DeviceConnectType, String>,
    onDismissRequest: () -> Unit,
    onSaveChange: (updatedDevice: DeviceJoinDeviceRole) -> Unit
) {
    val roleState = koinInject<DeviceRoleState>()

    var deviceName by remember { mutableStateOf(device.name) }
    var deviceConnectType by remember {
        mutableStateOf(
            connectionMap[device.connectionType] ?: connectionMap.values.last()
        )
    }
    var deviceRole by remember { mutableStateOf(device.roleName) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = deviceName.isNotEmpty() && deviceConnectType.isNotEmpty(),
                onClick = {
                    val correspondingKey =
                        connectionMap.entries.find { entry -> entry.value == deviceConnectType }?.key
                            ?: return@TextButton

                    onSaveChange(
                        device.copy(
                            name = deviceName,
                            connectionType = correspondingKey,
                            roleId = if (device.category == DeviceCategory.SERVER) {
                                roleState.roles.firstOrNull { role -> role.name == deviceRole }?.id ?: -1L
                            } else {
                                -1L
                            },
                        )
                    )
                    onDismissRequest()
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("取消")
            }
        },
        title = { Text(text = "编辑设备") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = deviceName,
                    onValueChange = { value -> deviceName = value },
                    label = { Text("设备名称") },
                    isError = deviceName.isEmpty(),
                    modifier = Modifier.fillMaxWidth()
                )

                EditableExposedDropdownMenu(
                    options = connectionMap.values.toList(),
                    value = deviceConnectType,
                    isError = deviceConnectType.isEmpty(),
                    onValueChange = { value -> deviceConnectType = value },
                    label = { Text("连接状态") },
                    modifier = Modifier.fillMaxWidth()
                )

                if (device.category == DeviceCategory.SERVER) {
                    EditableExposedDropdownMenu(
                        options = roleState.roles.map { role -> role.name },
                        value = deviceRole,
                        onValueChange = { value -> deviceRole = value },
                        label = { Text("角色") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    )
}
