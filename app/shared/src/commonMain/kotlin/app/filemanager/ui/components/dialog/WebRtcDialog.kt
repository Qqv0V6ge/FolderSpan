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
import app.filemanager.ui.components.model.FileFilterTypeListUiState
import app.filemanager.ui.components.model.FileSelectionUiState

@Composable
fun WebRtcFileSelectorDialog(
    openPath: String,
    initialSelectionUiState: FileSelectionUiState = FileSelectionUiState(),
    onConfirm: (FileSelectionUiState) -> Unit,
    onDismiss: () -> Unit
) {
    val selectedFiles = remember(initialSelectionUiState) {
        mutableStateListOf<FileSimpleInfo>().apply {
            addAll(initialSelectionUiState.files)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择发送文件") },
        text = {
            FileSelector(
                openPath = openPath,
                initialSelectionUiState = FileSelectionUiState(selectedFiles.toList()),
                selectionFilterTypesUiState = FileFilterTypeListUiState(listOf(FileFilterType.File)),
                onFilesSelected = { files ->
                    selectedFiles.clear()
                    selectedFiles.addAll(files)
                }
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(FileSelectionUiState(selectedFiles.toList())) },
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
