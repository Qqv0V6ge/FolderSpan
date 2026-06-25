package app.filemanager.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.Device
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskType
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * 设置 -> 开发者设置 -> 传输测试
 */
class TransferTestScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val fileState = koinInject<FileState>()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        val localSeparator = remember { PathUtils.getPathSeparator() }
        val defaultLocalTargetDirectory = remember {
            joinTransferTestPath(PathUtils.getCachePath(), "transfer-test", localSeparator)
        }
        val devices = deviceState.devices.toList()
        val selectedDeviceIds = remember { mutableStateListOf<String>() }
        val selectedDeviceIdSnapshot = selectedDeviceIds.toSet()
        val selectedDevices = devices.filter { device -> device.id in selectedDeviceIdSnapshot }

        var localSourcePaths by rememberSaveable { mutableStateOf("") }
        var remoteSourcePaths by rememberSaveable { mutableStateOf("") }
        val remoteTargetDirectories = remember { mutableStateMapOf<String, String>() }
        var localTargetDirectory by rememberSaveable { mutableStateOf(defaultLocalTargetDirectory) }
        var pendingAction by remember { mutableStateOf<TransferTestAction?>(null) }
        var isSubmitting by remember { mutableStateOf(false) }

        LaunchedEffect(devices.map { device -> device.id }) {
            selectedDeviceIds.removeAll { id -> devices.none { device -> device.id == id } }
            remoteTargetDirectories.keys.removeAll { id -> devices.none { device -> device.id == id } }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("传输测试") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionTitle("设备")
                }
                if (devices.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "暂无已连接设备",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                } else {
                    devices.forEach { device ->
                        item(key = device.id, span = { GridItemSpan(maxLineSpan) }) {
                            val checked = device.id in selectedDeviceIdSnapshot
                            ListItem(
                                headlineContent = {
                                    Text(device.name.ifBlank { device.id }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(
                                        text = "${device.type.name} · ${device.id}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingContent = {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { selected ->
                                            updateDeviceSelection(selectedDeviceIds, device.id, selected)
                                        }
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        updateDeviceSelection(selectedDeviceIds, device.id, !checked)
                                    }
                            )
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionTitle("路径")
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    TransferTextField(
                        value = localSourcePaths,
                        onValueChange = { localSourcePaths = it },
                        label = "本地源文件路径",
        supportingText = "每行一个路径，或用逗号分隔；目录会先遍历展开，并按相对路径创建目标目录。"
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    TransferTextField(
                        value = remoteSourcePaths,
                        onValueChange = { remoteSourcePaths = it },
                        label = "设备源/删除路径",
        supportingText = "每行一个远端路径，或用逗号分隔；目录会先遍历展开，并按相对路径创建本地目录。"
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionTitle("设备目标目录")
                }
                if (selectedDevices.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "选择设备后可为每台设备设置单独的复制目标目录",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                } else {
                    selectedDevices.forEach { device ->
                        item(key = "target-${device.id}", span = { GridItemSpan(maxLineSpan) }) {
                            SingleLineTextField(
                                value = remoteTargetDirectories[device.id].orEmpty(),
                                onValueChange = { value -> remoteTargetDirectories[device.id] = value },
                                label = "${device.name.ifBlank { device.id }} 目标目录",
                                supportingText = "复制本地文件到该设备时使用。"
                            )
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SingleLineTextField(
                        value = localTargetDirectory,
                        onValueChange = { localTargetDirectory = it },
                        label = "本地目标目录",
                        supportingText = "设备文件下载到本地时使用；本地删除也只删除该目录下推导出的测试目标。"
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionTitle("操作")
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Button(
                            onClick = { pendingAction = TransferTestAction.CopyLocalToDevices },
                            enabled = !isSubmitting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("复制本地文件到设备")
                        }
                        Button(
                            onClick = { pendingAction = TransferTestAction.CopyDevicesToLocal },
                            enabled = !isSubmitting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("复制设备文件到本地")
                        }
                        OutlinedButton(
                            onClick = { pendingAction = TransferTestAction.DeleteDeviceFiles },
                            enabled = !isSubmitting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("删除设备文件")
                        }
                        OutlinedButton(
                            onClick = { pendingAction = TransferTestAction.DeleteLocalTargets },
                            enabled = !isSubmitting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("删除本地测试目标")
                        }
                    }
                }
            }
        }

        pendingAction?.let { action ->
            ConfirmTransferTestDialog(
                action = action,
                selectedDeviceCount = selectedDevices.size,
                onDismiss = { pendingAction = null },
                onConfirm = {
                    pendingAction = null
                    scope.launch {
                        isSubmitting = true
                        val message = runCatching {
                            executeTransferTestAction(
                                action = action,
                                selectedDevices = selectedDevices,
                                localSourcePaths = localSourcePaths,
                                remoteSourcePaths = remoteSourcePaths,
                                remoteTargetDirectories = remoteTargetDirectories.toMap(),
                                localTargetDirectory = localTargetDirectory,
                                fileState = fileState,
                            )
                        }.getOrElse { error ->
                            error.message?.ifBlank { null } ?: "测试任务提交失败"
                        }
                        isSubmitting = false
                        snackbarHostState.showSnackbar(message)
                    }
                }
            )
        }
    }
}

private enum class TransferTestAction(
    val title: String,
    val warning: String,
) {
    CopyLocalToDevices(
        title = "复制本地文件到设备",
        warning = "将遍历本地目录，并为每个选中设备和每个展开后的条目创建复制任务。"
    ),
    CopyDevicesToLocal(
        title = "复制设备文件到本地",
        warning = "将遍历设备目录，并为每个选中设备和每个展开后的条目创建下载到本地的复制任务。"
    ),
    DeleteDeviceFiles(
        title = "删除设备文件",
        warning = "将遍历设备目录，并删除每个选中设备上的展开条目，删除后不可恢复。"
    ),
    DeleteLocalTargets(
        title = "删除本地测试目标",
        warning = "将删除本地目标目录下按设备和远端源路径推导出的测试目标，删除后不可恢复。"
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
    )
}

@Composable
private fun TransferTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supportingText: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        supportingText = { Text(supportingText) },
        minLines = 3,
        maxLines = 6,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
private fun SingleLineTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supportingText: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        supportingText = { Text(supportingText) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
private fun ConfirmTransferTestDialog(
    action: TransferTestAction,
    selectedDeviceCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(action.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(action.warning)
                Text(
                    text = "已选择 $selectedDeviceCount 台设备。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("确认")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun updateDeviceSelection(
    selectedDeviceIds: MutableList<String>,
    deviceId: String,
    selected: Boolean,
) {
    if (selected) {
        if (deviceId !in selectedDeviceIds) {
            selectedDeviceIds.add(deviceId)
        }
    } else {
        selectedDeviceIds.remove(deviceId)
    }
}

private data class TransferTraversalEntry(
    val source: FileSimpleInfo,
    val relativePath: String,
)

private suspend fun executeTransferTestAction(
    action: TransferTestAction,
    selectedDevices: List<Device>,
    localSourcePaths: String,
    remoteSourcePaths: String,
    remoteTargetDirectories: Map<String, String>,
    localTargetDirectory: String,
    fileState: FileState,
): String {
    return when (action) {
        TransferTestAction.CopyLocalToDevices -> copyLocalFilesToDevices(
            selectedDevices = selectedDevices,
            localSourcePaths = localSourcePaths,
            remoteTargetDirectories = remoteTargetDirectories,
            fileState = fileState,
        )

        TransferTestAction.CopyDevicesToLocal -> copyDeviceFilesToLocal(
            selectedDevices = selectedDevices,
            remoteSourcePaths = remoteSourcePaths,
            localTargetDirectory = localTargetDirectory,
            fileState = fileState,
        )

        TransferTestAction.DeleteDeviceFiles -> deleteDeviceFiles(
            selectedDevices = selectedDevices,
            remoteSourcePaths = remoteSourcePaths,
            fileState = fileState,
        )

        TransferTestAction.DeleteLocalTargets -> deleteLocalTargets(
            selectedDevices = selectedDevices,
            remoteSourcePaths = remoteSourcePaths,
            localTargetDirectory = localTargetDirectory,
            fileState = fileState,
        )
    }
}

private suspend fun copyLocalFilesToDevices(
    selectedDevices: List<Device>,
    localSourcePaths: String,
    remoteTargetDirectories: Map<String, String>,
    fileState: FileState,
): String {
    val devices = requireSelectedDevices(selectedDevices)
    val sourceEntries = resolveLocalSources(localSourcePaths, includeNonEmptyDirectories = true)
    val directoryEntries = sourceEntries.filter { entry -> entry.source.isDirectory }
    val fileEntries = sourceEntries.filterNot { entry -> entry.source.isDirectory }

    var count = 0
    for (device in devices) {
        val targetDirectory = requirePathValue(
            remoteTargetDirectories[device.id].orEmpty(),
            "${device.name.ifBlank { device.id }} 目标目录"
        )
        createDeviceDirectories(
            device = device,
            paths = directoryEntries.map { entry ->
                joinTransferTestPath(targetDirectory, entry.relativePath, device.pathSeparator)
            }
        )
        for (entry in fileEntries) {
            val targetPath = joinTransferTestPath(targetDirectory, entry.relativePath, device.pathSeparator)
            val destination = entry.source.withCopy(
                name = entry.source.name,
                isDirectory = entry.source.isDirectory,
                size = entry.source.size,
                path = targetPath,
                protocol = FileProtocol.Device,
                protocolId = device.id,
            )
            fileState.enqueueCopyFile(copyTask(entry.source), entry.source, destination)
            count++
        }
    }
    return "已提交 $count 个复制到设备任务"
}

private suspend fun copyDeviceFilesToLocal(
    selectedDevices: List<Device>,
    remoteSourcePaths: String,
    localTargetDirectory: String,
    fileState: FileState,
): String {
    val devices = requireSelectedDevices(selectedDevices)
    val remotePaths = requirePathList(remoteSourcePaths, "设备源路径")
    val localDirectory = requirePathValue(localTargetDirectory, "本地目标目录")
    val localSeparator = PathUtils.getPathSeparator()
    withContext(Dispatchers.Default) {
        PathUtils.createDirectoryIfNotExists(localDirectory)
    }

    val operations = mutableListOf<Pair<FileSimpleInfo, FileSimpleInfo>>()
    for (device in devices) {
        val deviceDirectory = joinTransferTestPath(
            localDirectory,
            sanitizePathSegment(device.name.ifBlank { device.id }),
            localSeparator
        )
        withContext(Dispatchers.Default) {
            PathUtils.createDirectoryIfNotExists(deviceDirectory)
        }
        val sourceEntries = resolveDeviceSources(device, remotePaths, includeNonEmptyDirectories = true)
        val directoryEntries = sourceEntries.filter { entry -> entry.source.isDirectory }
        val fileEntries = sourceEntries.filterNot { entry -> entry.source.isDirectory }
        withContext(Dispatchers.Default) {
            directoryEntries.forEach { entry ->
                PathUtils.createDirectoryIfNotExists(joinTransferTestPath(deviceDirectory, entry.relativePath, localSeparator))
            }
        }
        for (entry in fileEntries) {
            val targetPath = joinTransferTestPath(deviceDirectory, entry.relativePath, localSeparator)
            val destination = entry.source.withCopy(
                path = targetPath,
                protocol = FileProtocol.Local,
                protocolId = "",
            )
            operations.add(entry.source to destination)
        }
    }

    operations.forEach { (source, destination) ->
        fileState.enqueueCopyFile(copyTask(source), source, destination)
    }
    return "已提交 ${operations.size} 个复制到本地任务"
}

private suspend fun deleteDeviceFiles(
    selectedDevices: List<Device>,
    remoteSourcePaths: String,
    fileState: FileState,
): String {
    val devices = requireSelectedDevices(selectedDevices)
    val remotePaths = requirePathList(remoteSourcePaths, "设备删除路径")

    val targets = mutableListOf<FileSimpleInfo>()
    for (device in devices) {
        targets.addAll(
            resolveDeviceSources(device, remotePaths, includeNonEmptyDirectories = true)
                .map { entry -> entry.source }
                .sortedWith(deleteOrderComparator(device.pathSeparator))
        )
    }

    targets.forEach { target ->
        fileState.deleteFile(deleteTask(target), target)
    }
    return "已提交 ${targets.size} 个设备删除任务"
}

private suspend fun deleteLocalTargets(
    selectedDevices: List<Device>,
    remoteSourcePaths: String,
    localTargetDirectory: String,
    fileState: FileState,
): String {
    val devices = requireSelectedDevices(selectedDevices)
    val remotePaths = requirePathList(remoteSourcePaths, "设备源路径")
    val localDirectory = requirePathValue(localTargetDirectory, "本地目标目录")
    val localSeparator = PathUtils.getPathSeparator()

    val targets = mutableListOf<FileSimpleInfo>()
    for (device in devices) {
        val deviceDirectory = joinTransferTestPath(
            localDirectory,
            sanitizePathSegment(device.name.ifBlank { device.id }),
            localSeparator
        )
        val remoteEntries = resolveDeviceSources(device, remotePaths, includeNonEmptyDirectories = true)
        withContext(Dispatchers.Default) {
            for (entry in remoteEntries) {
                val localPath = joinTransferTestPath(deviceDirectory, entry.relativePath, localSeparator)
                FileUtils.getFile(localPath).getOrNull()?.let { file ->
                    targets.add(file.withCopy(protocol = FileProtocol.Local, protocolId = ""))
                }
            }
        }
    }

    if (targets.isEmpty()) {
        throw IllegalArgumentException("没有找到可删除的本地测试目标")
    }

    targets.forEach { target ->
        fileState.deleteFile(deleteTask(target), target)
    }
    return "已提交 ${targets.size} 个本地删除任务"
}

private suspend fun resolveLocalSources(
    rawPaths: String,
    includeNonEmptyDirectories: Boolean,
): List<TransferTraversalEntry> {
    val paths = requirePathList(rawPaths, "本地源路径")
    return buildList {
        for (path in paths) {
            val source = withContext(Dispatchers.Default) {
                FileUtils.getFile(path).getOrElse { error ->
                    throw IllegalArgumentException("本地文件查询失败：$path：${error.message}")
                }.withCopy(
                    protocol = FileProtocol.Local,
                    protocolId = "",
                )
            }
            addAll(expandLocalSource(source, includeNonEmptyDirectories))
        }
    }
}

private suspend fun resolveDeviceSources(
    device: Device,
    remotePaths: List<String>,
    includeNonEmptyDirectories: Boolean,
): List<TransferTraversalEntry> {
    return buildList {
        for (remotePath in remotePaths) {
            val source = device.files.get(remotePath).getOrElse { error ->
                throw IllegalArgumentException("${device.name.ifBlank { device.id }} 查询失败：$remotePath：${error.message}")
            }.withCopy(
                protocol = FileProtocol.Device,
                protocolId = device.id,
            )
            addAll(expandDeviceSource(device, source, includeNonEmptyDirectories))
        }
    }
}

private suspend fun expandLocalSource(
    source: FileSimpleInfo,
    includeNonEmptyDirectories: Boolean,
): List<TransferTraversalEntry> {
    return expandSource(
        root = source,
        separator = PathUtils.getPathSeparator(),
        includeNonEmptyDirectories = includeNonEmptyDirectories,
        listChildren = { directory ->
            withContext(Dispatchers.Default) {
                PathUtils.getFileAndFolder(directory.path).getOrElse { error ->
                    throw IllegalArgumentException("本地目录遍历失败：${directory.path}：${error.message}")
                }.map { entry ->
                    entry.withCopy(protocol = FileProtocol.Local, protocolId = "")
                }
            }
        }
    )
}

private suspend fun createDeviceDirectories(
    device: Device,
    paths: List<String>,
) {
    val distinctPaths = paths
        .map { path -> path.trim() }
        .filter { path -> path.isNotEmpty() }
        .distinct()
        .sortedBy { path -> pathDepth(path, device.pathSeparator) }
    if (distinctPaths.isEmpty()) return
    val result = device.files.createFolders(distinctPaths)
    result.getOrElse { error ->
        throw IllegalArgumentException("${device.name.ifBlank { device.id }} 创建目标目录失败：${error.message}")
    }.forEachIndexed { index, item ->
        if (item.isFailure || !item.getOrDefault(false)) {
            val path = distinctPaths.getOrElse(index) { "" }
            val message = item.exceptionOrNull()?.message ?: "创建失败"
            throw IllegalArgumentException("${device.name.ifBlank { device.id }} 创建目标目录失败：$path：$message")
        }
    }
}

private suspend fun expandDeviceSource(
    device: Device,
    source: FileSimpleInfo,
    includeNonEmptyDirectories: Boolean,
): List<TransferTraversalEntry> {
    return expandSource(
        root = source,
        separator = device.pathSeparator,
        includeNonEmptyDirectories = includeNonEmptyDirectories,
        listChildren = { directory ->
            device.paths.getList(directory.path).getOrElse { error ->
                throw IllegalArgumentException(
                    "${device.name.ifBlank { device.id }} 目录遍历失败：${directory.path}：${error.message}"
                )
            }.map { entry ->
                entry.withCopy(protocol = FileProtocol.Device, protocolId = device.id)
            }
        }
    )
}

private suspend fun expandSource(
    root: FileSimpleInfo,
    separator: String,
    includeNonEmptyDirectories: Boolean,
    listChildren: suspend (FileSimpleInfo) -> List<FileSimpleInfo>,
): List<TransferTraversalEntry> {
    val normalizedSeparator = separator.ifBlank { "/" }
    if (!root.isDirectory) {
        return listOf(TransferTraversalEntry(root, pathName(root.path, normalizedSeparator)))
    }

    val rootName = pathName(root.path, normalizedSeparator)
    val pendingDirectories = ArrayDeque<FileSimpleInfo>()
    val discovered = mutableListOf<TransferTraversalEntry>()
    val directoryEntries = mutableListOf<TransferTraversalEntry>()
    val nonEmptyDirectories = mutableSetOf<String>()

    pendingDirectories.add(root)
    while (pendingDirectories.isNotEmpty()) {
        val directory = pendingDirectories.removeFirst()
        val children = listChildren(directory)
        if (children.isNotEmpty()) {
            nonEmptyDirectories.add(normalizeTransferPath(directory.path, normalizedSeparator))
        }
        for (child in children) {
            val relativePath = joinTransferTestPath(
                rootName,
                child.path.relativePathFrom(root.path, normalizedSeparator).ifBlank { child.name },
                normalizedSeparator
            )
            val entry = TransferTraversalEntry(child, relativePath)
            if (child.isDirectory) {
                directoryEntries.add(entry)
                pendingDirectories.add(child)
            } else {
                discovered.add(entry)
            }
        }
    }

    val emptyDirectories = directoryEntries.filter { entry ->
        includeNonEmptyDirectories ||
            normalizeTransferPath(entry.source.path, normalizedSeparator) !in nonEmptyDirectories
    }
    return emptyDirectories + discovered
}

private fun requireSelectedDevices(devices: List<Device>): List<Device> {
    if (devices.isEmpty()) {
        throw IllegalArgumentException("请先选择至少一台已连接设备")
    }
    return devices
}

private fun requirePathList(raw: String, label: String): List<String> {
    val paths = raw
        .split('\n', ',')
        .map { path -> path.trim() }
        .filter { path -> path.isNotEmpty() }
        .distinct()
    if (paths.isEmpty()) {
        throw IllegalArgumentException("$label 不能为空")
    }
    return paths
}

private fun requirePathValue(path: String, label: String): String {
    val value = path.trim()
    if (value.isEmpty()) {
        throw IllegalArgumentException("$label 不能为空")
    }
    return value
}

private fun copyTask(source: FileSimpleInfo): Task {
    return Task(
        taskType = TaskType.Copy,
        status = StatusEnum.LOADING,
        values = mapOf("path" to source.path),
        protocol = source.protocol,
        protocolId = source.protocolId,
    )
}

private fun deleteTask(target: FileSimpleInfo): Task {
    return Task(
        taskType = TaskType.Delete,
        status = StatusEnum.LOADING,
        values = mapOf("path" to target.path),
        protocol = target.protocol,
        protocolId = target.protocolId,
    )
}

private fun joinTransferTestPath(
    directory: String,
    name: String,
    separator: String,
): String {
    val separatorValue = separator.ifBlank { "/" }
    val separatorChar = separatorValue.firstOrNull() ?: '/'
    val normalizedDirectory = directory.trim().trimEnd(separatorChar)
    val normalizedName = name.trim().trimStart(separatorChar)
    return if (normalizedDirectory.isBlank()) {
        separatorValue + normalizedName
    } else {
        normalizedDirectory + separatorValue + normalizedName
    }
}

private fun pathName(path: String, separator: String): String {
    val separatorChar = separator.ifBlank { "/" }.firstOrNull() ?: '/'
    val normalized = path.trim().trimEnd('/', '\\', separatorChar)
    val name = normalized.substringAfterLast('/').substringAfterLast('\\').substringAfterLast(separatorChar)
    return name.ifBlank { "transfer-test-item" }
}

private fun String.relativePathFrom(rootPath: String, separator: String): String {
    val separatorValue = separator.ifBlank { "/" }
    val separatorChar = separatorValue.firstOrNull() ?: '/'
    val normalizedRoot = rootPath.trim().trimEnd(separatorChar, '/', '\\')
    val normalizedPath = trim().trimStart(separatorChar, '/', '\\')
    val rootPrefix = normalizedRoot.trimStart(separatorChar, '/', '\\')
    return normalizedPath
        .removePrefix(rootPrefix)
        .trimStart(separatorChar, '/', '\\')
}

private fun normalizeTransferPath(path: String, separator: String): String {
    val separatorChar = separator.ifBlank { "/" }.firstOrNull() ?: '/'
    return path.trim().trimEnd(separatorChar, '/', '\\')
}

private fun deleteOrderComparator(separator: String): Comparator<FileSimpleInfo> {
    return compareByDescending<FileSimpleInfo> { file ->
        pathDepth(file.path, separator)
    }.thenByDescending { file -> file.path }
}

private fun pathDepth(path: String, separator: String): Int {
    return normalizeTransferPath(path, separator)
        .split(separator.ifBlank { "/" }.firstOrNull() ?: '/', '/', '\\')
        .count { part -> part.isNotBlank() }
}

private fun sanitizePathSegment(value: String): String {
    return value
        .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
        .ifBlank { "device" }
}
