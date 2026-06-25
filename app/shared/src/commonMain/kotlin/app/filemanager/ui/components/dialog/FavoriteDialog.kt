package app.filemanager.ui.components.dialog

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.model.FileSelectionUiState

@Composable
fun FavoritePickerDialog(
    deskType: DiskBase,
    openPath: String,
    onDismiss: () -> Unit,
    onConfirm: (List<FileSimpleInfo>) -> Unit
) {
    val selectedFiles = remember { mutableStateListOf<FileSimpleInfo>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择收藏项") },
        text = {
            FileSelector(
                deskType = deskType,
                openPath = openPath,
                initialSelectionUiState = FileSelectionUiState(selectedFiles.toList()),
                onFilesSelected = { files ->
                    selectedFiles.clear()
                    selectedFiles.addAll(files)
                }
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(selectedFiles.toList()) },
                enabled = selectedFiles.isNotEmpty()
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
