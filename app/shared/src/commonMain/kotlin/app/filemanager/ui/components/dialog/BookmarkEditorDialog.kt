package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.model.FileFilterTypeListUiState
import app.filemanager.ui.components.model.FileSelectionUiState
import app.filemanager.ui.components.model.StringListUiState
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.displayName
import app.filemanager.utils.PathUtils
import kotlin.enums.enumEntries

// 书签编辑弹窗（支持选择路径与类型）
@Composable
fun BookmarkEditorDialog(
    deskType: DiskBase,
    title: String,
    confirmText: String,
    initialName: String = "",
    initialPath: String = "",
    initialType: DrawerBookmarkType = DrawerBookmarkType.Custom,
    onDismiss: () -> Unit,
    onConfirm: (name: String, path: String, type: DrawerBookmarkType) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var path by remember(initialPath) { mutableStateOf(initialPath) }
    var selectedType by remember(initialType) { mutableStateOf(initialType) }
    var nameError by remember { mutableStateOf(false) }
    var pathError by remember { mutableStateOf(false) }
    var showFileSelector by remember { mutableStateOf(false) }

    val types = remember { enumEntries<DrawerBookmarkType>() }
    val typeLabels = remember { types.associateWith { item ->  item.displayName() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = path,
                    onValueChange = { item ->
                        path = item
                        if (pathError) pathError = false
                    },
                    label = { Text("路径") },
                    isError = pathError,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        IconButton(onClick = { showFileSelector = true }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "选择路径")
                        }
                    }
                )
                if (pathError) {
                    Text(
                        "请输入有效路径",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                TextField(
                    value = name,
                    onValueChange = { item ->
                        name = item
                        if (nameError) nameError = false
                    },
                    label = { Text("名称") },
                    isError = nameError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (nameError) {
                    Text(
                        "请输入书签名称",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                EditableExposedDropdownMenu(
                    optionsUiState = StringListUiState(types.map { item ->  typeLabels[item] ?: item.name }),
                    value = typeLabels[selectedType] ?: selectedType.name,
                    onValueChange = { label ->
                        types.firstOrNull { item ->  typeLabels[item] == label }?.let { item ->  selectedType = item }
                    },
                    label = { Text("类型") },
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                nameError = name.isBlank()
                pathError = path.isBlank()
                if (!nameError && !pathError) {
                    onConfirm(name.trim(), path.trim(), selectedType)
                }
            }) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )

    if (showFileSelector) {
        PathSelectorDialog(
            deskType = deskType,
            openPath = path.ifBlank { PathUtils.getHomePath() },
            onDismiss = { showFileSelector = false },
            onConfirm = { file ->
                showFileSelector = false
                file?.let { item ->
                    path = item.path
                    pathError = false
                    if (name.isBlank()) {
                        name = item.name.ifBlank { item.path }
                        nameError = false
                    }
                }
            }
        )
    }
}

// 路径选择对话框：用于复用的目录选择弹窗
@Composable
fun PathSelectorDialog(
    deskType: DiskBase,
    openPath: String,
    onDismiss: () -> Unit,
    onConfirm: (FileSimpleInfo?) -> Unit
) {
    var selected by remember { mutableStateOf<FileSimpleInfo?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择路径") },
        text = {
            FileSelector(
                deskType = deskType,
                openPath = openPath,
                initialSelectionUiState = FileSelectionUiState(
                    selected?.let { item -> listOf(item) } ?: emptyList()
                ),
                fileFilterTypesUiState = FileFilterTypeListUiState(listOf(FileFilterType.Folder)),
                onFilesSelected = { choices ->
                    selected = choices.lastOrNull()
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }, enabled = selected != null) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
