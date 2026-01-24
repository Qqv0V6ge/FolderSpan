@file:OptIn(kotlin.time.ExperimentalTime::class)

package app.filemanager.ui.screen.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.db.DevicePermission
import app.filemanager.exception.EmptyDataException
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.dialog.SearchDialog
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.device.DevicePermissionState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class DevicePermissionScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val state = koinInject<DevicePermissionState>()

        val mainState = koinInject<MainState>()
        val scope = rememberCoroutineScope()
        var devicePermission by remember { mutableStateOf<DevicePermission?>(null) }
        var openDialog by remember { mutableStateOf(false) }
        var showSearchDialog by remember { mutableStateOf(false) }
        var searchText by remember { mutableStateOf("") }

        val snackbarHostState = remember { SnackbarHostState() }

        val filteredPermissions by remember {
            derivedStateOf {
                if (searchText.isBlank()) {
                    state.permissions
                } else {
                    state.permissions.filter { permission ->
                        permission.path.contains(searchText, ignoreCase = true) ||
                                permission.comment?.contains(searchText, ignoreCase = true) ?: false
                    }
                }
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("权限") },
                    navigationIcon = {
                        IconButton(
                            onClick = { navigator.pop() }
                        ) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        IconButton(onClick = { showSearchDialog = true }) {
                            Icon(Icons.Filled.Search, contentDescription = null)
                        }
                    }
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { openDialog = true },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("新增") }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            GridList(
                modifier = Modifier.padding(paddingValues),
                exception = if (filteredPermissions.isEmpty()) EmptyDataException() else null,
                floatingActionButtonPadding = GridListFabPadding
            ) {
                itemsIndexed(filteredPermissions, key = { _, permission -> permission.id }) { index, permission ->
                    PermissionItem(
                        permission = permission,
                        onToggleStatus = { updatedPermission ->
                            scope.launch {
                                state.update(updatedPermission, index)
                            }
                        },
                        onEdit = {
                            devicePermission = permission
                            openDialog = true
                        },
                        onDelete = {
                            scope.launch(Dispatchers.Default) {
                                when (snackbarHostState.showSnackbar(
                                    message = permission.path,
                                    actionLabel = "删除",
                                    withDismissAction = true,
                                    duration = SnackbarDuration.Short
                                )) {
                                    SnackbarResult.Dismissed -> {}
                                    SnackbarResult.ActionPerformed -> {
                                        state.delete(permission, index)
                                    }
                                }
                            }
                        }
                    )
                }
            }

            if (openDialog) {
                DevicePermissionEditDialog(
                    initialPermission = devicePermission,
                    onDismiss = {
                        devicePermission = null
                        openDialog = false
                    },
                    onSave = { path, comment ->
                        if (devicePermission != null) {
                            scope.launch {
                                state.update(
                                    devicePermission!!.copy(
                                        path = path,
                                        comment = comment
                                    ),
                                    state.permissions.indexOf(devicePermission!!)
                                )
                            }
                        } else {
                            scope.launch {
                                state.create(path, comment)
                            }
                        }
                    }
                )
            }

            if (showSearchDialog) {
                SearchDialog(
                    title = "搜索权限",
                    query = searchText,
                    onQueryChange = { item ->  searchText = item },
                    onConfirm = { showSearchDialog = false },
                    onDismissRequest = { showSearchDialog = false },
                    confirmText = "完成",
                    dismissText = "重置",
                    onDismissButtonClick = {
                        searchText = ""
                        showSearchDialog = false
                    },
                    label = "路径或备注",
                    onClear = { searchText = "" },
                    clearIcon = Icons.Default.Close
                )
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun PermissionItem(
        permission: DevicePermission,
        onToggleStatus: (DevicePermission) -> Unit,
        onEdit: () -> Unit,
        onDelete: () -> Unit
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(8.dp),
        ) {
            Column(modifier = Modifier) {
                Box(Modifier.clickable(onClick = onEdit)) {
                    Row(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = permission.path,
                                style = typography.titleMedium
                            )
                            val comment = permission.comment
                            if (comment != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = comment,
                                    style = typography.bodyMedium,
                                    color = colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Default.Delete, null)
                        }
                    }
                }
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("权限列表")
                    FlowRow {
                        FilterChip(
                            selected = permission.useAll,
                            onClick = { onToggleStatus(permission.copy(useAll = !permission.useAll)) },
                            shape = RoundedCornerShape(25.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                                .align(Alignment.CenterVertically),
                            label = { Text("应用到子级") }
                        )
                        FilterChip(
                            selected = permission.read,
                            onClick = { onToggleStatus(permission.copy(read = !permission.read)) },
                            shape = RoundedCornerShape(25.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                                .align(Alignment.CenterVertically),
                            label = { Text("读取") }
                        )
                        FilterChip(
                            selected = permission.write,
                            onClick = { onToggleStatus(permission.copy(write = !permission.write)) },
                            shape = RoundedCornerShape(25.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                                .align(Alignment.CenterVertically),
                            label = { Text("写入") }
                        )
                        FilterChip(
                            selected = permission.remove,
                            onClick = { onToggleStatus(permission.copy(remove = !permission.remove)) },
                            shape = RoundedCornerShape(25.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                                .align(Alignment.CenterVertically),
                            label = { Text("删除") }
                        )
                        FilterChip(
                            selected = permission.rename,
                            onClick = { onToggleStatus(permission.copy(rename = !permission.rename)) },
                            shape = RoundedCornerShape(25.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                                .align(Alignment.CenterVertically),
                            label = { Text("重命名") }
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun DevicePermissionEditDialog(
        initialPermission: DevicePermission?,
        onDismiss: () -> Unit,
        onSave: (String, String?) -> Unit
    ) {
        var path by remember { mutableStateOf(initialPermission?.path ?: PathUtils.getHomePath()) }
        var comment by remember { mutableStateOf(initialPermission?.comment ?: "") }
        var showFileSelector by remember { mutableStateOf(false) }
        var selectedPath by remember { mutableStateOf(initialPermission?.path ?: "") }

        AlertDialog(
            onDismissRequest = { onDismiss() },
            title = {
                Text(if (initialPermission == null) "新增权限" else "编辑权限")
            },
            text = {
                Column {
                    // 设备路径
                    TextField(
                        value = path,
                        onValueChange = { item ->  path = item },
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
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    )

                    // 备注 (comment)
                    TextField(
                        value = comment,
                        onValueChange = { item ->  comment = item },
                        label = { Text("备注") },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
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
            AlertDialog(
                onDismissRequest = { showFileSelector = false },
                title = { Text("选择路径") },
                text = {
                    FileSelector(
                        openPath = selectedPath.ifEmpty { PathUtils.getHomePath() },
                        defaultCheckedFiles = if (selectedPath.isNotEmpty()) {
                            FileUtils.getFile(selectedPath).getOrNull()?.let { item ->  listOf(item) } ?: emptyList()
                        } else {
                            emptyList()
                        },
                        fileFilterTypes = arrayOf(FileFilterType.Folder),
                        selectionFilterTypes = arrayOf(FileFilterType.Folder),
                        isSingleSelection = true,
                        onFilesSelected = { files ->
                            files.lastOrNull()?.let { item ->
                                selectedPath = item.path
                            }
                        }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        path = selectedPath
                        showFileSelector = false
                    }) {
                        Text("完成")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showFileSelector = false }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}
