package com.folderspan.ui.screen.file

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileFilterSort
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.data.main.share.Share
import com.folderspan.extensions.fileOperationKey
import com.folderspan.ui.components.buttons.FileFilterButtonGroup
import com.folderspan.ui.components.buttons.SortButton
import com.folderspan.ui.components.buttons.buildFileFilterButtonGroupUiState
import com.folderspan.ui.components.dialog.*
import com.folderspan.ui.components.file.FileCard
import com.folderspan.ui.components.file.FileCardMenu
import com.folderspan.ui.components.file.FileGridCard
import com.folderspan.ui.components.file.FileItemOperationStatus
import com.folderspan.ui.components.file.resolveFileCardMenuPermission
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.grid.GridListFabPadding
import com.folderspan.ui.components.grid.toGridListErrorState
import com.folderspan.ui.components.model.FileListUiState
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.state.file.FileFavoriteState
import com.folderspan.ui.state.file.FileFilterState
import com.folderspan.ui.state.file.FileRecentState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.*
import com.folderspan.ui.state.main.DrawerState
import com.folderspan.utils.VerificationUtils
import com.folderspan.utils.scrollToItemAfterFrame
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
        fileFilterState.bindPathPreferenceScope(deskType, path)
    }

    val fileFavoriteState = koinInject<FileFavoriteState>()
    val currentFavorites by fileFavoriteState.currentFavorites.collectAsState()

    val fileRecentState = koinInject<FileRecentState>()

    val currentEntries by remember(fileState) {
        derivedStateOf { fileState.fileAndFolder.toList() }
    }
    var cachedEntries by remember(path) { mutableStateOf<List<FileSimpleInfo>>(emptyList()) }
    LaunchedEffect(currentEntries, isLoading) {
        if (!isLoading) {
            cachedEntries = currentEntries
        }
    }
    val displayEntries = if (isLoading && cachedEntries.isNotEmpty()) cachedEntries else currentEntries
    LaunchedEffect(displayEntries) {
        fileFilterState.updateCurrentDirectoryFiles(displayEntries)
    }
    val files = remember(displayEntries, updateKey) {
        fileFilterState.filter(displayEntries, updateKey)
    }
    val selectedFiles by remember(homeState) {
        derivedStateOf { homeState.checkedFileSimpleInfo.toList() }
    }
    val selectedFileSet = remember(selectedFiles) { selectedFiles.toSet() }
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
    var menuTargetKey by remember(path) { mutableStateOf<String?>(null) }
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
    LaunchedEffect(path, lazyGridState, canTrackScroll, fileState) {
        if (!canTrackScroll) return@LaunchedEffect
        var hasObservedScrolling = false
        snapshotFlow { lazyGridState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { isScrolling ->
                if (isScrolling) {
                    hasObservedScrolling = true
                    menuTargetKey = null
                } else if (hasObservedScrolling) {
                    fileState.updateScrollPosition(
                        path = path,
                        index = lazyGridState.firstVisibleItemIndex,
                        offset = lazyGridState.firstVisibleItemScrollOffset,
                    )
                }
            }
    }

    DisposableEffect(path, lazyGridState, canTrackScroll, fileState) {
        onDispose {
            if (canTrackScroll && fileState.path.value == path) {
                fileState.updateScrollPosition(
                    path = path,
                    index = lazyGridState.firstVisibleItemIndex,
                    offset = lazyGridState.firstVisibleItemScrollOffset,
                )
            }
        }
    }

    LaunchedEffect(files, menuTargetKey) {
        val targetKey = menuTargetKey ?: return@LaunchedEffect
        if (files.none { item -> item.fileOperationKey() == targetKey }) {
            menuTargetKey = null
        }
    }

    LaunchedEffect(isFileGridView) {
        menuTargetKey = null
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
        onHideFileToggle = {
            userOverrideHideFile = true
            autoShowHiddenApplied = false
        }
    )

    val navigator = LocalAppNavigator.current
    val baseMenuPermission = deskType.menuPermission ?: DiskMenuPermission()
    val selectionDisallowsPaste = remember(selectedFiles) {
        selectedFiles.size > 1 || selectedFiles.any { item -> item.isDirectory }
    }

    GridList(
        isLoading = isLoading && cachedEntries.isEmpty(),
        errorState = exception?.toGridListErrorState(),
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
            val menuPermission = resolveFileCardMenuPermission(
                basePermission = baseMenuPermission,
                file = item,
                isFileChecked = item in selectedFileSet,
                currentSelectionDisallowsPaste = selectionDisallowsPaste,
                isPasteCopyFile = isPasteCopyFile,
                isPasteMoveFile = isPasteMoveFile,
                hasNavigator = navigator != null,
            )
            val onMenuRequest: (() -> Unit)? = if (menuPermission.hasAnyPermission()) {
                { menuTargetKey = itemOperationKey }
            } else {
                null
            }
            val isMenuTarget = menuTargetKey == itemOperationKey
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
            val anchoredMenuContent: @Composable (() -> Unit)? = if (isMenuTarget) {
                {
                    FileCardMenu(
                        file = item,
                        onRemove = onRemove,
                        showTrigger = false,
                        expanded = true,
                        onExpandedChange = { expanded ->
                            if (!expanded && menuTargetKey == itemOperationKey) {
                                menuTargetKey = null
                            }
                        },
                        actionScope = scope,
                    )
                }
            } else {
                null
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
                    onToggleSelect = toggleSelection,
                    onClick = onClick,
                    onRemove = onRemove,
                    fileFilterState = fileFilterState,
                    manageMenuExternally = true,
                    onMenuRequest = onMenuRequest,
                    menuContent = anchoredMenuContent,
                )
            } else {
                FileCard(
                    file = item,
                    isSelected = isSelected,
                    isSelectionMode = isSelectionMode,
                    isFavorite = currentFavorites.contains(item.path),
                    operationStatus = operationStatus,
                    modifier = Modifier,
                    onToggleSelect = toggleSelection,
                    onClick = onClick,
                    onRemove = onRemove,
                    fileFilterState = fileFilterState,
                    manageMenuExternally = true,
                    onMenuRequest = onMenuRequest,
                    menuContent = anchoredMenuContent,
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
    onHideFileToggle: (Boolean) -> Unit = {}
) {
    val fileFilterState = koinInject<FileFilterState>()
    val fileFilterSortType by fileFilterState.sortType.collectAsState()
    val isHideFile by fileFilterState.isHideFile.collectAsState()
    val searchText by fileFilterState.searchText.collectAsState()
    val isSearchActive by fileFilterState.isSearchText.collectAsState()
    val ignoreFileMenuItems by fileFilterState.ignoreFileMenuItems.collectAsState()

    var showSearchDialog by remember { mutableStateOf(false) }
    var searchDraft by remember { mutableStateOf("") }
    val fileAndFolder = fileListUiState.files
    val filterFileTypes = fileFilterState.filterFileTypes.toList()
    val selectedFilterTypes = fileFilterState.filterFileExtensions.toList()
    val fileFilterButtonGroupUiState = remember(
        fileAndFolder,
        filterFileTypes,
        selectedFilterTypes,
        isHideFile,
    ) {
        buildFileFilterButtonGroupUiState(
            fileAndFolder = fileAndFolder,
            filterFileTypes = filterFileTypes,
            filterFileExtensions = selectedFilterTypes,
            isHide = isHideFile,
        )
    }

    Row {
        FileFilterButtonGroup(
            uiState = fileFilterButtonGroupUiState,
            onCheckedFileFilterTypeChange = { isSelected, fileFilterType ->
                val changed = if (isSelected) {
                    fileFilterState.filterFileExtensions.remove(fileFilterType)
                } else if (fileFilterType !in fileFilterState.filterFileExtensions) {
                    fileFilterState.filterFileExtensions.add(fileFilterType)
                } else {
                    false
                }
                if (changed) {
                    fileFilterState.updateFilerKey()
                }
            },
            modifier = Modifier.weight(1f)
        )

        Row(Modifier.padding(end = 6.dp)) {
            val isSearchChecked = isSearchActive && searchText.isNotEmpty()
            val isSortButtonActive = isFileSortButtonActive(
                sortType = fileFilterSortType,
                isHideFile = isHideFile,
                hasActiveIgnoreFile = ignoreFileMenuItems.any { item -> item.enabled },
            )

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
                    fileFilterState.updateSortType(nextSort)
                },
                isFilled = isSortButtonActive,
                isHideFile = isHideFile,
                onHideFileChange = { newValue ->
                    fileFilterState.updateHideFile(newValue)
                    onHideFileToggle(newValue)
                },
                ignoreFileMenuItems = ignoreFileMenuItems,
                onIgnoreFileToggle = { fileName ->
                    fileFilterState.toggleIgnoreFile(fileName)
                },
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

internal fun isFileSortButtonActive(
    sortType: FileFilterSort,
    isHideFile: Boolean,
    hasActiveIgnoreFile: Boolean,
): Boolean {
    return sortType != FileFilterSort.NameAsc || isHideFile || hasActiveIgnoreFile
}
