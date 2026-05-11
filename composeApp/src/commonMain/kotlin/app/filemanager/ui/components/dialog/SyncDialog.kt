package app.filemanager.ui.components.dialog

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import app.filemanager.data.main.DiskBase
import app.filemanager.ui.components.file.FileSelector

@Composable
fun SyncPathSelectorDialog(
    title: String,
    deskType: DiskBase,
    selectedPath: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var currentPath by remember(selectedPath, deskType.pathSeparator) {
        mutableStateOf(selectedPath.ifBlank { deskType.pathSeparator })
    }
    var selectedItemPath by remember(selectedPath, deskType.pathSeparator) {
        mutableStateOf<String?>(null)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            FileSelector(
                deskType = deskType,
                openPath = currentPath,
                isSingleSelection = true,
                onFilesSelected = { files ->
                    selectedItemPath = files.lastOrNull()?.path
                },
                onPathChanged = { path ->
                    currentPath = path
                }
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(selectedItemPath ?: currentPath) },
                enabled = selectedItemPath != null || currentPath.isNotBlank(),
            ) {
                Text("完成")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
