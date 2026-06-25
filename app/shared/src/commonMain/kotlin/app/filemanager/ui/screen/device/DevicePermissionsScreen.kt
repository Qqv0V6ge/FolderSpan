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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.db.DevicePermission
import app.filemanager.exception.EmptyDataException
import app.filemanager.ui.components.dialog.DevicePermissionEditDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.dialog.SearchDialog
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.device.DevicePermissionState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class DevicePermissionScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val state = koinInject<DevicePermissionState>()

        val mainState = koinInject<MainState>()
        val scope = rememberCoroutineScope()
        var devicePermission by remember { mutableStateOf<DevicePermission?>(null) }
        var openDialog by rememberSaveable { mutableStateOf(false) }
        var showSearchDialog by rememberSaveable { mutableStateOf(false) }
        var searchText by rememberSaveable { mutableStateOf("") }
        var searchDraft by rememberSaveable { mutableStateOf("") }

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
                        IconButton(onClick = {
                            searchDraft = searchText
                            showSearchDialog = true
                        }) {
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
                errorState = if (filteredPermissions.isEmpty()) {
                    GridListErrorState.EmptyData()
                } else {
                    null
                },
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
                    query = searchDraft,
                    onQueryChange = { item -> searchDraft = item },
                    onConfirm = {
                        searchText = searchDraft.trim()
                        showSearchDialog = false
                    },
                    onDismissRequest = { showSearchDialog = false },
                    confirmText = "搜索",
                    dismissText = "重置",
                    onDismissButtonClick = {
                        searchText = ""
                        searchDraft = ""
                        showSearchDialog = false
                    },
                    label = "路径或备注",
                    onClear = { searchDraft = "" },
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

}
