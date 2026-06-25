package app.filemanager.ui.screen.file.share

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileShareHistory
import app.filemanager.data.file.ShareHistoryDirection
import app.filemanager.data.file.ShareHistoryStore
import app.filemanager.ui.components.fileshare.FileShareHistoryDetailDialog
import app.filemanager.ui.components.fileshare.FileShareHistoryListItem
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class FileShareHistoryScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val historyStore = koinInject<ShareHistoryStore>()

        var histories by remember { mutableStateOf(emptyList<FileShareHistory>()) }
        var showDetailDialog by remember { mutableStateOf(false) }
        var selectedHistory by remember { mutableStateOf<FileShareHistory?>(null) }
        var showOutgoingOnly by remember { mutableStateOf(true) }
        var showIncomingOnly by remember { mutableStateOf(false) }
        var statusFilter by remember { mutableStateOf<FileShareStatus?>(null) }

        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        val statusOptions = mapOf(
            null to "全部",
            FileShareStatus.WAITING to "等待中",
            FileShareStatus.SENDING to "传输中",
            FileShareStatus.COMPLETED to "已完成",
            FileShareStatus.REJECTED to "已拒绝",
            FileShareStatus.ERROR to "错误"
        )

        suspend fun reloadHistories(): List<FileShareHistory> {
            val direction = when {
                showOutgoingOnly -> ShareHistoryDirection.OUTGOING
                showIncomingOnly -> ShareHistoryDirection.INCOMING
                else -> null
            }
            return kotlinx.coroutines.withContext(Dispatchers.Default) {
                historyStore.query(direction = direction, status = statusFilter)
            }
        }

        LaunchedEffect(showOutgoingOnly, showIncomingOnly, statusFilter) {
            histories = reloadHistories()
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("分享历史") },
                    navigationIcon = {
                        IconButton(navigator::pop) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            scope.launch(Dispatchers.Default) {
                                when (snackbarHostState.showSnackbar(
                                    message = "确认清空所有历史记录吗？",
                                    actionLabel = "清空"
                                )) {
                                    SnackbarResult.Dismissed -> {}
                                    SnackbarResult.ActionPerformed -> {
                                        historyStore.clear()
                                        histories = emptyList()
                                    }
                                }
                            }
                        }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "清空历史")
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SingleChoiceSegmentedButtonRow {
                        SegmentedButton(
                            selected = showOutgoingOnly,
                            onClick = {
                                showOutgoingOnly = true
                                showIncomingOnly = false
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) { Text("发送") }
                        SegmentedButton(
                            selected = showIncomingOnly,
                            onClick = {
                                showOutgoingOnly = false
                                showIncomingOnly = true
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) { Text("接收") }
                    }

                    Box(modifier = Modifier.wrapContentSize(Alignment.TopStart)) {
                        var showStatusMenu by remember { mutableStateOf(false) }
                        TextButton(
                            onClick = { showStatusMenu = true },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = if (statusFilter != null) MaterialTheme.colorScheme.primary else LocalContentColor.current
                            )
                        ) {
                            Text(statusOptions[statusFilter] ?: "全部")
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Default.Tune, contentDescription = "状态筛选")
                        }
                        DropdownMenu(
                            expanded = showStatusMenu,
                            onDismissRequest = { showStatusMenu = false }
                        ) {
                            statusOptions.forEach { (key, value) ->
                                DropdownMenuItem(
                                    text = { Text(value) },
                                    onClick = {
                                        statusFilter = key
                                        showStatusMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                GridList(
                    modifier = Modifier.fillMaxSize(),
                    errorState = if (histories.isEmpty()) {
                        GridListErrorState.EmptyData()
                    } else {
                        null
                    }
                ) {
                    items(
                        items = histories,
                        key = { history -> history.id }
                    ) { history ->
                        FileShareHistoryListItem(
                            history = history,
                            onDelete = {
                                scope.launch(Dispatchers.Default) {
                                    when (snackbarHostState.showSnackbar(
                                        message = "确认删除此记录吗？",
                                        actionLabel = "删除"
                                    )) {
                                    SnackbarResult.Dismissed -> {}
                                    SnackbarResult.ActionPerformed -> {
                                            historyStore.delete(history.id)
                                            histories = reloadHistories()
                                        }
                                    }
                                }
                            },
                            onClick = {
                                selectedHistory = history
                                showDetailDialog = true
                            }
                        )
                    }
                }
            }

            if (showDetailDialog && selectedHistory != null) {
                FileShareHistoryDetailDialog(
                    history = selectedHistory!!,
                    onDismiss = { showDetailDialog = false }
                )
            }
        }
    }
}
