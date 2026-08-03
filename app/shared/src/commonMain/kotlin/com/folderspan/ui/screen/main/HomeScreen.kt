package com.folderspan.ui.screen.main

import strings.AppStrings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.toIcon
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.extensions.fileOperationKey
import com.folderspan.extensions.parsePath
import com.folderspan.ui.components.appbar.AppBarPath
import com.folderspan.ui.components.dialog.*
import com.folderspan.ui.components.file.FileBottomAppMenu
import com.folderspan.ui.components.file.FileIcon
import com.folderspan.ui.components.file.FileMenu
import com.folderspan.ui.components.model.FileListUiState
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.screen.file.FileScreen
import com.folderspan.ui.state.file.FileFilterState
import com.folderspan.ui.state.file.FileOperationState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.*
import com.folderspan.utils.VerificationUtils
import com.folderspan.ui.navigation.AppScreenRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

object HomeScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val scope = rememberCoroutineScope()

        val mainState = koinInject<MainState>()
        val editPath by mainState.isEditPath.collectAsState()

        val fileState = koinInject<FileState>()
        val homeState = koinInject<HomeState>()
        val path by fileState.path.collectAsState()
        val isCreateFolder by homeState.isCreateFolder.collectAsState()
        val deskType by fileState.deskType.collectAsState()
        val canWriteCurrentDesk = deskType.menuPermission?.write == true

        val fileOperationState = koinInject<FileOperationState>()
        val isWarningOperationDialog by fileOperationState.isWarningOperationDialog.collectAsState()

        val snackbarHostState = remember { SnackbarHostState() }
        AppScaffold(
            topBar = { HomeTopBar() },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = { HomeBottomBar(snackbarHostState) },
            floatingActionButton = {
                if (homeState.checkedFileSimpleInfo.isEmpty() && canWriteCurrentDesk) {
                    ExtendedFloatingActionButton(
                        onClick = { homeState.updateCreateFolder(true) },
                        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                        text = { Text(AppStrings.ui_new_2cd9e6ce) }
                    )
                }
            }
        ) { item ->
            Column(Modifier.padding(item)) {
                FileScreen(snackbarHostState)
            }
        }

        if (isCreateFolder) {
            TextFieldWithTypeDialog(
                title = AppStrings.ui_add_new_items,
                label = AppStrings.ui_name,
                initType = FileType.FOLDER,
                verifyFun = { text, type ->
                    when (type) {
                        FileType.FOLDER -> VerificationUtils.folder(text, fileState.fileAndFolder)
                        FileType.FILE -> VerificationUtils.file(text, fileState.fileAndFolder)
                    }
                },
                onConfirm = { name, type ->
                    homeState.updateCreateFolder(false)
                    scope.launch(Dispatchers.Default) {
                        when (type) {
                            FileType.FOLDER -> {
                                fileState.createFolder(path, name)
                                    .onSuccess {
                                        fileState.updateFileAndFolder()
                                    }
                                    .onFailure { throwable ->
                                        snackbarHostState.showSnackbar(
                                            message = throwable.message ?: AppStrings.ui_creation_failed,
                                            withDismissAction = true,
                                            duration = SnackbarDuration.Short
                                        )
                                    }
                            }

                            FileType.FILE -> {
                                fileState.createFile(path, name)
                                    .onSuccess {
                                        fileState.updateFileAndFolder()
                                    }
                                    .onFailure { throwable ->
                                        snackbarHostState.showSnackbar(
                                            message = throwable.message ?: AppStrings.ui_creation_failed,
                                            withDismissAction = true,
                                            duration = SnackbarDuration.Short
                                        )
                                    }
                            }
                        }
                    }
                },
                onCancel = {
                    homeState.updateCreateFolder(false)
                }
            )
        }

        if (editPath) {
            val childDirectoryPaths = fileState.fileAndFolder
                .filter { item -> item.isDirectory }
                .map { item -> item.path }

            PathDropdownDialog(
                initText = path,
                directoryPaths = childDirectoryPaths,
                pathSeparator = deskType.pathSeparator.ifBlank { "/" },
                loadDirectoryPaths = { directoryPath ->
                    fileState.getFileAndFolder(directoryPath).map { files ->
                        files.filter { item -> item.isDirectory }.map { item -> item.path }
                    }
                },
                onConfirm = { item ->
                    mainState.updateEditPath(false)
                    if (item.isEmpty()) return@PathDropdownDialog
                    if (item.parsePath().isNotEmpty()) {
                        scope.launch(Dispatchers.Default) {
                            val target = fileState.getFile(item).getOrNull() ?: return@launch
                            if (target.isDirectory) {
                                homeState.clearAutoHighlightIfNeeded()
                                fileState.updatePath(target.path)
                            } else {
                                homeState.openPathWithHighlight(target.path)
                            }
                        }
                    }
                },
                onCancel = {
                    mainState.updateEditPath(false)
                }
            )
        }

        if (isWarningOperationDialog) {
            FileWarningOperationDialog()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun HomeTopBar() {
        val mainState = koinInject<MainState>()
        val expandDrawer by mainState.isExpandDrawer.collectAsState()
        val notificationState = koinInject<NotificationState>()
        val revision = notificationState.revision
        val unreadCount = remember(revision) {
            notificationState.notifications.count { item -> !item.isRead && item.shouldShowInBell() }
        }

        TopAppBar(
            title = { AppBarPath() },
            navigationIcon = {
                IconButton({ mainState.updateExpandDrawer(!expandDrawer) }) {
                    BadgedBox(badge = {
                        if (!expandDrawer && unreadCount > 0) {
                            Badge { Text(unreadCount.toString()) }
                        }
                    }) {
                        Icon(if (expandDrawer) Icons.Default.Close else Icons.Default.Menu, null)
                    }
                }
            },
            actions = {
                IconButton({ mainState.updateEditPath(true) }) {
                    Icon(Icons.Default.Edit, null)
                }
            }
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    internal fun HomeBottomBar(
        snackbarHostState: SnackbarHostState,
        previewState: HomeBottomBarPreviewState? = null,
    ) {
        if (previewState != null) {
            HomeBottomBarContent(
                selectedFileCount = previewState.selectedFiles.size,
                isCheckedAll = previewState.isCheckedAll,
                isPasteCopyFile = previewState.isPasteCopyFile,
                isPasteMoveFile = previewState.isPasteMoveFile,
                canPasteIntoCurrent = previewState.canPasteIntoCurrent,
                hasMenuPermission = previewState.hasMenuPermission,
                canCreateInCurrentDesk = previewState.canCreateInCurrentDesk,
                onToggleSelectAll = {},
                onSelectedFilesClick = {},
                onPasteClick = {},
                onCancelClick = {},
                onCreateClick = {},
                menuContent = {
                    FileMenu(
                        permission = previewState.menuPermission,
                        onCopy = {},
                        onMove = {},
                        onDelete = {},
                        onFavorite = {},
                        onShare = {},
                        onInfo = {}
                    )
                }
            )
            return
        }

        val scope = rememberCoroutineScope()

        val homeState = koinInject<HomeState>()

        if (homeState.checkedFileSimpleInfo.isEmpty()) {
            return
        }

        val fileState = koinInject<FileState>()
        val path by fileState.path.collectAsState()
        val isPasteCopyFile by homeState.isPasteCopyFile.collectAsState()
        val isPasteMoveFile by homeState.isPasteMoveFile.collectAsState()
        val deskType by fileState.deskType.collectAsState()
        val basePermission = deskType.menuPermission ?: DiskMenuPermission()
        val canWriteCurrentDesk = basePermission.write
        val canPasteIntoCurrent = basePermission.paste
        val hasMenuPermission = basePermission.hasAnyPermission()

        val fileFilterState = koinInject<FileFilterState>()
        val updateKey by fileFilterState.updateKey.collectAsState()

        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var showSelectedFilesSheet by remember { mutableStateOf(false) }
        val selectedFiles by remember(homeState) {
            derivedStateOf { homeState.checkedFileSimpleInfo.toList() }
        }
        var batchInfoFiles by remember { mutableStateOf<List<FileSimpleInfo>>(emptyList()) }

        LaunchedEffect(selectedFiles.size) {
            if (selectedFiles.isEmpty() && showSelectedFilesSheet) {
                if (sheetState.isVisible) {
                    sheetState.hide()
                }
                showSelectedFilesSheet = false
            }
        }

        val currentEntries by remember(fileState) {
            derivedStateOf { fileState.fileAndFolder.toList() }
        }
        val files = remember(currentEntries, updateKey) {
            fileFilterState.filter(currentEntries, updateKey)
        }
        val selectedFileSet = remember(selectedFiles) { selectedFiles.toSet() }
        val isCheckedAll = selectedFiles.size == files.size && selectedFileSet.containsAll(files)
        if (showSelectedFilesSheet) {
            ModalBottomSheet(
                onDismissRequest = {
                    scope.launch {
                        if (sheetState.isVisible) {
                            sheetState.hide()
                        }
                        showSelectedFilesSheet = false
                    }
                },
                sheetState = sheetState
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Text(text = AppStrings.ui_arg0_items_selected_eeeea2a7.format(arg0 = (selectedFiles.size).toString()), modifier = Modifier.padding(horizontal = 16.dp))
                    Spacer(Modifier.height(16.dp))
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(
                            items = selectedFiles,
                            key = { item -> item.fileOperationKey() },
                            contentType = { "selected-file" },
                        ) { file ->
                            val headline = file.name.ifEmpty { file.path }
                            val accessibilityDescription = remember(headline, file.path) {
                                if (file.name.isEmpty()) headline else "$headline, ${file.path}"
                            }
                            ListItem(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics {
                                        contentDescription = accessibilityDescription
                                    },
                                headlineContent = {
                                    Text(
                                        text = headline,
                                        modifier = Modifier.clearAndSetSemantics {},
                                    )
                                },
                                supportingContent = {
                                    Row(
                                        modifier = Modifier.clearAndSetSemantics {},
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        file.protocol.toIcon()

                                        if (file.name.isNotEmpty()) {
                                            Text(
                                                text = file.path,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                },
                                leadingContent = { FileIcon(file) },
                                trailingContent = {
                                    IconButton(
                                        onClick = { homeState.checkedFileSimpleInfo.remove(file) },
                                        modifier = Modifier.semantics {
                                            contentDescription = AppStrings.ui_remove
                                        },
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = null)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }


        HomeBottomBarContent(
            selectedFileCount = selectedFiles.size,
            isCheckedAll = isCheckedAll,
            isPasteCopyFile = isPasteCopyFile,
            isPasteMoveFile = isPasteMoveFile,
            canPasteIntoCurrent = canPasteIntoCurrent,
            hasMenuPermission = hasMenuPermission,
            canCreateInCurrentDesk = canWriteCurrentDesk,
            onToggleSelectAll = {
                if (isPasteCopyFile) homeState.cancelCopyFile()
                if (isPasteMoveFile) homeState.cancelMoveFile()
                homeState.clearCheckedFiles()
                if (!isCheckedAll) {
                    homeState.checkedFileSimpleInfo.addAll(files)
                }
            },
            onSelectedFilesClick = {
                if (showSelectedFilesSheet) {
                    scope.launch {
                        if (sheetState.isVisible) {
                            sheetState.hide()
                        }
                        showSelectedFilesSheet = false
                    }
                } else {
                    showSelectedFilesSheet = true
                }
            },
            onPasteClick = {
                scope.launch(Dispatchers.Default) {
                    if (isPasteCopyFile) {
                        val fileSimpleInfo = fileState.getFile(path).getOrNull() ?: return@launch
                        homeState.pasteCopyFile(fileSimpleInfo)
                    }
                    if (isPasteMoveFile) {
                        homeState.pasteMoveFile(path)
                    }
                }
            },
            onCancelClick = {
                if (isPasteCopyFile) homeState.cancelCopyFile()
                if (isPasteMoveFile) homeState.cancelMoveFile()
                homeState.clearCheckedFiles()
            },
            onCreateClick = { homeState.updateCreateFolder(true) },
            menuContent = {
                FileBottomAppMenu(
                    onRemove = { paths ->
                        val filesToDelete = paths.toList()
                        if (filesToDelete.isEmpty()) {
                            return@FileBottomAppMenu
                        }

                        scope.launch(Dispatchers.Default) {
                            when (snackbarHostState.showSnackbar(
                                message = AppStrings.ui_you_sure_you_want_delete_selected_files_folders,
                                actionLabel = AppStrings.ui_delete,
                                withDismissAction = true,
                                duration = SnackbarDuration.Short
                            )) {
                                SnackbarResult.Dismissed -> {}
                                SnackbarResult.ActionPerformed -> {
                                    for (item in filesToDelete) {
                                        fileState.deleteFile(
                                            Task(
                                                taskType = TaskType.Delete,
                                                status = StatusEnum.LOADING,
                                                values = mapOf("path" to item.path),
                                                protocol = item.protocol,
                                                protocolId = item.protocolId,
                                            ),
                                            item,
                                        )
                                    }
                                    homeState.clearCheckedFiles()
                                }
                            }
                        }

                    },
                    onInfo = { files ->
                        if (files.size == 1) {
                            homeState.updateFileInfo(files.first())
                            homeState.updateViewFile(true)
                        } else {
                            batchInfoFiles = files
                        }
                    }
                )
            },
        )

        if (batchInfoFiles.isNotEmpty()) {
            BatchFileInfoDialog(
                fileListUiState = FileListUiState(batchInfoFiles),
                selectionPath = path,
                onCancel = { batchInfoFiles = emptyList() }
            )
        }
    }
}

internal data class HomeBottomBarPreviewState(
    val selectedFiles: List<FileSimpleInfo>,
    val isCheckedAll: Boolean = false,
    val isPasteCopyFile: Boolean = false,
    val isPasteMoveFile: Boolean = false,
    val canPasteIntoCurrent: Boolean = false,
    val hasMenuPermission: Boolean = false,
    val canCreateInCurrentDesk: Boolean = false,
    val menuPermission: DiskMenuPermission = DiskMenuPermission(
        copy = true,
        move = true,
        delete = true,
        favorite = true,
        share = true,
        info = true,
    ),
)

@Composable
internal fun HomeBottomBarContent(
    selectedFileCount: Int,
    isCheckedAll: Boolean,
    isPasteCopyFile: Boolean,
    isPasteMoveFile: Boolean,
    canPasteIntoCurrent: Boolean,
    hasMenuPermission: Boolean,
    canCreateInCurrentDesk: Boolean,
    onToggleSelectAll: () -> Unit,
    onSelectedFilesClick: () -> Unit,
    onPasteClick: () -> Unit,
    onCancelClick: () -> Unit,
    onCreateClick: () -> Unit,
    modifier: Modifier = Modifier,
    menuContent: @Composable () -> Unit,
) {
    BottomAppBar(
        modifier = modifier,
        actions = {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .toggleable(
                            value = isCheckedAll,
                            onValueChange = { onToggleSelectAll() },
                            role = Role.Checkbox,
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(isCheckedAll, onCheckedChange = null)
                        Text(
                            text = selectedFileCount.toString(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Icon(
                            imageVector = Icons.Default.ExpandLess,
                            modifier = Modifier.clickable(
                                enabled = selectedFileCount > 0,
                                onClick = onSelectedFilesClick
                            ),
                            contentDescription = null
                        )
                    }
                }
            }

            if ((isPasteCopyFile || isPasteMoveFile) && canPasteIntoCurrent) {
                IconButton(onClick = onPasteClick) {
                    Icon(Icons.Filled.ContentPaste, null)
                }
            }

            IconButton(onClick = onCancelClick) {
                Icon(Icons.Filled.Close, null)
            }

            Spacer(Modifier.weight(1f))

            if (hasMenuPermission) {
                menuContent()
            }

            Spacer(Modifier.width(8.dp))
        },
        floatingActionButton = {
            if (!canCreateInCurrentDesk) return@BottomAppBar
            FloatingActionButton(
                onClick = onCreateClick,
                containerColor = BottomAppBarDefaults.bottomAppBarFabColor,
                elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation()
            ) {
                Icon(Icons.Filled.Add, null)
            }
        }
    )
}
