@file:OptIn(kotlin.time.ExperimentalTime::class)

package app.filemanager.ui.screen.main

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
import androidx.compose.ui.unit.dp
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.toIcon
import app.filemanager.data.main.Local
import app.filemanager.data.main.Share
import app.filemanager.extensions.parsePath
import app.filemanager.ui.components.appbar.AppBarPath
import app.filemanager.ui.components.dialog.FileType
import app.filemanager.ui.components.dialog.FileWarningOperationDialog
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.dialog.TextFieldWithTypeDialog
import app.filemanager.ui.components.file.FileBottomAppMenu
import app.filemanager.ui.components.file.FileIcon
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.notification.isRequestNotification
import app.filemanager.ui.screen.file.FileScreen
import app.filemanager.ui.state.file.FileFilterState
import app.filemanager.ui.state.file.FileOperationState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.NotificationState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskType
import app.filemanager.utils.VerificationUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

object HomeScreen : Screen {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val scope = rememberCoroutineScope()

        val mainState = koinInject<MainState>()
        mainState.updateNavigator(navigator)
        val editPath by mainState.isEditPath.collectAsState()

        val fileState = koinInject<FileState>()
        val path by fileState.path.collectAsState()
        val isCreateFolder by fileState.isCreateFolder.collectAsState()
        val deskType by fileState.deskType.collectAsState()

        val fileOperationState = koinInject<FileOperationState>()
        val isWarningOperationDialog by fileOperationState.isWarningOperationDialog.collectAsState()

        val snackbarHostState = remember { SnackbarHostState() }
        AppScaffold(
            topBar = { HomeTopBar() },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = { HomeBottomBar(snackbarHostState) },
            floatingActionButton = {
                if (fileState.checkedFileSimpleInfo.isEmpty() && deskType !is Share) {
                    ExtendedFloatingActionButton(
                        onClick = { fileState.updateCreateFolder(true) },
                        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                        text = { Text("新增") }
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
                title = "新增项目",
                label = "名称",
                initType = FileType.FOLDER,
                verifyFun = { text, type ->
                    when (type) {
                        FileType.FOLDER -> VerificationUtils.folder(text, fileState.fileAndFolder)
                        FileType.FILE -> VerificationUtils.file(text, fileState.fileAndFolder)
                    }
                },
                onConfirm = { name, type ->
                    fileState.updateCreateFolder(false)
                    scope.launch(Dispatchers.Default) {
                        when (type) {
                            FileType.FOLDER -> {
                                fileState.createFolder(path, name)
                                    .onSuccess {
                                        fileState.updateFileAndFolder()
                                    }
                                    .onFailure { throwable ->
                                        snackbarHostState.showSnackbar(
                                            message = throwable.message ?: "创建失败",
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
                                            message = throwable.message ?: "创建失败",
                                            withDismissAction = true,
                                            duration = SnackbarDuration.Short
                                        )
                                    }
                            }
                        }
                    }
                },
                onCancel = {
                    fileState.updateCreateFolder(false)
                }
            )
        }

        if (editPath) {
            TextFieldDialog("修改目录", label = "目录", initText = path) { item ->
                mainState.updateEditPath(false)
                if (item.isEmpty()) return@TextFieldDialog
                if (item.parsePath().isNotEmpty()) {
                    scope.launch(Dispatchers.Default) {
                        val target = fileState.getFile(item).getOrNull() ?: return@launch
                        if (target.isDirectory) {
                            fileState.clearAutoHighlightIfNeeded()
                            fileState.updatePath(target.path)
                        } else {
                            fileState.openPathWithHighlight(target.path)
                        }
                    }
                }
            }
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
            notificationState.notifications.count { item ->  !item.isRead && item.isRequestNotification() }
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
    fun HomeBottomBar(snackbarHostState: SnackbarHostState) {
        val scope = rememberCoroutineScope()

        val fileOperationState = koinInject<FileOperationState>()

        val fileState = koinInject<FileState>()
        val path by fileState.path.collectAsState()
        val isPasteCopyFile by fileState.isPasteCopyFile.collectAsState()
        val isPasteMoveFile by fileState.isPasteMoveFile.collectAsState()
        val deskType by fileState.deskType.collectAsState()
        val isShareType = deskType is Share

        val fileFilterState = koinInject<FileFilterState>()
        val updateKey by fileFilterState.updateKey.collectAsState()

        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var showSelectedFilesSheet by remember { mutableStateOf(false) }
        val selectedFiles = fileState.checkedFileSimpleInfo

        LaunchedEffect(selectedFiles.size) {
            if (selectedFiles.isEmpty() && showSelectedFilesSheet) {
                if (sheetState.isVisible) {
                    sheetState.hide()
                }
                showSelectedFilesSheet = false
            }
        }

        if (fileState.checkedFileSimpleInfo.isNotEmpty()) {
            // 用户选择了分享文件，但是没有粘贴文件。
            if (
                deskType is Local &&
                fileState.checkedFileSimpleInfo.any { item ->
                    item.protocol == FileProtocol.Share || item.protocol == FileProtocol.SystemShare
                }
            ) {
                BottomAppBar(
                    actions = {
                        IconButton({
                            if (isPasteCopyFile) fileState.cancelCopyFile()
                            if (isPasteMoveFile) fileState.cancelMoveFile()
                            fileState.clearCheckedFiles()
                        }) {
                            Icon(Icons.Filled.Close, null)
                        }
                    },
                    floatingActionButton = {
                        FloatingActionButton(
                            onClick = {
                                scope.launch(Dispatchers.Default) {
                                    val fileSimpleInfo = fileState.getFile(path).getOrNull() ?: return@launch
                                    fileState.pasteCopyFile(
                                        fileSimpleInfo,
                                        fileOperationState,
                                    )
                                }
                            },
                            containerColor = BottomAppBarDefaults.bottomAppBarFabColor,
                            elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation()
                        ) {
                            Icon(Icons.Filled.ContentPaste, null)
                        }
                    }
                )
                return
            }

            val files = fileFilterState.filter(fileState.fileAndFolder, updateKey)
            val isCheckedAll =
                fileState.checkedFileSimpleInfo.size == files.count { item ->
                    fileState.checkedFileSimpleInfo.contains(item)
                } && fileState.checkedFileSimpleInfo.size == files.size
            val SelectionRowContainer: @Composable () -> Unit = {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .toggleable(
                                value = isCheckedAll,
                                onValueChange = {
                                    if (isPasteCopyFile) fileState.cancelCopyFile()
                                    if (isPasteMoveFile) fileState.cancelMoveFile()
                                    fileState.clearCheckedFiles()
                                    if (!isCheckedAll) {
                                        fileState.checkedFileSimpleInfo.addAll(files)
                                    }
                                },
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
                                text = "${fileState.checkedFileSimpleInfo.size}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            Icon(
                                imageVector = Icons.Default.ExpandLess,
                                modifier = Modifier.clickable(
                                    enabled = selectedFiles.isNotEmpty()
                                ) {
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
                                contentDescription = null
                            )
                        }
                    }
                }
            }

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
                        Text(text = "已选择 ${selectedFiles.size} 项", modifier = Modifier.padding(horizontal = 16.dp))
                        Spacer(Modifier.height(16.dp))
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            items(
                                items = selectedFiles,
                                key = { item ->  item.path }
                            ) { file ->
                                ListItem(
                                    modifier = Modifier.fillMaxWidth(),
                                    headlineContent = { Text(file.name.ifEmpty { file.path }) },
                                    supportingContent = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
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
                                        IconButton(onClick = { fileState.checkedFileSimpleInfo.remove(file) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "移除")
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 用户选择了分享文件
            if (isShareType) {
                BottomAppBar(
                    actions = {
                        SelectionRowContainer()

                        IconButton({
                            if (isPasteCopyFile) fileState.cancelCopyFile()
                            if (isPasteMoveFile) fileState.cancelMoveFile()
                            fileState.clearCheckedFiles()
                        }) {
                            Icon(Icons.Filled.Close, null)
                        }
                    },
                    floatingActionButton = {
                        ExtendedFloatingActionButton(
                            onClick = {
                                fileState.updateDesk(FileProtocol.Local, Local())
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "请选择需要粘贴的位置",
                                        withDismissAction = true,
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            },
                            icon = { Icon(Icons.Filled.ContentPaste, null) },
                            text = { Text("粘贴") },
                            containerColor = BottomAppBarDefaults.bottomAppBarFabColor,
                            elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation()
                        )
                    },
                )
                return
            }


            BottomAppBar(
                actions = {
                    SelectionRowContainer()

                    if (isPasteCopyFile || isPasteMoveFile) {
                        IconButton({
                            scope.launch(Dispatchers.Default) {
                                val fileSimpleInfo = fileState.getFile(path).getOrNull() ?: return@launch
                                withContext(Dispatchers.Default) {
                                    if (isPasteCopyFile) {
                                        fileState.pasteCopyFile(
                                            fileSimpleInfo,
                                            fileOperationState,
                                        )
                                    }
                                    if (isPasteMoveFile) {
                                        fileState.pasteMoveFile(path, fileOperationState)
                                    }
                                }
                            }
                        }) {
                            Icon(Icons.Filled.ContentPaste, null)
                        }
                    }

                    IconButton({
                        if (isPasteCopyFile) fileState.cancelCopyFile()
                        if (isPasteMoveFile) fileState.cancelMoveFile()
                        fileState.clearCheckedFiles()
                    }) {
                        Icon(Icons.Filled.Close, null)
                    }

                    Spacer(Modifier.weight(1f))

                    FileBottomAppMenu(
                        onRemove = { paths ->
                            scope.launch(Dispatchers.Default) {
                                when (snackbarHostState.showSnackbar(
                                    message = "确认要删除选择文件或文件夹吗？",
                                    actionLabel = "删除",
                                    withDismissAction = true,
                                    duration = SnackbarDuration.Short
                                )) {
                                    SnackbarResult.Dismissed -> {}
                                    SnackbarResult.ActionPerformed -> {
                                        for (item in paths) {
                                            fileState.deleteFile(
                                                Task(
                                                    taskType = TaskType.Delete,
                                                    status = StatusEnum.LOADING,
                                                    values = mapOf("path" to item.path)
                                                ),
                                                item,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    )

                    Spacer(Modifier.width(8.dp))
                },
                floatingActionButton = {
                    FloatingActionButton(
                        onClick = { fileState.updateCreateFolder(true) },
                        containerColor = BottomAppBarDefaults.bottomAppBarFabColor,
                        elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation()
                    ) {
                        Icon(Icons.Filled.Add, null)
                    }
                }
            )
        }
    }
}
