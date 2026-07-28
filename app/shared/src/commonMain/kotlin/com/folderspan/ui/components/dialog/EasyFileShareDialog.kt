package com.folderspan.ui.components.dialog

import strings.AppStrings

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.folderspan.ui.components.file.FileSelector
import com.folderspan.ui.components.model.FileSelectionUiState

@Composable
fun EasyFileSharePathSelectorDialog(
    openPath: String,
    initialSelectionUiState: FileSelectionUiState,
    onConfirm: (FileSelectionUiState) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedFiles by remember(initialSelectionUiState) {
        mutableStateOf(initialSelectionUiState.files)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.ui_select_default_sharing_path) },
        text = {
            FileSelector(
                openPath = openPath,
                initialSelectionUiState = FileSelectionUiState(selectedFiles),
                onFilesSelected = { files ->
                    selectedFiles = files
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(FileSelectionUiState(selectedFiles)) }) {
                Text(AppStrings.ui_complete)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear) {
                    Text(AppStrings.ui_clear)
                }
                TextButton(onClick = onDismiss) {
                    Text(AppStrings.ui_cancel)
                }
            }
        }
    )
}
