package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.db.DevicePermission
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.model.FileFilterTypeListUiState
import app.filemanager.ui.components.model.FileSelectionUiState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils

@Composable
fun DevicePermissionEditDialog(
    initialPermission: DevicePermission?,
    onDismiss: () -> Unit,
    onSave: (String, String?) -> Unit
) {
    val permissionKey = initialPermission?.id ?: -1L
    var path by rememberSaveable(permissionKey) {
        mutableStateOf(initialPermission?.path ?: PathUtils.getHomePath())
    }
    var comment by rememberSaveable(permissionKey) {
        mutableStateOf(initialPermission?.comment ?: "")
    }
    var showFileSelector by rememberSaveable(permissionKey) { mutableStateOf(false) }
    var selectedPath by rememberSaveable(permissionKey) {
        mutableStateOf(initialPermission?.path ?: "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initialPermission == null) "新增权限" else "编辑权限")
        },
        text = {
            Column {
                TextField(
                    value = path,
                    onValueChange = { value -> path = value },
                    singleLine = true,
                    label = { Text("路径") },
                    isError = path.isEmpty(),
                    leadingIcon = {
                        IconButton({ showFileSelector = true }) {
                            Icon(Icons.Default.FolderOpen, null)
                        }
                    },
                    trailingIcon = {
                        if (path.isNotEmpty()) {
                            IconButton({ path = "" }) {
                                Icon(Icons.Default.Close, null)
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                )

                TextField(
                    value = comment,
                    onValueChange = { value -> comment = value },
                    label = { Text("备注") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    singleLine = false,
                    trailingIcon = {
                        if (comment.isNotEmpty()) {
                            IconButton({ comment = "" }) {
                                Icon(Icons.Default.Close, null)
                            }
                        }
                    },
                    maxLines = 3
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(path, comment.ifEmpty { null })
                    onDismiss()
                },
                enabled = path.isNotEmpty(),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )

    if (showFileSelector) {
        DevicePermissionPathSelectorDialog(
            selectedPath = selectedPath,
            onConfirm = { selected ->
                path = selected
                showFileSelector = false
            },
            onDismiss = { showFileSelector = false },
            onPathChanged = { value -> selectedPath = value }
        )
    }
}

@Composable
private fun DevicePermissionPathSelectorDialog(
    selectedPath: String,
    onPathChanged: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var currentPath by remember(selectedPath) {
        mutableStateOf(selectedPath.ifEmpty { PathUtils.getHomePath() })
    }
    var selectedFolderPath by remember(selectedPath) {
        mutableStateOf(selectedPath.takeIf { it.isNotEmpty() })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择路径") },
        text = {
            FileSelector(
                openPath = currentPath,
                initialSelectionUiState = FileSelectionUiState(
                    selectedFolderPath
                        ?.takeIf { path -> path.isNotEmpty() }
                        ?.let { path -> FileUtils.getFile(path).getOrNull()?.let { file -> listOf(file) } }
                        ?: emptyList()
                ),
                fileFilterTypesUiState = FileFilterTypeListUiState(listOf(FileFilterType.Folder)),
                selectionFilterTypesUiState = FileFilterTypeListUiState(listOf(FileFilterType.Folder)),
                isSingleSelection = true,
                onFilesSelected = { files ->
                    selectedFolderPath = files.lastOrNull()?.path
                },
                onPathChanged = { path ->
                    currentPath = path
                }
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val path = selectedFolderPath ?: currentPath
                    onPathChanged(path)
                    onConfirm(path)
                },
                enabled = selectedFolderPath != null || currentPath.isNotBlank()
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
