package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.ui.components.file.FileSelector

@Composable
fun EasyFileSharePathSelectorDialog(
    openPath: String,
    initialSelectedFiles: List<FileSimpleInfo>,
    onConfirm: (List<FileSimpleInfo>) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedFiles by remember(initialSelectedFiles) { mutableStateOf(initialSelectedFiles) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择默认分享路径") },
        text = {
            FileSelector(
                openPath = openPath,
                defaultCheckedFiles = selectedFiles,
                onFilesSelected = { files ->
                    selectedFiles = files
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedFiles) }) {
                Text("完成")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear) {
                    Text("清空")
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        }
    )
}
