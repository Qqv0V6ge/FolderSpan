package app.filemanager.ui.components.dialog

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    var path by remember(selectedPath, deskType.pathSeparator) {
        mutableStateOf(selectedPath.ifBlank { deskType.pathSeparator })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            FileSelector(
                deskType = deskType,
                openPath = path,
                isSingleSelection = true,
                onFilesSelected = { files ->
                    files.lastOrNull()?.let { selected ->
                        path = selected.path
                    }
                }
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(path) },
                enabled = path.isNotBlank(),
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
