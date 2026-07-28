package com.folderspan.ui.components.dialog

import strings.AppStrings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.ui.components.file.FileSelector
import com.folderspan.ui.components.model.FileSelectionUiState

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
        title = { Text(AppStrings.ui_select_favorites_e72078f3) },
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
                Text(AppStrings.ui_add)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.ui_cancel)
            }
        }
    )
}
