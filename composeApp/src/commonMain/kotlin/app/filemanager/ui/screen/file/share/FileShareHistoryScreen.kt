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
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.EmptyDataException
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.fileshare.FileShareHistoryDetailDialog
import app.filemanager.ui.components.fileshare.FileShareHistoryListItem
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class FileShareHistoryScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val database = koinInject<FileManagerDatabase>()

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

        LaunchedEffect(showOutgoingOnly, showIncomingOnly, statusFilter) {
            histories = when {
                showOutgoingOnly && statusFilter != null ->
                    database.shareHistoryQueries.selectOutgoingByStatus(
                        status = statusFilter!!,
                        FileShareHistory::mapper
                    ).executeAsListAwait()

                showIncomingOnly && statusFilter != null ->
                    database.shareHistoryQueries.selectIncomingByStatus(
                        status = statusFilter!!,
                        FileShareHistory::mapper
                    ).executeAsListAwait()

                showOutgoingOnly ->
                    database.shareHistoryQueries.selectOutgoing(FileShareHistory::mapper).executeAsListAwait()

                showIncomingOnly ->
                    database.shareHistoryQueries.selectIncoming(FileShareHistory::mapper).executeAsListAwait()

                statusFilter != null ->
                    database.shareHistoryQueries.selectByStatus(status = statusFilter!!, FileShareHistory::mapper)
                        .executeAsListAwait()

                else ->
                    database.shareHistoryQueries.selectAll(FileShareHistory::mapper).executeAsListAwait()
            }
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
                                        database.shareHistoryQueries.deleteAll().awaitDatabaseReady()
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
                                            database.shareHistoryQueries.deleteById(history.id)
                                                .awaitDatabaseReady()
                                            histories = when {
                                                showOutgoingOnly && statusFilter != null ->
                                                    database.shareHistoryQueries.selectOutgoingByStatus(
                                                        status = statusFilter!!,
                                                        FileShareHistory::mapper
                                                    ).executeAsListAwait()

                                                showIncomingOnly && statusFilter != null ->
                                                    database.shareHistoryQueries.selectIncomingByStatus(
                                                        status = statusFilter!!,
                                                        FileShareHistory::mapper
                                                    ).executeAsListAwait()

                                                showOutgoingOnly ->
                                                    database.shareHistoryQueries.selectOutgoing(FileShareHistory::mapper)
                                                        .executeAsListAwait()

                                                showIncomingOnly ->
                                                    database.shareHistoryQueries.selectIncoming(FileShareHistory::mapper)
                                                        .executeAsListAwait()

                                                statusFilter != null ->
                                                    database.shareHistoryQueries.selectByStatus(
                                                        status = statusFilter!!,
                                                        FileShareHistory::mapper
                                                    ).executeAsListAwait()

                                                else ->
                                                    database.shareHistoryQueries.selectAll(FileShareHistory::mapper)
                                                        .executeAsListAwait()
                                            }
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
