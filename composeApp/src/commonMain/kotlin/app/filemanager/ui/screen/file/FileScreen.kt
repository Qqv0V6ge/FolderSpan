package app.filemanager.ui.screen.file

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.share.Share
import app.filemanager.extensions.fileOperationKey
import app.filemanager.ui.components.buttons.FileFilterButtonGroup
import app.filemanager.ui.components.buttons.SortButton
import app.filemanager.ui.components.buttons.buildFileFilterButtonGroupUiState
import app.filemanager.ui.components.dialog.*
import app.filemanager.ui.components.file.FileCard
import app.filemanager.ui.components.file.FileGridCard
import app.filemanager.ui.components.file.FileItemOperationStatus
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.grid.toGridListErrorState
import app.filemanager.ui.components.model.FileListUiState
import app.filemanager.ui.state.file.FileFavoriteState
import app.filemanager.ui.state.file.FileFilterState
import app.filemanager.ui.state.file.FileRecentState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.*
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.utils.VerificationUtils
import app.filemanager.utils.scrollToItemAfterFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun FileScreen(snackbarHostState: SnackbarHostState) {
    val fileState = koinInject<FileState>()
    val homeState = koinInject<HomeState>()
    val taskState = koinInject<TaskState>()
    val drawerState = koinInject<DrawerState>()
    val path by fileState.path.collectAsState()
    val autoHighlightPaths by homeState.autoHighlightPaths.collectAsState()
    val isLoading by fileState.isLoading.collectAsState()
    val exception by fileState.exception.collectAsState()
    val deskType by fileState.deskType.collectAsState()
    val fileInfo by homeState.fileInfo.collectAsState()
    val isPasteCopyFile by homeState.isPasteCopyFile.collectAsState()
    val isPasteMoveFile by homeState.isPasteMoveFile.collectAsState()
    val isRenameFile by homeState.isRenameFile.collectAsState()
    val isViewFile by homeState.isViewFile.collectAsState()
    val isRemoteOpenConfirmDialog by homeState.isRemoteOpenConfirmDialog.collectAsState()
    val remoteOpenFile by homeState.remoteOpenFile.collectAsState()
    val isDeviceDropUploadDialog by homeState.isDeviceDropUploadDialog.collectAsState()
    val deviceDropUploadRequest by homeState.deviceDropUploadRequest.collectAsState()
    val isFileGridView by drawerState.isFileGridView.collectAsState()

    val fileFilterState = koinInject<FileFilterState>()
    val updateKey by fileFilterState.updateKey.collectAsState()
    val isHideFile by fileFilterState.isHideFile.collectAsState()
    LaunchedEffect(deskType, path) {
        fileFilterState.bindSortScope(deskType, path)
    }

    val fileFavoriteState = koinInject<FileFavoriteState>()
    val currentFavorites by fileFavoriteState.currentFavorites.collectAsState()

    val fileRecentState = koinInject<FileRecentState>()

    val currentEntries = fileState.fileAndFolder.toList()
    var cachedEntries by remember(path) { mutableStateOf<List<FileSimpleInfo>>(emptyList()) }
    LaunchedEffect(currentEntries, isLoading) {
        if (!isLoading) {
            cachedEntries = currentEntries
        }
    }
    val displayEntries = if (isLoading && cachedEntries.isNotEmpty()) cachedEntries else currentEntries
    val files = fileFilterState.filter(displayEntries, updateKey)
    val selectedFiles = homeState.checkedFileSimpleInfo.toList()
    val selectedOperationKeys = remember(selectedFiles) {
        selectedFiles.map { item -> item.fileOperationKey() }.toSet()
    }
    val isSelectionMode = selectedFiles.isNotEmpty()
    val hasFloatingActionButton = !isSelectionMode && deskType !is Share
    val deletingOperationKeys = remember(taskState.revision, taskState.tasks.size) {
        taskState.tasks
            .filter { task -> task.taskType == TaskType.Delete && task.status == StatusEnum.LOADING }
            .mapNotNull { task -> task.fileOperationKey() }
            .toSet()
    }

    val scope = rememberCoroutineScope()
    val lazyGridState = rememberLazyGridState()
    var isScrollRestored by remember(path) { mutableStateOf(false) }
    var autoShowHiddenApplied by remember { mutableStateOf(false) }
    var userOverrideHideFile by remember { mutableStateOf(false) }

    val hasEntries = displayEntries.isNotEmpty()
    val allEntriesHidden = hasEntries && displayEntries.all { item -> item.isHidden }

    LaunchedEffect(path, files.size, isLoading, autoHighlightPaths, homeState.checkedFileSimpleInfo.size) {
        if (isLoading || files.isEmpty()) return@LaunchedEffect
        val highlightIndex = if (autoHighlightPaths.isNotEmpty()) {
            files.indexOfFirst { item -> item.path in autoHighlightPaths }
        } else {
            -1
        }
        if (highlightIndex >= 0) {
            lazyGridState.scrollToItemAfterFrame(highlightIndex, 0)
            isScrollRestored = true
            return@LaunchedEffect
        }
        val position = fileState.getScrollPosition(path)
        val targetIndex = position?.index?.coerceIn(0, files.lastIndex) ?: 0
        val targetOffset = position?.offset?.coerceAtLeast(0) ?: 0
        lazyGridState.scrollToItemAfterFrame(targetIndex, targetOffset)
        isScrollRestored = true
    }

    val canTrackScroll = isScrollRestored && !isLoading && files.isNotEmpty()
    LaunchedEffect(path, lazyGridState, canTrackScroll) {
        if (!canTrackScroll) return@LaunchedEffect
        snapshotFlow {
            lazyGridState.firstVisibleItemIndex to lazyGridState.firstVisibleItemScrollOffset
        }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                fileState.updateScrollPosition(path, index, offset)
            }
    }

    LaunchedEffect(currentEntries, isLoading, autoHighlightPaths) {
        if (isLoading || autoHighlightPaths.isEmpty()) return@LaunchedEffect
        homeState.syncAutoHighlightSelection(currentEntries)
    }

    LaunchedEffect(path, hasEntries, allEntriesHidden, isHideFile, userOverrideHideFile) {
        if (userOverrideHideFile) return@LaunchedEffect

        if (allEntriesHidden) {
            if (!isHideFile) {
                fileFilterState.updateHideFile(true, persist = false)
                autoShowHiddenApplied = true
            }
        } else {
            if (autoShowHiddenApplied && isHideFile) {
                fileFilterState.updateHideFile(false, persist = false)
            }
            autoShowHiddenApplied = false
        }

        if (!hasEntries) {
            autoShowHiddenApplied = false
        }
    }

    FileFilterButtons(
        fileListUiState = FileListUiState(displayEntries),
        sortFilledResetKey = path,
        onHideFileToggle = {
            userOverrideHideFile = true
            autoShowHiddenApplied = false
        }
    )

    GridList(
        isLoading = isLoading && cachedEntries.isEmpty(),
        errorState = exception?.let { throwable -> throwable.toGridListErrorState() },
        modifier = Modifier.fillMaxWidth(),
        state = lazyGridState,
        adaptiveMinCellSize = if (isFileGridView) 108.dp else null,
        verticalSpacing = 0.dp,
        horizontalSpacing = 0.dp,
        floatingActionButtonPadding = if (hasFloatingActionButton) GridListFabPadding else 0.dp
    ) {
        items(files, key = { item -> item.fileOperationKey() }) { item ->
            val itemOperationKey = item.fileOperationKey()
            val isSelected = itemOperationKey in selectedOperationKeys
            val operationStatus = when {
                itemOperationKey in deletingOperationKeys -> FileItemOperationStatus.Delete
                isSelected && isPasteCopyFile -> FileItemOperationStatus.Copy
                isSelected && isPasteMoveFile -> FileItemOperationStatus.Move
                else -> null
            }
            val toggleSelection = {
                homeState.clearAutoHighlightIfNeeded()
                val selectedIndex = homeState.checkedFileSimpleInfo.indexOfFirst { selectedItem ->
                    selectedItem.fileOperationKey() == itemOperationKey
                }
                if (selectedIndex >= 0) {
                    homeState.checkedFileSimpleInfo.removeAt(selectedIndex)
                } else {
                    homeState.checkedFileSimpleInfo.add(item)
                }
                Unit
            }
            val onToggleSelect = toggleSelection
            val onClick = {
                if (isSelectionMode && !item.isDirectory) {
                    toggleSelection()
                } else {
                    scope.launch(Dispatchers.Default) {
                        fileRecentState.record(item)
                        if (item.isDirectory) {
                            fileState.updatePath(item.path)
                        } else {
                            homeState.openFile(item)
                        }
                    }
                }
                Unit
            }
            val onRemove = {
                scope.launch(Dispatchers.Default) {
                    val showSnackbar = snackbarHostState.showSnackbar(
                        message = item.name,
                        actionLabel = "删除",
                        withDismissAction = true,
                        duration = SnackbarDuration.Short
                    )
                    when (showSnackbar) {
                        SnackbarResult.Dismissed -> {}
                        SnackbarResult.ActionPerformed -> {
                            homeState.clearCheckedFiles()
                            fileState.deleteFile(
                                Task(
                                    taskType = TaskType.Delete,
                                    status = StatusEnum.LOADING,
                                    values = mapOf("path" to item.path),
                                    protocol = item.protocol,
                                    protocolId = item.protocolId,
                                ),
                                item
                            )
                        }
                    }
                }
                Unit
            }

            if (isFileGridView) {
                FileGridCard(
                    file = item,
                    isSelected = isSelected,
                    isSelectionMode = isSelectionMode,
                    operationStatus = operationStatus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.95f),
                    onToggleSelect = onToggleSelect,
                    onClick = onClick,
                    onRemove = onRemove
                )
            } else {
                FileCard(
                    file = item,
                    isSelected = isSelected,
                    isSelectionMode = isSelectionMode,
                    isFavorite = currentFavorites.contains(item.path),
                    operationStatus = operationStatus,
                    modifier = Modifier,
                    onToggleSelect = onToggleSelect,
                    onClick = onClick,
                    onRemove = onRemove
                )
            }
        }
    }

    if (isRenameFile && fileInfo != null) {
        FileRenameDialog(fileInfo!!, { item ->
            VerificationUtils.folder(item, fileState.fileAndFolder, listOf(fileInfo!!.name))
        }) { item ->
            homeState.updateRenameFile(false)
            if (item.isEmpty()) {
                homeState.updateFileInfo(null)
                return@FileRenameDialog
            }
            scope.launch(Dispatchers.Default) {
                fileState.rename(path, fileInfo!!.name, item)
                    .onSuccess {
                        fileFilterState.updateFilerKey()
                        homeState.updateFileInfo(null)
                    }
                    .onFailure { throwable ->
                        snackbarHostState.showSnackbar(
                            message = throwable.message ?: "创建失败",
                            withDismissAction = true,
                            duration = SnackbarDuration.Short
                        )
                    }
            }
        }
    }
    if (isViewFile && fileInfo != null) {
        FileInfoDialog(fileInfo!!) {
            homeState.updateFileInfo(null)
            homeState.updateViewFile(false)
        }
    }

    if (isRemoteOpenConfirmDialog && remoteOpenFile != null) {
        RemoteOpenConfirmDialog(
            onConfirm = { dontShowAgain -> homeState.confirmRemoteOpen(dontShowAgain, true) },
            onCancel = { dontShowAgain -> homeState.confirmRemoteOpen(dontShowAgain, false) }
        )
    }

    if (isDeviceDropUploadDialog && deviceDropUploadRequest != null) {
        DeviceDropUploadConfirmDialog(
            fileCount = deviceDropUploadRequest!!.sourcePaths.size,
            targetPath = deviceDropUploadRequest!!.targetPath,
            onConfirm = { homeState.confirmDeviceDropUpload(true) },
            onCancel = { homeState.confirmDeviceDropUpload(false) }
        )
    }

}


@Composable
fun FileFilterButtons(
    fileListUiState: FileListUiState,
    sortFilledResetKey: String = "",
    onHideFileToggle: (Boolean) -> Unit = {}
) {
    val fileFilterState = koinInject<FileFilterState>()
    val fileFilterSortType by fileFilterState.sortType.collectAsState()
    val searchText by fileFilterState.searchText.collectAsState()
    val isSearchActive by fileFilterState.isSearchText.collectAsState()

    var showSearchDialog by remember { mutableStateOf(false) }
    var searchDraft by remember { mutableStateOf("") }
    var isSortModified by remember(sortFilledResetKey) { mutableStateOf(false) }
    val fileAndFolder = fileListUiState.files
    val fileFilterButtonGroupUiState = remember(
        fileAndFolder,
        fileFilterState.filterFileTypes,
        fileFilterState.filterFileExtensions,
        fileFilterState.isHideFile.value,
    ) {
        buildFileFilterButtonGroupUiState(
            fileAndFolder = fileAndFolder,
            filterFileTypes = fileFilterState.filterFileTypes,
            filterFileExtensions = fileFilterState.filterFileExtensions,
            isHide = fileFilterState.isHideFile.value,
        )
    }

    Row {
        FileFilterButtonGroup(
            uiState = fileFilterButtonGroupUiState,
            onCheckedFileFilterTypeChange = { isSelected, fileFilterType ->
                if (isSelected) {
                    fileFilterState.filterFileExtensions.remove(fileFilterType)
                } else {
                    fileFilterState.filterFileExtensions.add(fileFilterType)
                }
                fileFilterState.updateFilerKey()
            },
            modifier = Modifier.weight(1f)
        )

        Row(Modifier.padding(end = 6.dp)) {
            val isHideFile by fileFilterState.isHideFile.collectAsState()
            val isSearchChecked = isSearchActive && searchText.isNotEmpty()

            if (isHideFile) {
                FilledIconButton(
                    onClick = {
                        val newValue = !isHideFile
                        fileFilterState.updateHideFile(newValue)
                        onHideFileToggle(newValue)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = "显示隐藏文件"
                    )
                }
            } else {
                IconButton(
                    onClick = {
                        val newValue = !isHideFile
                        fileFilterState.updateHideFile(newValue)
                        onHideFileToggle(newValue)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = "隐藏文件"
                    )
                }
            }

            if (isSearchChecked) {
                FilledIconButton(onClick = {
                    searchDraft = searchText
                    showSearchDialog = true
                }) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "搜索"
                    )
                }
            } else {
                IconButton(onClick = {
                    searchDraft = searchText
                    showSearchDialog = true
                }) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "搜索"
                    )
                }
            }

            SortButton(
                sortType = fileFilterSortType,
                onUpdateSort = { nextSort ->
                    if (nextSort != fileFilterSortType) {
                        isSortModified = true
                    }
                    fileFilterState.updateSortType(nextSort)
                },
                isFilled = isSortModified
            )
        }
    }

    if (showSearchDialog) {
        SearchDialog(
            title = "搜索文件",
            query = searchDraft,
            onQueryChange = { item -> searchDraft = item },
            onConfirm = {
                val trimmed = searchDraft.trim()
                fileFilterState.updateSearchText(trimmed)
                fileFilterState.updateSearch(trimmed.isNotEmpty())
                showSearchDialog = false
            },
            onDismissRequest = { showSearchDialog = false },
            confirmText = "搜索",
            dismissText = "重置",
            onDismissButtonClick = {
                fileFilterState.updateSearchText("")
                fileFilterState.updateSearch(false)
                searchDraft = ""
                showSearchDialog = false
            },
            label = "输入搜索关键词",
            leadingIcon = null,
            onClear = { searchDraft = "" }
        )
    }
}
