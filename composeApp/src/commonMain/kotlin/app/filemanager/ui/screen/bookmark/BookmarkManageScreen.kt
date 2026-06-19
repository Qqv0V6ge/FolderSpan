package app.filemanager.ui.screen.bookmark

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.ui.components.bookmark.BookmarkListItem
import app.filemanager.ui.components.dialog.BookmarkBatchDeleteDialog
import app.filemanager.ui.components.dialog.BookmarkEditorDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.*
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

class BookmarkManageScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow

        val bookmarkState = koinInject<FileBookmarkState>()
        val fileState = koinInject<FileState>()
        val deskType by fileState.deskType.collectAsState(initial = Local())

        val currentPath by fileState.path.collectAsState()

        LaunchedEffect(Unit) {
            bookmarkState.load()
        }

        var showAddDialog by rememberSaveable { mutableStateOf(false) }
        var editing by remember { mutableStateOf<DrawerBookmark?>(null) }
        var searchText by rememberSaveable { mutableStateOf("") }
        var searchDraft by rememberSaveable { mutableStateOf("") }
        var selectedType by rememberSaveable { mutableStateOf<DrawerBookmarkType?>(null) }
        var showFilters by rememberSaveable { mutableStateOf(false) }
        var showBatchDeleteDialog by remember { mutableStateOf(false) }
        val selectedIds = remember { mutableStateListOf<Long>() }

        fun toggleSelection(id: Long) {
            if (id in selectedIds) {
                selectedIds.remove(id)
            } else {
                selectedIds.add(id)
            }
        }

        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        // 直接使用数据库中的 FileBookmark 数据
        val bookmarkItems = bookmarkState.bookmarks
        val bookmarkIds by remember {
            derivedStateOf { bookmarkItems.map { item -> item.id } }
        }
        LaunchedEffect(bookmarkIds) {
            val existingIds = bookmarkIds.toSet()
            selectedIds.retainAll(existingIds)
        }
        val filteredItems by remember {
            derivedStateOf {
                val query = searchText.trim()
                bookmarkItems
                    .sortedBy { item -> item.sort }
                    .filter { bookmark ->
                        val matchesType = selectedType?.let { item -> bookmark.type == item } ?: true
                        val matchesQuery = if (query.isEmpty()) {
                            true
                        } else {
                            bookmark.name.contains(query, ignoreCase = true) ||
                                    bookmark.path.contains(query, ignoreCase = true)
                        }
                        matchesType && matchesQuery
                    }
            }
        }

        val isSelectionMode = selectedIds.isNotEmpty()

        val typeOptions = remember { listOf<DrawerBookmarkType?>(null) + DrawerBookmarkType.entries }

        var isSortMode by remember { mutableStateOf(false) }

        val lazyGridState = rememberLazyGridState()

        val reorderableLazyListState = rememberReorderableLazyGridState(lazyGridState) { from, to ->
            val drawerBookmarks = bookmarkItems.toMutableList().apply {
                add(to.index, removeAt(from.index))
            }
            bookmarkItems.clear()
            bookmarkItems.addAll(drawerBookmarks)
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when {
                                isSelectionMode -> "已选择 ${selectedIds.size} 项"
                                isSortMode -> "拖动排序"
                                deskType is Device -> "${(deskType as Device).name} - 书签管理"
                                else -> "书签管理"
                            },
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            when {
                                isSelectionMode -> selectedIds.clear()
                                isSortMode -> {
                                    // 取消排序，重新加载数据
                                    scope.launch(Dispatchers.Default) {
                                        bookmarkState.load()
                                    }
                                    isSortMode = false
                                }

                                else -> navigator.pop()
                            }
                        }) {
                            Icon(
                                imageVector = when {
                                    isSelectionMode -> Icons.Default.Close
                                    isSortMode -> Icons.Default.Close
                                    else -> Icons.AutoMirrored.Filled.ArrowBack
                                },
                                contentDescription = null
                            )
                        }
                    },
                    actions = {
                        if (isSortMode) {
                            IconButton({
                                // 保存排序
                                scope.launch(Dispatchers.Default) {
                                    bookmarkState.updateSort(bookmarkItems.toList())
                                        .onSuccess {
                                            bookmarkState.load()
                                        }
                                        .onFailure { error ->
                                            withContext(Dispatchers.Main) {
                                                snackbarHostState.showSnackbar(
                                                    message = error.message ?: "保存排序失败"
                                                )
                                            }
                                        }
                                }
                                isSortMode = false
                            }) {
                                Icon(Icons.Default.Check, contentDescription = "完成排序")
                            }
                        }
                        if (!isSortMode) {
                            IconButton({
                                isSortMode = true
                            }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "排序")
                            }
                        }
                        if (isSelectionMode) {
                            IconButton(onClick = { showBatchDeleteDialog = true }) {
                                Icon(Icons.Default.Delete, contentDescription = "批量删除书签")
                            }
                        } else if (!isSortMode) {
                            IconButton(onClick = {
                                searchDraft = searchText
                                showFilters = true
                            }) {
                                Icon(Icons.Default.Search, contentDescription = "筛选书签")
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                if (!isSelectionMode && !isSortMode) {
                    ExtendedFloatingActionButton(
                        onClick = { showAddDialog = true },
                        icon = { Icon(Icons.Default.Add, contentDescription = "新增书签") },
                        text = { Text("新增") }
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                state = lazyGridState,
                errorState = if (filteredItems.isEmpty()) {
                    GridListErrorState.EmptyData()
                } else {
                    null
                },
                floatingActionButtonPadding = if (isSelectionMode || isSortMode) 0.dp else GridListFabPadding
            ) {
                items(
                    items = if (isSortMode) bookmarkItems else filteredItems,
                    key = { item -> item.id },
                ) { bookmark ->
                    ReorderableItem(reorderableLazyListState, key = bookmark.id) {
                        BookmarkListItem(
                            bookmark = bookmark,
                            isSelected = bookmark.id in selectedIds,
                            isSelectionMode = isSelectionMode,
                            onToggleSelect = { toggleSelection(bookmark.id) },
                            onClick = {
                                if (isSortMode) {
                                    return@BookmarkListItem
                                }
                                if (isSelectionMode) {
                                    toggleSelection(bookmark.id)
                                } else {
                                    scope.launch(Dispatchers.Default) {
                                        fileState.updatePath(bookmark.path)
                                    }
                                    navigator.pop()
                                }
                            },
                            trailingContent = {
                                if (isSortMode) {
                                    IconButton(
                                        {},
                                        modifier = Modifier.draggableHandle(),
                                    ) {
                                        Icon(Icons.Rounded.DragHandle, contentDescription = "Reorder")
                                    }
                                    return@BookmarkListItem
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = {
                                        editing = bookmark
                                    }) {
                                        Icon(Icons.Default.Edit, contentDescription = "编辑书签")
                                    }
                                    IconButton(onClick = {
                                        scope.launch(Dispatchers.Default) {
                                            val result = snackbarHostState.showSnackbar(
                                                message = "确认要删除书签\"${bookmark.name}\"吗？",
                                                actionLabel = "删除",
                                                withDismissAction = true,
                                                duration = SnackbarDuration.Short
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                bookmarkState.delete(bookmark.id)
                                                    .onFailure { error ->
                                                        scope.launch(Dispatchers.Default) {
                                                            snackbarHostState.showSnackbar(
                                                                message = error.message ?: "删除失败"
                                                            )
                                                        }
                                                    }
                                                    .onSuccess {
                                                        scope.launch(Dispatchers.Default) {
                                                            bookmarkState.load()
                                                        }
                                                    }
                                            }
                                        }
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除书签")
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        if (showFilters) {
            ModalBottomSheet(
                onDismissRequest = { showFilters = false },
                sheetState = sheetState
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    TextField(
                        value = searchDraft,
                        onValueChange = { item -> searchDraft = item },
                        label = { Text("搜索书签") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        typeOptions.forEachIndexed { index, type ->
                            val label = type?.displayName() ?: "全部"
                            SegmentedButton(
                                selected = selectedType == type,
                                onClick = { selectedType = type },
                                shape = SegmentedButtonDefaults.itemShape(index, typeOptions.size),
                                label = { Text(label) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                searchText = ""
                                searchDraft = ""
                                selectedType = null
                                selectedIds.clear()
                            },
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Text("重置")
                        }
                        TextButton(onClick = {
                            searchText = searchDraft.trim()
                            showFilters = false
                        }) {
                            Text("搜索")
                        }
                    }
                }
            }
        }

        if (showAddDialog) {
            BookmarkEditorDialog(
                deskType = deskType,
                title = "新增书签",
                confirmText = "保存",
                initialPath = currentPath,
                onDismiss = { showAddDialog = false },
                onConfirm = { name, path, type ->
                    scope.launch(Dispatchers.Default) {
                        bookmarkState.add(name, type, path)
                            .onFailure { error ->
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = error.message ?: "新增失败",
                                    )
                                }
                            }
                            .onSuccess {
                                scope.launch(Dispatchers.Default) {
                                    bookmarkState.load()
                                }
                            }
                    }
                    showAddDialog = false
                }
            )
        }

        editing?.let { bookmark ->
            BookmarkEditorDialog(
                deskType = deskType,
                title = "编辑书签",
                confirmText = "更新",
                initialName = bookmark.name,
                initialPath = bookmark.path,
                initialType = bookmark.type,
                onDismiss = { editing = null },
                onConfirm = { name, path, type ->
                    scope.launch(Dispatchers.Default) {
                        bookmarkState.update(bookmark.id, name, type, path, bookmark.icon)
                            .onFailure { error ->
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = error.message ?: "更新失败",
                                    )
                                }
                            }
                            .onSuccess {
                                scope.launch(Dispatchers.Default) {
                                    bookmarkState.load()
                                }
                            }
                    }
                    editing = null
                }
            )
        }

        if (showBatchDeleteDialog) {
            BookmarkBatchDeleteDialog(
                selectedCount = selectedIds.size,
                onConfirm = {
                    showBatchDeleteDialog = false
                    val idsToDelete = selectedIds.toList()
                    scope.launch(Dispatchers.Default) {
                        var failure: Throwable? = null
                        idsToDelete.forEach { id ->
                            val result = bookmarkState.delete(id)
                            if (result.isFailure && failure == null) {
                                failure = result.exceptionOrNull()
                            }
                        }
                        bookmarkState.load()
                        if (failure == null) {
                            selectedIds.clear()
                            withContext(Dispatchers.Main) {
                                snackbarHostState.showSnackbar("已删除 ${idsToDelete.size} 个书签")
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                snackbarHostState.showSnackbar(failure.message ?: "删除失败")
                            }
                        }
                    }
                },
                onDismiss = { showBatchDeleteDialog = false }
            )
        }

    }
}
