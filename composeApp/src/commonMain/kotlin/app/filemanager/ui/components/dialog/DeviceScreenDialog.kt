package app.filemanager.ui.components.dialog

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.filemanager.db.Device as DbDevice

@Composable
fun DeviceEditDialog(
    selectedDevice: DbDevice,
    editedName: String,
    onEditedNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (DbDevice) -> Unit
) {
    var isNameError by remember { mutableStateOf(editedName.isBlank()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑设备名称") },
        text = {
            TextField(
                value = editedName,
                onValueChange = { value ->
                    onEditedNameChange(value)
                    isNameError = value.isBlank()
                },
                label = { Text("设备名称") },
                singleLine = true,
                isError = isNameError,
                supportingText = {
                    if (isNameError) {
                        Text("设备名称不能为空")
                    }
                },
                trailingIcon = {
                    if (editedName.isNotEmpty()) {
                        IconButton(onClick = { onEditedNameChange("") }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "清空"
                            )
                        }
                    }
                }
            )
        },
        confirmButton = {
            TextButton(
                enabled = editedName.isNotEmpty() && selectedDevice.name != editedName,
                onClick = { onConfirm(selectedDevice) }
            ) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
fun DeleteDeviceDialog(
    selectedDevice: DbDevice,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认删除") },
        text = { Text("确定要删除设备 \"${selectedDevice.name}\" 吗？") },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
