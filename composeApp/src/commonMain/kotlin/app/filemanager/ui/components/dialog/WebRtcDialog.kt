package app.filemanager.ui.components.dialog

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.ui.components.file.FileSelector

@Composable
fun WebRtcFileSelectorDialog(
    openPath: String,
    initialSelectedFiles: List<FileSimpleInfo> = emptyList(),
    onConfirm: (List<FileSimpleInfo>) -> Unit,
    onDismiss: () -> Unit
) {
    val selectedFiles = remember {
        mutableStateListOf<FileSimpleInfo>().apply {
            addAll(initialSelectedFiles)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择发送文件") },
        text = {
            FileSelector(
                openPath = openPath,
                defaultCheckedFiles = selectedFiles,
                selectionFilterTypes = arrayOf(FileFilterType.File),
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
                Text("发送")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
