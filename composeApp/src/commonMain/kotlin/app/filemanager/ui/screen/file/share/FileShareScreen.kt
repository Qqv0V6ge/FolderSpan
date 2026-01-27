package app.filemanager.ui.screen.file.share

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.toIcon
import app.filemanager.data.main.Device
import app.filemanager.extensions.DeviceIcon
import app.filemanager.extensions.formatFileSize
import app.filemanager.extensions.timestampToSyncDate
import app.filemanager.share.SystemShareItem
import app.filemanager.share.shareSystemItems
import app.filemanager.service.data.ConnectType.*
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.HttpShareFileServer
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.components.file.FileIcon
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.buttons.IpsButton
import app.filemanager.ui.components.drawer.AppDrawerHeader
import app.filemanager.ui.components.fileshare.FileShareLinkCard
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileShareLikeCategory.*
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.file.FileShareType
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.*
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.*
import org.koin.compose.koinInject

object FileShareScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val scope = rememberCoroutineScope()

        val mainState = koinInject<MainState>()
        val deviceState = koinInject<DeviceState>()

        val fileShareState = koinInject<FileShareState>()
        var pendingIncomingFiles by remember { mutableStateOf<List<FileSimpleInfo>?>(null) }
        var showFileMergeDialog by remember { mutableStateOf(false) }

        fun clearDeviceAccessLog(device: Device) {
            val log = fileShareState.deviceRequestLog.remove(device) ?: return
            scope.launch(Dispatchers.Default) {
                log.clear()
            }
        }

        val files = fileShareState.files
        val checkedFiles = fileShareState.checkedFiles

        val snackbarHostState = remember { SnackbarHostState() }

        val socketDevices = deviceState.socketDevices.sortedBy { item ->  item.httpClient != null }

        /* 链接方式分享 */
        var isExpandLinkShare by remember { mutableStateOf(true) }

        // 全部、反选
        var selectFileType by remember { mutableStateOf(-1) }
        // 是否允许访问隐藏文件和文件夹
        var isHideFile by remember { mutableStateOf(false) }

        // 等待、允许、拒绝
        var category by remember { mutableStateOf(WAITING) }

        // 服务卡片
        val password by fileShareState.connectPassword.collectAsState()
        var openQrCodeDialog by remember { mutableStateOf<Pair<String, ImageRequest>?>(null) }
        val httpShareFileServer = HttpShareFileServer.getInstance(fileShareState)
        var curLinkDevice by remember { mutableStateOf<Device?>(null) }
        var showDeviceLogDialog by remember { mutableStateOf(false) }
        var selectedDeviceForLog by remember { mutableStateOf<Device?>(null) }

        LaunchedEffect(fileShareState.incomingFiles) {
            val incomingFiles = fileShareState.incomingFiles
            val hasExistingFiles = fileShareState.files.isNotEmpty()
            val hasNewFiles = incomingFiles.isNotEmpty()
            if (!hasNewFiles) {
                return@LaunchedEffect
            }
            if (hasExistingFiles && hasNewFiles) {
                val existingSet = fileShareState.files.toSet()
                val incomingSet = incomingFiles.toSet()
                if (existingSet != incomingSet) {
                    pendingIncomingFiles = incomingFiles
                    showFileMergeDialog = true
                } else {
                    fileShareState.files.apply {
                        clear()
                        addAll(incomingFiles)
                    }
                    fileShareState.checkedFiles.clear()
                }
            } else {
                fileShareState.files.apply {
                    clear()
                    addAll(incomingFiles)
                }
                fileShareState.checkedFiles.clear()
            }
            fileShareState.clearIncomingFiles()
        }


        /* 分享到其他设备 */
        val loadingDevices by deviceState.loadingDevices.collectAsState()

        val infiniteTransition = rememberInfiniteTransition()
        val rotation by infiniteTransition.animateFloat(
            initialValue = 360f,
            targetValue = if (loadingDevices) 0f else 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = 1500,
                    easing = LinearEasing
                ),
                repeatMode = RepeatMode.Restart
            )
        )
        var curDevice by remember { mutableStateOf<SocketDevice?>(null) }


        val sheetState = rememberModalBottomSheetState()
        var showBottomSheet by remember { mutableStateOf(false) }
        var fileShareType by remember { mutableStateOf(FileShareType.NONE) }
        var showFileSelector by remember { mutableStateOf(false) }
        val fileSelectorSelection = remember { mutableStateListOf<FileSimpleInfo>() }

        fun refreshSelectionState() {
            selectFileType = when {
                fileShareState.files.isEmpty() -> -1
                fileShareState.checkedFiles.size == fileShareState.files.size && fileShareState.files.isNotEmpty() -> 0
                else -> -1
            }
        }

        LaunchedEffect(Unit) {
            isHideFile = SettingsUtils.easyFileShare.getHideFile()
            // 清除所有设备的请求日志
            DeviceRequestLogUtils.clearAllLogs()
            fileShareState.deviceRequestLog.clear()
            if (loadingDevices) return@LaunchedEffect
            scope.launch(Dispatchers.Default) {
                deviceState.scanner(
                    getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                    SettingsUtils.fileShare.getPort(),
                )
            }
        }

        fun launchFileSelector() {
            curLinkDevice = null
            curDevice = null
            fileShareType = FileShareType.NONE
            fileSelectorSelection.clear()
            showFileSelector = true
        }

        fun notifyShareListUpdated() {
            scope.launch {
                snackbarHostState.showSnackbar(
                    message = "已授权设备文件列表不会更新，请重新选择新文件。",
                    duration = SnackbarDuration.Long
                )
            }
        }

        fun resolveSystemShareItems(): List<SystemShareItem> {
            if (checkedFiles.isEmpty()) return emptyList()
            return checkedFiles.filter { item ->  item.path.isNotBlank() }.map { file ->
                SystemShareItem(
                    path = file.path,
                    displayName = file.name,
                    mimeType = file.mineType,
                    isDirectory = file.isDirectory
                )
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("分享") },
                    navigationIcon = {
                        IconButton({
                            if (httpShareFileServer.isRunning()) {
                                if (SettingsUtils.easyFileShare.getAutoStopOnExit()) {
                                    scope.launch {
                                        val closingSnackbar = launch {
                                            snackbarHostState.showSnackbar(
                                                message = "服务正在关闭...",
                                                duration = SnackbarDuration.Indefinite
                                            )
                                        }
                                        yield()
                                        withContext(Dispatchers.Default) {
                                            httpShareFileServer.stop()
                                        }
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        closingSnackbar.cancelAndJoin()
                                        fileShareState.authorizedLinkShareDevices.clear()
                                        fileShareState.clearPendingLinkShareDevices()
                                        fileShareState.rejectedLinkShareDevices.clear()
                                        navigator.pop()
                                    }
                                } else {
                                    scope.launch {
                                        when (snackbarHostState.showSnackbar(
                                            message = "链接方式分享文件服务仍在运行，是否继续？",
                                            actionLabel = "确认",
                                        )) {
                                            SnackbarResult.Dismissed -> {}
                                            SnackbarResult.ActionPerformed -> {
                                                navigator.pop()
                                            }
                                        }
                                    }
                                }
                                return@IconButton
                            }
                            navigator.pop()
                        }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    },
                    actions = {
                        BadgedBox({
                            if (showBottomSheet) return@BadgedBox
                            Badge { Text("${if (files.size > 100) "99+" else files.size}") }
                        }) {
                            IconButton({
                                showBottomSheet = !showBottomSheet
                                curLinkDevice = null
                                curDevice = null
                                fileShareType = FileShareType.NONE
                            }) {
                                Icon(if (!showBottomSheet) Icons.Default.Description else Icons.Default.Close, null)
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                Row(
                    horizontalArrangement = Arrangement.End,
                ) {
                    FloatingActionButton(
                        onClick = { launchFileSelector() },
                        content = { Icon(Icons.Default.Add, contentDescription = null) },
                    )
                    
                    Spacer(Modifier.width(12.dp))

                    ExtendedFloatingActionButton(
                        onClick = {
                            curLinkDevice = null
                            curDevice = null
                            fileShareType = FileShareType.SYSTEM
                            showBottomSheet = true
                        },
                        icon = { Icon(Icons.Default.Share, contentDescription = null) },
                        text = { Text("打开方式") }
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { paddingValues ->
            BoxWithConstraints(Modifier.fillMaxWidth().padding(paddingValues)) {
                val columnCount = calculateGridColumnCount(maxWidth, maxHeight)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    contentPadding = PaddingValues(bottom = GridListFabPadding)
                ) {
                    item(span = { GridItemSpan(columnCount) }) {
                        Column {
                            AppDrawerHeader(title = "链接方式分享", actions = {
                                Icon(
                                    if (isExpandLinkShare) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    null,
                                    Modifier.clip(RoundedCornerShape(25.dp))
                                        .clickable { isExpandLinkShare = !isExpandLinkShare }
                                )
                            })
                            AnimatedVisibility(isExpandLinkShare) {
                                FileShareLinkCard(
                                    fileShareState = fileShareState,
                                    httpShareFileServer = httpShareFileServer,
                                    onClickOpenQRCode = { item ->  openQrCodeDialog = item },
                                    onShowMessage = { message ->
                                        scope.launch {
                                            snackbarHostState.showSnackbar(message)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    item(span = { GridItemSpan(columnCount) }) {
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.padding(16.dp),
                        ) {
                            listOf(
                                WAITING to "等待",
                                RUNNING to "允许",
                                REJECTED to "拒绝",
                            ).forEachIndexed { index, (cat, label) ->
                                SegmentedButton(
                                    selected = category == cat,
                                    onClick = { category = cat },
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = 3),
                                ) {
                                    val deviceCount = when (cat) {
                                        WAITING -> fileShareState.pendingLinkShareDevices.size
                                        RUNNING -> fileShareState.authorizedLinkShareDevices.size
                                        REJECTED -> fileShareState.rejectedLinkShareDevices.size
                                    }
                                    Text("$label($deviceCount)")
                                }
                            }
                        }
                    }

                    val deviceStatusList = when (category) {
                        WAITING -> fileShareState.pendingLinkShareDevices
                        RUNNING -> fileShareState.authorizedLinkShareDevices.keys
                        REJECTED -> fileShareState.rejectedLinkShareDevices
                    }.toList()
                    items(deviceStatusList) { device ->
                        ListItem(
                            overlineContent = {
                                if (category == WAITING) {
                                    Text("是否允许访问")
                                }
                            },
                            headlineContent = { Text(device.name) },
                            supportingContent = { Text(device.id) },
                            trailingContent = {
                                Row {
                                    if (category == RUNNING) {
                                        IconButton({
                                            showDeviceLogDialog = true
                                            selectedDeviceForLog = device
                                        }) {
                                            Icon(Icons.Default.Info, null)
                                        }
                                    }
                                    if (category == WAITING) {
                                        IconButton({
                                            fileShareState.approveLinkShareDevice(device.id)
                                        }) {
                                            Icon(Icons.Default.Done, null)
                                        }
                                    }
                                    IconButton({
                                        when (category) {
                                            WAITING -> {
                                                fileShareState.rejectLinkShareDevice(device.id)
                                            }

                                            RUNNING -> {
                                                val removedAuthorized =
                                                    fileShareState.authorizedLinkShareDevices.remove(device)
                                                if (password.isNotEmpty()) {
                                                    fileShareState.rejectedLinkShareDevices.add(device)
                                                }
                                                if (removedAuthorized != null) {
                                                    clearDeviceAccessLog(device)
                                                }
                                            }

                                            REJECTED -> fileShareState.rejectedLinkShareDevices.remove(device)
                                        }
                                    }) {
                                        Icon(Icons.Default.Close, null)
                                    }
                                }
                            },
                            modifier = Modifier.clickable(onClick = {
                                if (category != RUNNING) return@clickable
                                curLinkDevice = device
                                fileShareType = FileShareType.LINK

                                val deviceFileShareInfo =
                                    fileShareState.authorizedLinkShareDevices[device] ?: return@clickable
                                isHideFile = deviceFileShareInfo.first
                                fileShareState.checkedFiles.apply {
                                    clear()
                                    addAll(deviceFileShareInfo.second)
                                }

                                showBottomSheet = true
                            })
                        )
                    }

                    item(span = { GridItemSpan(columnCount) }) {
                        Column {
                            if (deviceStatusList.isEmpty()) {
                                Spacer(Modifier.height(16.dp))
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            Spacer(Modifier.height(16.dp))
                            AppDrawerHeader(title = "分享到其他设备", actions = {
                                Row {
                                    Icon(
                                        Icons.Default.Add,
                                        null,
                                        Modifier.clip(RoundedCornerShape(25.dp)).clickable {
                                            deviceState.updateDeviceAdd(true)
                                        }
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        Icons.Default.Sync,
                                        null,
                                        Modifier
                                            .clip(RoundedCornerShape(25.dp))
                                            .graphicsLayer { rotationZ = rotation }
                                            .alpha(if (loadingDevices) 0.5f else 1f)
                                            .clickable {
                                                if (loadingDevices) return@clickable
                                                scope.launch(Dispatchers.Default) {
                                                    deviceState.scanner(
                                                        getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                                                        SettingsUtils.fileShare.getPort(),
                                                    )
                                                }
                                            }
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    IpsButton()
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        Icons.Default.Settings,
                                        null,
                                        Modifier.clickable {
                                            navigator.push(FileShareSettingsScreen())
                                        }
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        Icons.Default.History,
                                        null,
                                        Modifier.clickable {
                                            navigator.push(FileShareHistoryScreen())
                                        }
                                    )
                                }
                            })
                        }
                    }
                    items(socketDevices) { device ->
                        ListItem(
                            modifier = Modifier.clickable {
                                if (fileShareState.sendFile[device.id] == FileShareStatus.WAITING) {
                                    return@clickable
                                }

                                if (SettingsUtils.easyFileShare.getTapToSendOnDevice()) {
                                    val hideFilePreference = SettingsUtils.easyFileShare.getDeviceHideFile()
                                    val selectedFiles = fileShareState.files.toList()
                                    if (selectedFiles.isEmpty()) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("请先选择要分享的文件")
                                        }
                                        return@clickable
                                    }
                                    fileShareState.shareToDevices[device.id] =
                                        Pair(hideFilePreference, selectedFiles)
                                    if (
                                        fileShareState.sendFile[device.id] != FileShareStatus.COMPLETED &&
                                        fileShareState.sendFile[device.id] != FileShareStatus.WAITING
                                    ) {
                                        deviceState.share(device)
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                "已发送${selectedFiles.size}个项目"
                                            )
                                        }
                                    }
                                    return@clickable
                                }

                                curDevice = device
                                fileShareType = FileShareType.DEVICE

                                val deviceFileShareInfo =
                                    fileShareState.shareToDevices[device.id] ?: Pair(
                                        SettingsUtils.easyFileShare.getDeviceHideFile(),
                                        listOf()
                                    )
                                isHideFile = deviceFileShareInfo.first
                                fileShareState.checkedFiles.apply {
                                    clear()
                                    addAll(deviceFileShareInfo.second)
                                }

                                showBottomSheet = true
                            },
                            overlineContent = {
                                when (device.connectType) {
                                    Connect -> Badge(
                                        containerColor = colorScheme.primary
                                    ) { Text("已链接") }

                                    Fail -> Badge { Text("连接失败") }
                                    UnConnect -> Badge { Text("未连接") }
                                    Loading -> Badge(
                                        containerColor = colorScheme.tertiary
                                    ) { Text("连接中") }

                                    New -> Badge { Text("新-未连接") }
                                    Rejected -> Badge { Text("拒绝连接") }
                                }
                            },
                            headlineContent = {
                                Text(device.name)
                            },
                            supportingContent = {
                                when (fileShareState.sendFile[device.id]) {
                                    FileShareStatus.COMPLETED -> Text("已连接")

                                    FileShareStatus.WAITING,
                                    FileShareStatus.SENDING -> Text("等待中")

                                    FileShareStatus.REJECTED -> {
                                        val message = fileShareState.sendFileMessage[device.id]
                                        Text(if (!message.isNullOrBlank()) message else "已拒绝")
                                    }

                                    FileShareStatus.ERROR -> {
                                        val message = fileShareState.sendFileMessage[device.id]
                                        Text(if (!message.isNullOrBlank()) message else "失败")
                                    }

                                    else -> Text("未连接")
                                }
                            },
                            trailingContent = {
                                when (fileShareState.sendFile[device.id]) {
                                    FileShareStatus.WAITING,
                                    FileShareStatus.SENDING,
                                    FileShareStatus.COMPLETED -> {
                                        IconButton({
                                            deviceState.cancelShare(device.id)
                                        }) { Icon(Icons.Default.Close, null) }
                                    }

                                    else -> {}
                                }
                            },
                            leadingContent = { device.type.DeviceIcon() },
                        )
                    }
                }
            }

            val isFileShareReady =
                curLinkDevice != null || curDevice != null || fileShareType == FileShareType.SYSTEM

            if (showBottomSheet) {
                LaunchedEffect(showBottomSheet, curLinkDevice, curDevice, fileShareType) {
                    if (
                        showBottomSheet &&
                        isFileShareReady &&
                        fileShareState.checkedFiles.isEmpty()
                    ) {
                        fileShareState.checkedFiles.addAll(files)
                        refreshSelectionState()
                    }
                }

                if (isFileShareReady) {
                    isHideFile = when (fileShareType) {
                        FileShareType.NONE -> false
                        FileShareType.LINK -> fileShareState.authorizedLinkShareDevices[curLinkDevice!!]?.first
                            ?: SettingsUtils.easyFileShare.getHideFile()

                        FileShareType.DEVICE -> fileShareState.shareToDevices[curDevice!!.id]?.first
                            ?: SettingsUtils.easyFileShare.getDeviceHideFile()
                        FileShareType.SYSTEM -> false
                    }

                    selectFileType = when (fileShareType) {
                        FileShareType.NONE -> -1
                        FileShareType.LINK -> {
                            val temp = fileShareState.authorizedLinkShareDevices[curLinkDevice!!]?.second ?: listOf()
                            if (temp.size == fileShareState.files.size) 0 else -1
                        }

                        FileShareType.DEVICE -> {
                            val temp = fileShareState.shareToDevices[curDevice!!.id]?.second ?: listOf()
                            if (temp.size == fileShareState.files.size) 0 else -1
                        }
                        FileShareType.SYSTEM -> {
                            if (fileShareState.checkedFiles.size == fileShareState.files.size) 0 else -1
                        }
                    }
                }

                ModalBottomSheet(
                    onDismissRequest = {
                        showBottomSheet = false
                        curLinkDevice = null
                        curDevice = null
                        fileShareType = FileShareType.NONE
                        showFileSelector = false
                        fileSelectorSelection.clear()
                    },
                    sheetState = sheetState
                ) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Row(Modifier.padding(bottom = 8.dp)) {
                            Column {
                                Text("分享列表(${files.size})")
                                if (isFileShareReady) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("请选择需要分享的文件或文件夹", style = typography.bodySmall)
                                }
                            }

                            Spacer(Modifier.weight(1f))

                            if (isFileShareReady) {
                                val canShareSystem = fileShareType != FileShareType.SYSTEM || checkedFiles.isNotEmpty()
                                Button(
                                    onClick = {
                                        when (fileShareType) {
                                            FileShareType.NONE -> {}
                                            FileShareType.LINK -> {
                                                curLinkDevice?.let { device ->
                                                    fileShareState.removePendingLinkShareDevice(device.id)
                                                }
                                                fileShareState.authorizedLinkShareDevices[curLinkDevice!!] =
                                                    Pair(
                                                        isHideFile,
                                                        fileShareState.checkedFiles.toList()
                                                    )
                                                fileShareState.updateLinkShareDefaults(
                                                    isHideFile,
                                                    fileShareState.checkedFiles.toList()
                                                )
                                            }

                                            FileShareType.DEVICE -> {
                                                if (fileShareState.sendFile[curDevice!!.id] != FileShareStatus.COMPLETED && fileShareState.sendFile[curDevice!!.id] != FileShareStatus.WAITING) {
                                                    deviceState.share(curDevice!!)
                                                }
                                                fileShareState.shareToDevices[curDevice!!.id] =
                                                    Pair(
                                                        isHideFile,
                                                        fileShareState.checkedFiles.toList()
                                                    )
                                            }

                                            FileShareType.SYSTEM -> {
                                                val items = resolveSystemShareItems()
                                                if (items.isEmpty()) {
                                                    scope.launch {
                                                        snackbarHostState.showSnackbar("没有可分享的文件")
                                                    }
                                                    return@Button
                                                }
                                                if (!shareSystemItems(items)) {
                                                    scope.launch {
                                                        snackbarHostState.showSnackbar("当前平台不支持系统分享")
                                                    }
                                                    return@Button
                                                }
                                            }
                                        }

                                        fileShareState.checkedFiles.clear()
                                        showBottomSheet = false
                                        curLinkDevice = null
                                        curDevice = null
                                        fileShareType = FileShareType.NONE
                                    },
                                    enabled = canShareSystem
                                ) {
                                    Text(if (fileShareType == FileShareType.SYSTEM) "分享" else "完成")
                                }
                            }
                        }

                        if (isFileShareReady) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                SingleChoiceSegmentedButtonRow {
                                    listOf("全选", "反选").forEachIndexed { index, label ->
                                        SegmentedButton(
                                            selected = selectFileType == index,
                                            onClick = {
                                                selectFileType = index
                                                if (index == 0) {
                                                    fileShareState.checkedFiles.apply {
                                                        clear()
                                                        addAll(files)
                                                    }
                                                }
                                                if (index == 1) {
                                                    for (file in files) {
                                                        if (checkedFiles.contains(file)) {
                                                            fileShareState.checkedFiles.remove(file)
                                                        } else {
                                                            fileShareState.checkedFiles.add(file)
                                                        }
                                                    }
                                                }
                                            },
                                            shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                                        ) { Text(label) }
                                    }
                                }

                                if (fileShareType != FileShareType.SYSTEM) {
                                    FilterChip(
                                        selected = isHideFile,
                                        onClick = { isHideFile = !isHideFile },
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically),
                                        label = { Text("隐藏文件") },
                                        shape = RoundedCornerShape(50)
                                    )
                                }
                            }
                        } else {
                            Spacer(Modifier.height(16.dp))
                        }

                    }

                    LazyColumn {
                        items(files) { file ->
                            ListItem(
                                headlineContent = { Text(file.name) },
                                supportingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        file.protocol.toIcon()

                                        if (file.isDirectory) {
                                            Text(
                                                "${file.size}项",
                                                style = typography.bodySmall
                                            )
                                        } else {
                                            Text(
                                                file.size.formatFileSize(),
                                                style = typography.bodySmall
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            file.createdDate.timestampToSyncDate(),
                                            style = typography.bodySmall
                                        )
                                    }
                                },
                                leadingContent = {
                                    Box(
                                        modifier = Modifier.padding(16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (!isFileShareReady) {
                                            FileIcon(file)
                                            return@Box
                                        }
                                        if (!checkedFiles.contains(file)) {
                                            FileIcon(file)
                                        } else {
                                            Checkbox(checkedFiles.contains(file), onCheckedChange = null)
                                        }
                                    }
                                },
                                trailingContent = {
                                    IconButton(
                                        onClick = {
                                            fileShareState.files.remove(file)
                                            fileShareState.checkedFiles.remove(file)
                                            refreshSelectionState()
                                        }
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "移除分享文件")
                                    }
                                },
                                modifier = Modifier.clickable {
                                    if (!isFileShareReady) return@clickable

                                    if (checkedFiles.contains(file)) {
                                        fileShareState.checkedFiles.remove(file)
                                    } else {
                                        fileShareState.checkedFiles.add(file)
                                    }
                                    refreshSelectionState()
                                }
                            )
                        }
                    }
                }

            }

            if (showFileSelector) {
                AlertDialog(
                    onDismissRequest = {
                        showFileSelector = false
                        fileSelectorSelection.clear()
                    },
                    title = { Text("选择分享文件") },
                    text = {
                        FileSelector(
                            openPath = PathUtils.getHomePath(),
                            defaultCheckedFiles = fileSelectorSelection,
                            onFilesSelected = { selected ->
                                fileSelectorSelection.clear()
                                fileSelectorSelection.addAll(selected)
                            }
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val selected = fileSelectorSelection.toList()
                                if (selected.isNotEmpty()) {
                                    val existingPaths = fileShareState.files.map { item ->  item.path }.toSet()
                                    val newFiles = selected.filterNot { item ->  item.path in existingPaths }

                                    if (newFiles.isNotEmpty()) {
                                        fileShareState.files.addAll(newFiles)
                                        newFiles.forEach { file ->
                                            if (!fileShareState.checkedFiles.contains(file)) {
                                                fileShareState.checkedFiles.add(file)
                                            }
                                        }
                                        refreshSelectionState()
                                    }
                                }
                                fileSelectorSelection.clear()
                                showFileSelector = false
                            },
                            enabled = fileSelectorSelection.isNotEmpty()
                        ) {
                            Text("添加")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            fileSelectorSelection.clear()
                            showFileSelector = false
                        }) {
                            Text("取消")
                        }
                    }
                )
            }

            if (showFileMergeDialog) {
                val existingCount = files.size
                val existingSet = files.toSet()
                val uniqueIncomingCount = pendingIncomingFiles.orEmpty().count { item ->  !existingSet.contains(item) }
                AlertDialog(
                    onDismissRequest = {},
                    title = { Text("更新分享列表") },
                    text = {
                        Column {
                            Text("检测到新的分享文件。")
                            Spacer(Modifier.height(8.dp))
                            Text("当前列表: $existingCount 项")
                            Text("新选择: $uniqueIncomingCount 项")
                            Spacer(Modifier.height(8.dp))
                            Text("请选择如何处理新数据：")
                            Spacer(Modifier.height(4.dp))
                            Text("- 替换列表：清空当前分享列表并使用新选择。", style = typography.bodySmall)
                            Text("- 追加文件：仅追加列表中不存在的文件。", style = typography.bodySmall)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingIncomingFiles?.let { incoming ->
                                fileShareState.files.apply {
                                    clear()
                                    addAll(incoming)
                                }
                            }
                            fileShareState.checkedFiles.clear()
                            pendingIncomingFiles = null
                            showFileMergeDialog = false
                            notifyShareListUpdated()
                        }) {
                            Text("替换列表")
                        }
                    },
                    dismissButton = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                pendingIncomingFiles = null
                                showFileMergeDialog = false
                            }) {
                                Text("取消")
                            }
                            TextButton(onClick = {
                                val incoming = pendingIncomingFiles.orEmpty()
                                if (incoming.isNotEmpty()) {
                                    val existing = fileShareState.files.toSet()
                                    val newItems = incoming.filterNot { item ->  existing.contains(item) }
                                    if (newItems.isNotEmpty()) {
                                        fileShareState.files.addAll(newItems)
                                        notifyShareListUpdated()
                                    }
                                }
                                pendingIncomingFiles = null
                                showFileMergeDialog = false
                            }) {
                                Text("追加文件")
                            }
                        }
                    }
                )
            }

            if (openQrCodeDialog != null) {
                AlertDialog(
                    modifier = Modifier.padding(16.dp),
                    text = {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Image(
                                rememberImagePainter(openQrCodeDialog!!.second),
                                null,
                                Modifier.size(256.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            SelectionContainer { Text(openQrCodeDialog!!.first) }
                        }
                    },
                    onDismissRequest = { openQrCodeDialog = null },
                    confirmButton = {},
                    dismissButton = {}
                )
            }

            if (showDeviceLogDialog && selectedDeviceForLog != null) {
                val deviceLog = fileShareState.deviceRequestLog[selectedDeviceForLog]
                val paths by produceState(emptyList(), selectedDeviceForLog) {
                    value = deviceLog?.getAllPaths() ?: emptyList()
                }

                AlertDialog(
                    onDismissRequest = { showDeviceLogDialog = false },
                    title = { Text("访问日志") },
                    text = {
                        Column {
                            Text("设备: ${selectedDeviceForLog!!.name}")
                            Spacer(Modifier.height(8.dp))
                            Text("设备ID: ${selectedDeviceForLog!!.id}")
                            Spacer(Modifier.height(8.dp))
                            Text("请求路径 (${paths.size}):")
                            Spacer(Modifier.height(4.dp))
                            val listState = rememberLazyListState()
                            LaunchedEffect(paths.size) {
                                if (paths.isNotEmpty()) {
                                    listState.scrollToItemAfterFrame(paths.size - 1)
                                }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.heightIn(max = 200.dp)
                            ) {
                                itemsIndexed(paths) { index, path ->
                                    Text("${index + 1} | $path", style = typography.bodySmall)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showDeviceLogDialog = false }) {
                            Text("确定")
                        }
                    }
                )
            }
        }
    }

}
