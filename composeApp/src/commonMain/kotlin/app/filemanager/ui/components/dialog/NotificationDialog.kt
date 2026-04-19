package app.filemanager.ui.components.dialog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.Local
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.model.FileFilterTypeListUiState
import app.filemanager.ui.components.model.FileSelectionUiState
import app.filemanager.ui.components.model.DeviceRoleOptionsUiState
import app.filemanager.utils.PathUtils

@Composable
fun DeviceShareSavePathDialog(
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
    onDismissRequest: () -> Unit = {},
    openPath: String = PathUtils.getHomePath(),
    title: String = "请选择要保存的目录"
) {
    var selectedFolder by remember { mutableStateOf<FileSimpleInfo?>(null) }

    AlertDialog(
        title = { Text(title) },
        text = {
            FileSelector(
                deskType = Local(),
                openPath = openPath,
                initialSelectionUiState = FileSelectionUiState(
                    selectedFolder?.let { folder -> listOf(folder) } ?: emptyList()
                ),
                isSingleSelection = true,
                fileFilterTypesUiState = FileFilterTypeListUiState(listOf(FileFilterType.Folder)),
                onFilesSelected = { files ->
                    selectedFolder = files.lastOrNull()
                }
            )
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                onClick = {
                    val path = selectedFolder?.path ?: return@TextButton
                    onConfirm(path)
                },
                enabled = selectedFolder != null
            ) {
                Text("确认")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("取消")
            }
        }
    )
}

@Composable
fun DeviceRoleSelectionDialog(
    title: String = "选择设备角色",
    prompt: String,
    roleOptions: DeviceRoleOptionsUiState,
    selectedRoleId: Long?,
    onRoleSelect: (Long) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onDismissRequest: () -> Unit = {},
    emptyHint: String? = null,
    confirmText: String = "确认",
    cancelText: String = "取消"
) {
    AlertDialog(
        title = { Text(title) },
        text = {
            Column {
                Text(prompt)
                Spacer(modifier = Modifier.height(16.dp))

                roleOptions.roles.forEach { role ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onRoleSelect(role.id) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedRoleId == role.id,
                            onClick = { onRoleSelect(role.id) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(role.name)
                    }
                }

                if (roleOptions.roles.isEmpty() && !emptyHint.isNullOrBlank()) {
                    Text(emptyHint)
                }
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = selectedRoleId != null
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(cancelText)
            }
        }
    )
}
