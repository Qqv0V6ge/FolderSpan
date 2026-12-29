package com.folderspan.ui.components.dialog

import strings.AppStrings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.folderspan.data.main.DiskBase
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.ui.components.file.FileSelectorEntryRegion
import com.folderspan.ui.components.file.FileSelectorConstraints
import com.folderspan.ui.components.file.FileSelectorEntryKind
import com.folderspan.ui.components.file.FileSelectorFeatureKeys
import com.folderspan.ui.components.file.rememberFileSelectorPathMemory

@Composable
fun SyncPathSelectorDialog(
    title: String,
    deskType: DiskBase,
    selectedPath: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    featureKey: String = FileSelectorFeatureKeys.SYNC_SOURCE_PATH,
    directoriesOnly: Boolean = false,
    onConfirmFile: (FileSimpleInfo?) -> Unit = {},
    directoriesOnly: Boolean = false,
    allowMultiple: Boolean = false,
    onConfirmMultiple: ((List<FileSimpleInfo>) -> Unit)? = null,
) {
    val defaultOpenPath = selectedPath.ifBlank { deskType.pathSeparator }
    val pathMemory = rememberFileSelectorPathMemory(
        featureKey = featureKey,
        deskType = deskType,
        defaultOpenPath = defaultOpenPath,
        preferDefaultOpenPath = selectedPath.isNotBlank() && selectedPath != deskType.pathSeparator,
    )
    var currentPath by remember(pathMemory) {
        mutableStateOf(pathMemory.initialOpenPath)
    }
    var selectedItem by remember(selectedPath, deskType.pathSeparator) {
        mutableStateOf<FileSimpleInfo?>(null)
    }
    var selectedItems by remember(selectedPath, deskType.pathSeparator) {
        mutableStateOf<List<FileSimpleInfo>>(emptyList())
    }

    FullSizeFileSelectorDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.ui_cancel)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (allowMultiple && onConfirmMultiple != null && selectedItems.isNotEmpty()) {
                        pathMemory.recordConfirm(selectedItems.first().path)
                        onConfirmMultiple(selectedItems)
                    } else {
                        val resolved = selectedItem?.path ?: currentPath
                        pathMemory.recordConfirm(resolved)
                        onConfirm(resolved)
                        onConfirmFile(selectedItem)
                    }
                },
                enabled = (allowMultiple && selectedItems.isNotEmpty()) || selectedItem != null || currentPath.isNotBlank(),
            ) {
                Text(AppStrings.ui_complete)
            }
        },
    ) {
        val constraints = if (directoriesOnly) {
            FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.Directory))
        } else FileSelectorConstraints.Unrestricted
        FileSelectorEntryRegion(
            displayConstraints = constraints,
            selectionConstraints = constraints,
            deskType = deskType,
            openPath = pathMemory.initialOpenPath,
            pathMemory = pathMemory,
            isSingleSelection = !allowMultiple,
            selectionConstraints = if (directoriesOnly) {
                FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.Directory))
            } else {
                FileSelectorConstraints.Unrestricted
            },
            onFilesSelected = { files ->
                selectedItems = files
                selectedItem = files.lastOrNull()
            },
            onPathChanged = { path ->
                currentPath = path
            },
        )
    }
}
