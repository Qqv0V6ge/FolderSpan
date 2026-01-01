@file:OptIn(
    kotlin.time.ExperimentalTime::class,
    ExperimentalMaterial3Api::class
)

package app.filemanager.ui.screen.file

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.Share
import app.filemanager.ui.components.*
import app.filemanager.ui.components.buttons.FileFilterButtonGroup
import app.filemanager.ui.screen.file.filter.FileFilterScreen
import app.filemanager.ui.state.file.FileFavoriteState
import app.filemanager.ui.state.file.FileFilterState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskType
import app.filemanager.utils.FileUtils
import app.filemanager.utils.VerificationUtils
import app.filemanager.utils.scrollToItemAfterFrame
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun FileScreen(snackbarHostState: SnackbarHostState) {
    val navigator = LocalNavigator.currentOrThrow

    val fileState = koinInject<FileState>()
    val path by fileState.path.collectAsState()
    val isLoading by fileState.isLoading.collectAsState()
    val exception by fileState.exception.collectAsState()
    val deskType by fileState.deskType.collectAsState()
    val fileInfo by fileState.fileInfo.collectAsState()
    val isRenameFile by fileState.isRenameFile.collectAsState()
    val isViewFile by fileState.isViewFile.collectAsState()

    val fileFilterState = koinInject<FileFilterState>()
    val updateKey by fileFilterState.updateKey.collectAsState()
    val isHideFile by fileFilterState.isHideFile.collectAsState()

    val fileFavoriteState = koinInject<FileFavoriteState>()
    val currentFavorites by fileFavoriteState.currentFavorites.collectAsState()

    val files = fileFilterState.filter(fileState.fileAndFolder, updateKey)
    val isSelectionMode = fileState.checkedFileSimpleInfo.isNotEmpty()
    val hasFloatingActionButton = !isSelectionMode && deskType !is Share

    val scope = rememberCoroutineScope()
    val lazyGridState = rememberLazyGridState()
    val pullToRefreshState = rememberPullToRefreshState()
    var isScrollRestored by remember(path) { mutableStateOf(false) }
    var autoShowHiddenApplied by remember { mutableStateOf(false) }
    var userOverrideHideFile by remember { mutableStateOf(false) }

    val hasEntries = fileState.fileAndFolder.isNotEmpty()
    val allEntriesHidden = hasEntries && fileState.fileAndFolder.all { it.isHidden }

    LaunchedEffect(path, files.size, isLoading) {
        if (isLoading || files.isEmpty()) return@LaunchedEffect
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

    LaunchedEffect(path, hasEntries, allEntriesHidden, isHideFile, userOverrideHideFile) {
        if (userOverrideHideFile) return@LaunchedEffect

        if (allEntriesHidden) {
            if (!isHideFile) {
                fileFilterState.updateHideFile(true)
                autoShowHiddenApplied = true
            }
        } else {
            if (autoShowHiddenApplied && isHideFile) {
                fileFilterState.updateHideFile(false)
            }
            autoShowHiddenApplied = false
        }

        if (!hasEntries) {
            autoShowHiddenApplied = false
        }
    }

    FileFilterButtons(
        fileAndFolder = fileState.fileAndFolder,
        onHideFileToggle = {
            userOverrideHideFile = true
            autoShowHiddenApplied = false
        }
    ) {
        navigator.push(FileFilterScreen())
    }

    PullToRefreshBox(
        state = pullToRefreshState,
        isRefreshing = isLoading,
        onRefresh = {
            scope.launch {
                fileState.updateFileAndFolder()
            }
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        GridList(
            isLoading = isLoading,
            exception = exception,
            state = lazyGridState,
            floatingActionButtonPadding = if (hasFloatingActionButton) GridListFabPadding else 0.dp
        ) {
            items(files, key = { it.path }) {
                val isSelected = fileState.checkedFileSimpleInfo.contains(it)
                FileCard(
                    file = it,
                    isSelected = isSelected,
                    isSelectionMode = isSelectionMode,
                    isFavorite = currentFavorites.contains(it.path),
                    onToggleSelect = {
                        if (fileState.checkedFileSimpleInfo.contains(it)) {
                            fileState.checkedFileSimpleInfo.remove(it)
                        } else {
                            fileState.checkedFileSimpleInfo.add(it)
                        }
                    },
                    onClick = {
                        if (fileState.checkedFileSimpleInfo.contains(it)) {
                            fileState.checkedFileSimpleInfo.remove(it)
                            return@FileCard
                        }
                        scope.launch(Dispatchers.Default) {
                            if (it.isDirectory) {
                                fileState.updatePath(it.path)
                            } else {
                                FileUtils.openFile(it.path)
                            }
                        }
                    },
                    onRemove = {
                        scope.launch(Dispatchers.Default) {
                            val showSnackbar = snackbarHostState.showSnackbar(
                                message = it.name,
                                actionLabel = "删除",
                                withDismissAction = true,
                                duration = SnackbarDuration.Short
                            )
                            when (showSnackbar) {
                                SnackbarResult.Dismissed -> {}
                                SnackbarResult.ActionPerformed -> {
                                    fileState.deleteFile(
                                        Task(
                                            taskType = TaskType.Delete,
                                            status = StatusEnum.LOADING,
                                            values = mapOf("path" to it.path)
                                        ),
                                        it
                                    )
                                }
                            }
                        }
                    }
                )
            }
        }
    }

    if (isRenameFile && fileInfo != null) {
        FileRenameDialog(fileInfo!!, {
            VerificationUtils.folder(it, fileState.fileAndFolder, listOf(fileInfo!!.name))
        }) {
            fileState.updateRenameFile(false)
            if (it.isEmpty()) {
                fileState.updateFileInfo(null)
                return@FileRenameDialog
            }
            scope.launch(Dispatchers.Default) {
                fileState.rename(path, fileInfo!!.name, it)
                    .onSuccess {
                        fileFilterState.updateFilerKey()
                        fileState.updateFileInfo(null)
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
            fileState.updateFileInfo(null)
            fileState.updateViewFile(false)
        }
    }

}


@Composable
fun FileFilterButtons(
    fileAndFolder: List<FileSimpleInfo>,
    onHideFileToggle: (Boolean) -> Unit = {},
    onToFilterScreen: () -> Unit
) {
    val fileFilterState = koinInject<FileFilterState>()
    val fileFilterSortType by fileFilterState.sortType.collectAsState()
    val searchText by fileFilterState.searchText.collectAsState()
    val isSearchActive by fileFilterState.isSearchText.collectAsState()

    var showSearchDialog by remember { mutableStateOf(false) }

    Row {
        Spacer(Modifier.width(4.dp))
        IconButton(onToFilterScreen) {
            Icon(Icons.Default.GridView, null, tint = MaterialTheme.colorScheme.primary)
        }

        FileFilterButtonGroup(
            fileAndFolder = fileAndFolder,
            filterFileTypes = fileFilterState.filterFileTypes,
            filterFileExtensions = fileFilterState.filterFileExtensions,
            isHide = fileFilterState.isHideFile.value,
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

            IconButton(
                onClick = {
                    val newValue = !isHideFile
                    fileFilterState.updateHideFile(newValue)
                    onHideFileToggle(newValue)
                }
            ) {
                Icon(
                    imageVector = if (isHideFile) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = if (isHideFile) "显示隐藏文件" else "隐藏文件",
                    tint = if (isHideFile) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconToggleButton(
                checked = isSearchActive && searchText.isNotEmpty(),
                onCheckedChange = { showSearchDialog = true }
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "搜索"
                )
            }

            SortButton(
                sortType = fileFilterSortType,
                onUpdateSort = fileFilterState::updateSortType
            )
        }
    }

    if (showSearchDialog) {
        SearchDialog(
            title = "搜索文件",
            query = searchText,
            onQueryChange = fileFilterState::updateSearchText,
            onConfirm = {
                val trimmed = searchText.trim()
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
                showSearchDialog = false
            },
            label = "输入搜索关键词",
            leadingIcon = null,
            onClear = { fileFilterState.updateSearchText("") }
        )
    }
}
