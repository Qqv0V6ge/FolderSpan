package app.filemanager.ui.state.file

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.ChunkReadableNetworkAccess
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.network.buildProtocolId
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.data.main.share.SYSTEM_SHARE_DESK_ID
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.NetworkUnsupportedException
import app.filemanager.extensions.formatDuration
import app.filemanager.extensions.formatPercent
import app.filemanager.extensions.formatSpeed
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.pathLevel
import app.filemanager.extensions.replaceLast
import app.filemanager.service.data.RenameInfo
import app.filemanager.service.file.DeviceTransportChunk
import app.filemanager.service.file.DeviceTransportPipelineConfig
import app.filemanager.service.file.calculateDeviceTransportChunkCount
import app.filemanager.service.file.runDeviceTransportPipeline
import app.filemanager.service.file.resolveWebRtcRpcCopyPipelineConfig
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.webrtc.client.WebRtcDeviceFileClient
import app.filemanager.ui.state.file.FileOperationType.*
import app.filemanager.ui.state.main.*
import app.filemanager.ui.theme.toColorScheme
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock

// 每个磁盘的稳定键（不包含敏感信息），用于会话内路径记忆。
internal fun buildDiskPathKey(desk: DiskBase): String = when (desk) {
    is Local -> "local"
    is Device -> "device:${desk.id}"
    is Share -> "share:${desk.protocol}:${desk.id}"
    is Network -> desk.buildProtocolId()
    else -> "disk:${desk.name}"
}

// 优先使用显式覆盖路径，其次使用记忆路径。
internal fun resolveRememberedPath(pathOverride: String?, rememberedPath: String?): String? {
    val overridePath = pathOverride?.takeIf { item -> item.isNotBlank() }
    return overridePath ?: rememberedPath?.takeIf { item -> item.isNotBlank() }
}

internal fun resolveSameDeskPathOverride(currentPath: String, pathOverride: String?): String? {
    val overridePath = pathOverride?.takeIf { item -> item.isNotBlank() } ?: return null
    return overridePath.takeIf { item -> item != currentPath }
}

internal fun resolveFavoriteContext(desk: DiskBase): Pair<FileProtocol, String> {
    return when (desk) {
        is Local -> FileProtocol.Local to ""
        is Device -> FileProtocol.Device to desk.id
        is Share -> FileProtocol.Share to desk.id
        is NetworkAccess -> FileProtocol.Network to desk.protocolId
        else -> FileProtocol.Local to ""
    }
}

internal suspend fun recordTransferDestinationIfNeeded(
    taskType: TaskType,
    destination: FileSimpleInfo,
    result: Result<Boolean>,
    isTaskCancelled: Boolean,
    record: suspend (FileSimpleInfo) -> Unit,
) {
    if (taskType != TaskType.Copy) return
    if (isTaskCancelled) return
    if (result.isFailure || !result.getOrDefault(false)) return
    if (!supportsRecentTracking(destination)) return
    record(destination)
}

private fun Device.usesWebRtcFileTransport(): Boolean {
    return host.isEmpty() && fileClient != null
}

private fun resolveDeviceRelayPipelineConfig(device: Device): DeviceTransportPipelineConfig {
    return if (device.usesWebRtcFileTransport()) {
        resolveWebRtcRpcCopyPipelineConfig()
    } else {
        DeviceTransportPipelineConfig(
            chunkSize = MAX_LENGTH,
            pipelineDepth = 1,
        )
    }
}

class FileState : KoinComponent {
    val taskState: TaskState by inject()
    val fileBookmarkState: FileBookmarkState by inject()
    val fileFavoriteState: FileFavoriteState by inject()
    private val fileRecentState: FileRecentState by inject()
    val deviceState: DeviceState by inject()
    private val networkState: NetworkState by inject()
    private val mainState: MainState by inject()
    val mainScope = MainScope()

    private val homePath = PathUtils.getHomePath().ifBlank { PathUtils.getAppPath() }

    // 每个磁盘在当前会话中的最后路径缓存。
    private val lastPathsByDisk = mutableMapOf<String, String>()

    val fileAndFolder = mutableStateListOf<FileSimpleInfo>()
    private val scrollPositions = mutableStateMapOf<String, FileScrollPosition>()

    private val _rootPath: MutableStateFlow<PathInfo> = MutableStateFlow(PathInfo("", 0, 0))
    val rootPath: StateFlow<PathInfo> = _rootPath
    private val _rootPaths: MutableStateFlow<List<PathInfo>> = MutableStateFlow(listOf(PathInfo("", 0, 0)))
    val rootPaths: StateFlow<List<PathInfo>> = _rootPaths

    init {
        PathUtils.getRootPaths().onSuccess {
            _rootPaths.value = it
            _rootPath.value = it.firstOrNull() ?: PathInfo("", 0, 0)
        }
    }

    // 更新根路径并刷新文件列表
    suspend fun updateRootPath(value: PathInfo) {
        _rootPath.value = value
        updateFileAndFolder()
    }

    private val _path: MutableStateFlow<String> = MutableStateFlow(homePath)
    val path: StateFlow<String> = _path

    // 更新当前路径并处理滚动位置缓存
    suspend fun updatePath(value: String) {
        cancelListRequestsForDesk(_deskType.value)
        val oldPath = _path.value
        if (oldPath != value) {
            val separator = _deskType.value.pathSeparator
            if (isParentPath(value, oldPath, separator)) {
                clearScrollPositionsUnder(value, separator)
            }
        }
        _path.value = value
        val pathInfo =
            _rootPaths.value
                .sortedByDescending { it.path.pathLevel() }
                .firstOrNull { value.indexOf(it.path) == 0 }
        if (pathInfo != null) {
            _rootPath.value = pathInfo
        }

        rememberPathForDesk(_deskType.value, value)
        updateFileAndFolder()
    }

    // 记录磁盘在当前会话中的最后访问路径。
    private fun rememberPathForDesk(desk: DiskBase, path: String) {
        if (path.isBlank()) return
        lastPathsByDisk[buildDiskPathKey(desk)] = path
    }

    // 获取磁盘在当前会话中的最后访问路径。
    private fun rememberedPathForDesk(desk: DiskBase): String? {
        return lastPathsByDisk[buildDiskPathKey(desk)]
    }

    // 仅用于页面列表请求的批次标识，切换时用来取消旧请求。
    private fun buildListRequestBatchId(desk: DiskBase): String {
        return "file-list:${buildDiskPathKey(desk)}"
    }

    private suspend fun cancelListRequestsForDesk(desk: DiskBase) {
        val batchId = buildListRequestBatchId(desk)
        when (desk) {
            is Device -> {
                desk.host.values.forEach { manager ->
                    runCatching { manager.cancelBatch(batchId, "取消列表请求") }
                }
            }

            is Share -> {
                runCatching { desk.clientManager.cancelBatch(batchId, "取消列表请求") }
            }

            is NetworkAccess -> {
                runCatching { desk.cancelBatch(batchId, "取消列表请求") }
            }
        }
    }

    // 记录目录滚动位置
    fun updateScrollPosition(path: String, index: Int, offset: Int) {
        scrollPositions[path] = FileScrollPosition(index, offset)
    }

    // 获取目录滚动位置
    fun getScrollPosition(path: String): FileScrollPosition? = scrollPositions[path]

    // 清理子路径的滚动位置缓存
    private fun clearScrollPositionsUnder(parentPath: String, separator: String) {
        if (scrollPositions.isEmpty()) return
        val normalizedParent = normalizePath(parentPath, separator)
        val prefix = if (normalizedParent == separator) normalizedParent else normalizedParent + separator
        val keysToRemove = scrollPositions.keys.filter { path ->
            val normalizedPath = normalizePath(path, separator)
            normalizedPath != normalizedParent && normalizedPath.startsWith(prefix)
        }
        keysToRemove.forEach(scrollPositions::remove)
    }

    // 判断是否为父路径关系
    private fun isParentPath(parentPath: String, childPath: String, separator: String): Boolean {
        val normalizedParent = normalizePath(parentPath, separator)
        val normalizedChild = normalizePath(childPath, separator)
        if (normalizedParent == normalizedChild) return false
        val prefix = if (normalizedParent == separator) normalizedParent else normalizedParent + separator
        return normalizedChild.startsWith(prefix)
    }

    // 归一化路径用于比较
    private fun normalizePath(path: String, separator: String): String {
        var normalized = path.trim()
        if (normalized == separator) return separator
        while (normalized.endsWith(separator) && normalized.length > separator.length) {
            normalized = normalized.dropLast(separator.length)
        }
        return normalized
    }

    private val _deskType: MutableStateFlow<DiskBase> = MutableStateFlow(Local())
    val deskType: StateFlow<DiskBase> = _deskType

    // 切换桌面类型并刷新路径与主题
    fun updateDesk(
        protocol: FileProtocol,
        type: DiskBase,
        isRefresh: Boolean = true,
        pathOverride: String? = null
    ) {
        val previousDesk = _deskType.value
        if (previousDesk == type) {
            val overridePath = resolveSameDeskPathOverride(_path.value, pathOverride) ?: return
            if (!isRefresh) {
                _path.value = overridePath
                rememberPathForDesk(type, overridePath)
                return
            }
            mainScope.launch {
                updatePath(overridePath)
            }
            return
        }
        rememberPathForDesk(previousDesk, _path.value)
        _deskType.value = type
        if (!isRefresh) return
        mainScope.launch {
            withContext(Dispatchers.Default) {
                cancelListRequestsForDesk(previousDesk)
                fileBookmarkState.load()
                val rememberedPath = resolveRememberedPath(
                    pathOverride,
                    rememberedPathForDesk(type)
                )
                val rootPaths = getRootPaths()
                if (rootPaths.isNotEmpty()) {
                    val rootPath = if (rememberedPath != null) {
                        rootPaths.firstOrNull { item -> rememberedPath.startsWith(item.path) } ?: rootPaths.first()
                    } else {
                        rootPaths.first()
                    }
                    _rootPath.value = rootPath
                }

                // 如果切换到远程设备,获取并应用远程设备的主题
                if (type is Device) {
                    try {
                        val isDark = mainState.currentDarkTheme.value
                        val themeResult = when {
                            type.host.isNotEmpty() -> {
                                type.host.values.firstOrNull()?.deviceRouteClient?.getDeviceTheme(isDark)
                            }

                            type.pathClient != null || type.bookmarkClient != null || type.fileClient != null -> {
                                deviceState.getWebRtcDeviceTheme(type.id, isDark)
                            }

                            else -> null
                        }

                        if (themeResult == null) {
                            LogKit.w("远程设备 ${type.id} 当前无可用主题通道")
                            mainState.setRemoteColorScheme(null)
                        } else {
                            themeResult.onSuccess { response ->
                                val colorScheme = response.colorScheme.toColorScheme()
                                LogKit.i("获取到远程设备ColorScheme (isDark=$isDark) 并应用")
                                mainState.setRemoteColorScheme(colorScheme)
                            }.onFailure { e ->
                                LogKit.w("获取远程设备主题失败: ${e.message}", e)
                                mainState.setRemoteColorScheme(null)
                            }
                        }
                    } catch (e: Exception) {
                        LogKit.e("获取远程设备主题异常: ${e.message}", e)
                        mainState.setRemoteColorScheme(null)
                    }

                    val homeBookmark =
                        fileBookmarkState.bookmarks.firstOrNull { item -> item.type == DrawerBookmarkType.Home }
                    if (homeBookmark != null) {
                        updatePath(homeBookmark.path)
                    } else {
                        if (rootPaths.isNotEmpty()) {
                            updatePath(rootPaths.first().path)
                        }
                    }
                } else {
                    // 切换回本地设备或Share，清除远程ColorScheme
                    mainState.setRemoteColorScheme(null)
                }

                if (rememberedPath != null) {
                    updatePath(rememberedPath)
                    return@withContext
                }

                if (type is Share) {
                    updatePath("/")
                    return@withContext
                }

                if (type is NetworkAccess) {
                    val fallbackRoot = if (type is Network) type.pathSeparator else "/"
                    val rootPath = rootPaths.firstOrNull()?.path ?: fallbackRoot
                    updatePath(rootPath)
                    return@withContext
                }

                updateFileAndFolder()
            }
        }
    }

    // 加载状态
    private val _isLoading: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    // 错误信息
    private val _exception: MutableStateFlow<Throwable?> = MutableStateFlow(null)
    val exception: StateFlow<Throwable?> = _exception

    // 获取指定路径下的文件与文件夹
    suspend fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> path.getFileAndFolder()
                is Device -> desk.paths.getList(path, batchId = buildListRequestBatchId(desk))
                is Share -> {
                    if (desk.protocol == ShareProtocol.System) {
                        when {
                            path == "/" -> "content://".getFileAndFolder()
                            path.startsWith("content://") -> path.getFileAndFolder()
                            else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                        }
                    } else {
                        desk.getFileList(path, batchId = buildListRequestBatchId(desk))
                    }
                }

                is NetworkAccess -> desk.getList(path, batchId = buildListRequestBatchId(desk))
                else -> Result.failure(EmptyDataException())
            }
        }
    }

    // 刷新当前路径的文件列表
    suspend fun updateFileAndFolder() {
        cancelListRequestsForDesk(_deskType.value)
        _isLoading.value = true
        _exception.value = null
        fileAndFolder.clear()

        try {
            val fileAndFolderResult = getFileAndFolder(_path.value)
            if (fileAndFolderResult.isSuccess) {
                val files = fileAndFolderResult.getOrNull() ?: emptyList()
                fileAndFolder.addAll(files)

                mainScope.launch {
                    val (protocol, protocolId) = resolveFavoriteContext(_deskType.value)
                    runCatching {
                        fileFavoriteState.loadFavoritesForCurrentFiles(
                            protocol,
                            protocolId,
                            files.map { item -> item.path }
                        )
                    }
                }

                if (files.isEmpty() && (_deskType.value is Share || _deskType.value is NetworkAccess)) {
                    _exception.value = EmptyDataException()
                }
            }

            if (fileAndFolderResult.isFailure) {
                val error = fileAndFolderResult.exceptionOrNull()
                if (error !is CancellationException) {
                    _exception.value = error
                }
            }
        } catch (e: Throwable) {
            if (e !is CancellationException) {
                _exception.value = e
            }
        } finally {
            _isLoading.value = false
        }
    }

    // 获取当前桌面的根路径列表
    suspend fun getRootPaths(): List<PathInfo> {
        val roots = withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> PathUtils.getRootPaths().getOrDefault(listOf())
                is Device -> desk.paths.getRootPaths().getOrDefault(listOf())
                is Share -> listOf(PathInfo("/", 0L, 0L))
                is NetworkAccess -> desk.getRootPaths()
                else -> listOf()
            }
        }
        _rootPaths.value = roots
        return roots
    }

    // 获取文件详细信息
    suspend fun getFileInfo(path: String): Result<FileInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.getFileInfo(path)
                is Device -> desk.files.getInfo(path)
                is Share -> if (desk.protocol == ShareProtocol.System) {
                    when {
                        path == "/" -> Result.success(
                            FileInfo.pathFileInfo("/").copy(
                                protocol = FileProtocol.Share,
                                protocolId = SYSTEM_SHARE_DESK_ID
                            )
                        )

                        path.startsWith("content://") -> FileUtils.getFileInfo(path)
                        else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                    }
                } else Result.failure(Exception("获取失败"))

                else -> Result.failure(Exception("获取失败"))
            }
        }
    }

    // 重命名文件或文件夹
    suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            val result = when (val desk = _deskType.value) {
                is Local -> FileUtils.rename(path, oldName, newName)
                is Device -> {
                    val renameResults = desk.files.rename(listOf(RenameInfo(path, oldName, newName)))
                    renameResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("重命名失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) }
                    )
                }

                is NetworkAccess -> desk.rename(path, oldName, newName)

                else -> Result.failure(Exception("修改失败"))
            }
            if (result.getOrNull() == true) {
                updateFileAndFolder()
            }
            result
        }
    }

    // 创建文件夹
    suspend fun createFolder(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.createFolder("$path${PathUtils.getPathSeparator()}$name")
                is Device -> {
                    val createResults = desk.files.createFolders(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("创建文件夹失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) }
                    )
                }

                is NetworkAccess -> desk.createFolder(path, name)

                else -> Result.failure(Exception("创建文件夹失败"))
            }
        }
    }

    // 创建文件
    suspend fun createFile(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.createFile("$path${PathUtils.getPathSeparator()}$name")
                is Device -> {
                    val createResults = desk.files.createFiles(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("创建文件失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) }
                    )
                }

                is NetworkAccess -> desk.createFile(path, name)

                else -> Result.failure(Exception("创建文件失败"))
            }
        }
    }

    // 提交并执行删除任务
    fun deleteFile(task: Task, deleteFileSimpleInfo: FileSimpleInfo) {
        LogKit.i("开始删除文件: ${deleteFileSimpleInfo.path}")

        val work: suspend () -> Unit = taskRun@{
            // 处理取消并刷新列表
            suspend fun handleCancellation(): Boolean {
                if (!taskState.isTaskCancelled(task.key)) return false
                LogKit.i("删除任务已取消: ${deleteFileSimpleInfo.path}")
                taskState.updateStatus(task, StatusEnum.FAILURE)
                taskState.clearSignals(task.key)
                updateFileAndFolder()
                return true
            }

            // 校验任务暂停/取消状态
            suspend fun ensureRunning(): Boolean {
                if (!taskState.awaitIfPaused(task.key)) {
                    handleCancellation()
                    return false
                }
                if (taskState.isTaskCancelled(task.key)) {
                    handleCancellation()
                    return false
                }
                return true
            }

            fun shouldSkipDirectory(
                path: String,
                separator: String,
                failedPaths: Set<String>
            ): Boolean {
                if (failedPaths.isEmpty()) return false
                val normalizedPath = normalizePath(path, separator)
                val prefix = if (normalizedPath == separator) normalizedPath else normalizedPath + separator
                return failedPaths.any { failed ->
                    val normalizedFailed = normalizePath(failed, separator)
                    normalizedFailed == normalizedPath || normalizedFailed.startsWith(prefix)
                }
            }

            val fileInfos = mutableListOf<FileSimpleInfo>()
            var successCount = 0
            var failureCount = 0
            var progressMax = 0
            val retryStage = if (task.taskType == TaskType.Move) {
                TaskRetryStage.DELETE_SOURCE
            } else {
                TaskRetryStage.DELETE
            }

            // 删除失败的文件
            val deleteFailureFilePaths = mutableSetOf<String>()

            fun recordDeleteFailure(
                file: FileSimpleInfo,
                message: String,
                fallback: String = "删除失败",
            ) {
                taskState.recordRetryFailure(
                    task = task,
                    entry = buildDeleteRetryEntry(task.taskType, file, retryStage),
                    message = message,
                    fallback = fallback,
                )
            }

            fun recordSkippedDirectoryFailure(file: FileSimpleInfo) {
                recordDeleteFailure(file, "子项删除失败", "子项删除失败")
            }

            try {
                when (val desk = _deskType.value) {
                    is Local -> {
                        // 执行本地删除逻辑
                        // 执行远程批量删除逻辑
                        suspend fun deleteFileInternal(
                            file: FileSimpleInfo,
                            onFailure: () -> Unit
                        ) {
                            taskState.putResult(
                                task,
                                "",
                                file.path,
                            )
                            val deleteFile = withContext(Dispatchers.Default) {
                                FileUtils.deleteFile(file.path)
                            }
                            if (deleteFile.isSuccess && deleteFile.getOrNull() == true) {
                                successCount++
                            } else {
                                failureCount++
                                onFailure()
                                LogKit.e("删除失败: ${file.path}", deleteFile.exceptionOrNull())
                                recordDeleteFailure(file, deleteFile.exceptionOrNull()?.message ?: "")
                            }
                            taskState.putValue(
                                task,
                                "progressCur",
                                successCount.toString()
                            )
                        }

                        LogKit.d("本地删除模式")
                        if (deleteFileSimpleInfo.isDirectory) {
                            withContext(Dispatchers.Default) {
                                taskState.putResult(
                                    task,
                                    "",
                                    "正在获取需要删除的数据",
                                )

                                PathUtils.traverse(deleteFileSimpleInfo.path).collect { item ->
                                    if (!ensureRunning()) throw CancellationException("task cancelled")
                                    if (item.isSuccess) {
                                        val list = (item.getOrNull() ?: emptyList())
                                        progressMax += list.size
                                        taskState.putValue(task, "progressMax", progressMax.toString())

                                        for ((isDir, list) in list.groupBy { item -> item.isDirectory }) {
                                            if (isDir) {
                                                fileInfos.addAll(list)
                                            } else {
                                                for (file in list) {
                                                    if (!ensureRunning()) throw CancellationException("task cancelled")
                                                    deleteFileInternal(
                                                        file = file,
                                                        onFailure = {
                                                            deleteFailureFilePaths.add(
                                                                file.path.replaceLast(
                                                                    "${desk.pathSeparator}${file.name}",
                                                                    ""
                                                                )
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (item.isFailure) {
                                        val failure = item.exceptionOrNull() ?: Exception("读取失败")
                                        recordDeleteFailure(
                                            deleteFileSimpleInfo,
                                            failure.message ?: "读取失败",
                                            "读取失败"
                                        )
                                    }
                                }
                            }
                            // traverse() 只会返回子项，补上目录本身（最后删除）
                            if (fileInfos.none { item -> item.path == deleteFileSimpleInfo.path }) {
                                fileInfos.add(deleteFileSimpleInfo)
                                progressMax++
                            }
                        } else {
                            fileInfos.add(deleteFileSimpleInfo)
                            progressMax++
                        }
                        if (!ensureRunning()) return@taskRun

                        LogKit.d("找到 $progressMax 个文件/文件夹待删除")
                        taskState.putValue(task, "progressMax", progressMax.toString())

                        if (!ensureRunning()) return@taskRun

                        if (fileInfos.size == 1) {
                            val target = fileInfos.first()
                            if (!ensureRunning()) return@taskRun
                            val deleteFile = FileUtils.deleteFile(target.path)
                            if (deleteFile.isSuccess && deleteFile.getOrNull() == true) {
                                LogKit.i("删除成功: ${target.path}")
                                taskState.delete(task)
                            } else {
                                LogKit.e("删除失败: ${target.path}", deleteFile.exceptionOrNull())
                                failureCount++
                                taskState.updateStatus(task, StatusEnum.FAILURE)
                                recordDeleteFailure(target, deleteFile.exceptionOrNull()?.message ?: "")
                            }
                            updateFileAndFolder()
                            return@taskRun
                        }

                        val sortedFiles = fileInfos
                            .sortedWith(compareBy<FileSimpleInfo> { item -> item.isDirectory }
                                .thenByDescending { item -> item.path.pathLevel() })

                        for (file in sortedFiles) {
                            if (!ensureRunning()) return@taskRun
                            if (file.isDirectory && shouldSkipDirectory(
                                    file.path,
                                    desk.pathSeparator,
                                    deleteFailureFilePaths
                                )
                            ) {
                                failureCount++
                                recordSkippedDirectoryFailure(file)
                                continue
                            }
                            deleteFileInternal(
                                file = file,
                                onFailure = { deleteFailureFilePaths.add(file.path) }
                            )
                        }

                        val isFinish = progressMax == successCount && failureCount == 0
                        LogKit.i("本地删除完成: 成功=$successCount, 失败=$failureCount, 结果=$isFinish")
                        if (isFinish) {
                            taskState.delete(task)
                        } else {
                            taskState.updateStatus(task, StatusEnum.FAILURE)
                        }
                        updateFileAndFolder()
                        return@taskRun
                    }

                    is Device -> {
                        LogKit.d("远程设备删除模式: ${desk.name}")
                        taskState.updateProtocol(task, FileProtocol.Device)
                        taskState.updateProtocolId(task, desk.id)

                        suspend fun deleteFileInternal(
                            files: List<FileSimpleInfo>,
                            onFailure: (FileSimpleInfo) -> Unit
                        ) {
                            if (files.isEmpty()) return
                            if (!ensureRunning()) throw CancellationException("task cancelled")
                            taskState.putResult(
                                task,
                                "",
                                files.first().path,
                            )
                            val deleteResults = withContext(Dispatchers.Default) {
                                desk.files.delete(files.map { item -> item.path })
                            }
                            if (deleteResults.isSuccess) {
                                val results = deleteResults.getOrDefault(listOf())
                                files.forEachIndexed { index, file ->
                                    if (!ensureRunning()) throw CancellationException("task cancelled")
                                    if (results.getOrNull(index)?.getOrDefault(false) == true) {
                                        successCount++
                                    } else {
                                        onFailure(file)
                                        failureCount++
                                        LogKit.e("远程设备删除失败: ${file.path}")
                                        recordDeleteFailure(
                                            file,
                                            results.getOrNull(index)?.exceptionOrNull()?.message.orEmpty(),
                                        )
                                    }
                                }
                                if (results.size > files.size) {
                                    for (index in files.size until results.size) {
                                        if (!ensureRunning()) throw CancellationException("task cancelled")
                                        if (results[index].getOrDefault(false)) {
                                            successCount++
                                        } else {
                                            failureCount++
                                        }
                                    }
                                }
                            } else {
                                files.forEach { file ->
                                    if (!ensureRunning()) throw CancellationException("task cancelled")
                                    onFailure(file)
                                    LogKit.e("远程设备删除失败: ${file.path}")
                                    recordDeleteFailure(file, deleteResults.exceptionOrNull()?.message.orEmpty())
                                }
                                failureCount += files.size
                            }
                            taskState.putValue(
                                task,
                                "progressCur",
                                successCount.toString()
                            )
                        }

                        if (deleteFileSimpleInfo.isDirectory) {
                            coroutineScope {
                                taskState.putResult(
                                    task,
                                    "",
                                    "正在获取需要删除的数据",
                                )
                                withContext(Dispatchers.Default) {
                                    desk.paths.traverse(deleteFileSimpleInfo.path)
                                        .collect { result: Result<List<FileSimpleInfo>> ->
                                            if (!ensureRunning()) throw CancellationException("task cancelled")
                                            if (result.isSuccess) {
                                                val list = (result.getOrNull() ?: emptyList())
                                                progressMax += list.size
                                                taskState.putValue(task, "progressMax", progressMax.toString())

                                                for ((isDir, list) in list.groupBy { item -> item.isDirectory }) {
                                                    if (isDir) {
                                                        fileInfos.addAll(list)
                                                    } else {
                                                        for (chunk in list.chunked(50)) {
                                                            deleteFileInternal(
                                                                files = chunk,
                                                                onFailure = { file ->
                                                                    deleteFailureFilePaths.add(
                                                                        file.path.replaceLast(
                                                                            "${desk.pathSeparator}${file.name}",
                                                                            ""
                                                                        )
                                                                    )
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            if (result.isFailure) {
                                                val failure = result.exceptionOrNull() ?: Exception("遍历失败")
                                                recordDeleteFailure(
                                                    deleteFileSimpleInfo,
                                                    failure.message ?: "遍历失败",
                                                    "遍历失败"
                                                )
                                            }
                                        }
                                }
                            }
                            // traverse() 只会返回子项，补上目录本身（最后删除）
                            if (fileInfos.none { item -> item.path == deleteFileSimpleInfo.path }) {
                                fileInfos.add(deleteFileSimpleInfo)
                                progressMax++
                            }
                        } else {
                            fileInfos.add(deleteFileSimpleInfo)
                            progressMax++
                        }
                        if (!ensureRunning()) return@taskRun

                        LogKit.d("远程设备找到 $progressMax 个文件/文件夹待删除")
                        taskState.putValue(task, "progressMax", progressMax.toString())

                        if (!ensureRunning()) return@taskRun

                        if (fileInfos.size == 1) {
                            val target = fileInfos.first()
                            LogKit.d("远程设备单文件删除: ${target.path}")
                            if (!ensureRunning()) return@taskRun
                            val deleteResults = desk.files.delete(listOf(target.path))
                            val result = deleteResults.fold(
                                onSuccess = { results ->
                                    results.firstOrNull() ?: Result.failure(Exception("删除失败"))
                                },
                                onFailure = { throwable -> Result.failure(throwable) }
                            )

                            if (result.isSuccess) {
                                LogKit.i("远程设备删除成功: ${target.path}")
                                taskState.delete(task)
                            } else {
                                LogKit.e("远程设备删除失败: ${target.path}", result.exceptionOrNull())
                                recordDeleteFailure(target, result.exceptionOrNull()?.message.orEmpty())
                                taskState.updateStatus(task, StatusEnum.FAILURE)
                            }
                            updateFileAndFolder()
                            return@taskRun
                        }

                        val sortedFiles = fileInfos
                            .sortedWith(compareBy<FileSimpleInfo> { item -> item.isDirectory }
                                .thenByDescending { item -> item.path.pathLevel() })

                        for (chunk in sortedFiles.chunked(50)) {
                            val filter = chunk.filter { file ->
                                !(file.isDirectory && shouldSkipDirectory(
                                    file.path,
                                    desk.pathSeparator,
                                    deleteFailureFilePaths
                                ))
                            }
                            chunk.filter { file ->
                                file.isDirectory && shouldSkipDirectory(
                                    file.path,
                                    desk.pathSeparator,
                                    deleteFailureFilePaths
                                )
                            }.forEach { file ->
                                failureCount++
                                recordSkippedDirectoryFailure(file)
                            }
                            if (filter.isEmpty()) continue
                            deleteFileInternal(
                                files = filter,
                                onFailure = { file ->
                                    deleteFailureFilePaths.add(file.path)
                                }
                            )
                        }

                        val isSuccess = progressMax == successCount && failureCount == 0
                        LogKit.i("远程设备删除完成: 成功=$successCount, 失败=$failureCount, 结果=$isSuccess")
                        if (isSuccess) {
                            taskState.delete(task)
                        } else {
                            taskState.updateStatus(task, StatusEnum.FAILURE)
                        }
                        updateFileAndFolder()
                        return@taskRun
                    }

                    is NetworkAccess -> {
                        LogKit.d("网络删除模式: ${(desk as? Network)?.name ?: "Network"}")
                        taskState.updateProtocol(task, FileProtocol.Network)
                        taskState.updateProtocolId(task, desk.protocolId)
                        val separator = if (desk is Network) desk.pathSeparator else "/"

                        suspend fun deleteFileInternal(
                            file: FileSimpleInfo,
                            onFailure: () -> Unit
                        ) {
                            if (!ensureRunning()) throw CancellationException("task cancelled")
                            taskState.putResult(task, "", file.path)
                            val deleteResult = desk.delete(file.path, file.isDirectory)
                            if (deleteResult.isSuccess && deleteResult.getOrDefault(false)) {
                                successCount++
                            } else {
                                failureCount++
                                onFailure()
                                LogKit.e("网络删除失败: ${file.path}", deleteResult.exceptionOrNull())
                                recordDeleteFailure(file, deleteResult.exceptionOrNull()?.message ?: "")
                            }
                            taskState.putValue(task, "progressCur", successCount.toString())
                        }

                        if (deleteFileSimpleInfo.isDirectory) {
                            taskState.putResult(task, "", "正在获取需要删除的数据")
                            withContext(Dispatchers.Default) {
                                desk.traverse(deleteFileSimpleInfo.path).collect { result ->
                                    if (!ensureRunning()) throw CancellationException("task cancelled")
                                    if (result.isSuccess) {
                                        val list = result.getOrNull() ?: emptyList()
                                        progressMax += list.size
                                        taskState.putValue(task, "progressMax", progressMax.toString())
                                        for ((isDir, list) in list.groupBy { item -> item.isDirectory }) {
                                            if (isDir) {
                                                fileInfos.addAll(list)
                                            } else {
                                                for (file in list) {
                                                    deleteFileInternal(
                                                        file = file,
                                                        onFailure = {
                                                            deleteFailureFilePaths.add(
                                                                file.path.replaceLast(
                                                                    "$separator${file.name}",
                                                                    ""
                                                                )
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        val failure = result.exceptionOrNull() ?: Exception("读取失败")
                                        recordDeleteFailure(
                                            deleteFileSimpleInfo,
                                            failure.message ?: "读取失败",
                                            "读取失败"
                                        )
                                    }
                                }
                            }
                            if (fileInfos.none { item -> item.path == deleteFileSimpleInfo.path }) {
                                fileInfos.add(deleteFileSimpleInfo)
                                progressMax++
                            }
                        } else {
                            fileInfos.add(deleteFileSimpleInfo)
                            progressMax++
                        }

                        if (!ensureRunning()) return@taskRun
                        taskState.putValue(task, "progressMax", progressMax.toString())

                        if (fileInfos.size == 1) {
                            val target = fileInfos.first()
                            val deleteResult = desk.delete(target.path, target.isDirectory)
                            if (deleteResult.isSuccess && deleteResult.getOrDefault(false)) {
                                taskState.delete(task)
                            } else {
                                recordDeleteFailure(target, deleteResult.exceptionOrNull()?.message.orEmpty())
                                taskState.updateStatus(task, StatusEnum.FAILURE)
                            }
                            updateFileAndFolder()
                            return@taskRun
                        }

                        val sortedFiles = fileInfos
                            .sortedWith(compareBy<FileSimpleInfo> { item -> item.isDirectory }
                                .thenByDescending { item -> item.path.pathLevel() })

                        for (file in sortedFiles) {
                            if (!ensureRunning()) return@taskRun
                            if (file.isDirectory && shouldSkipDirectory(
                                    file.path,
                                    separator,
                                    deleteFailureFilePaths
                                )
                            ) {
                                failureCount++
                                recordSkippedDirectoryFailure(file)
                                continue
                            }
                            deleteFileInternal(file, onFailure = { deleteFailureFilePaths.add(file.path) })
                        }

                        val isSuccess = progressMax == successCount && failureCount == 0
                        if (isSuccess) {
                            taskState.delete(task)
                        } else {
                            taskState.updateStatus(task, StatusEnum.FAILURE)
                        }
                        updateFileAndFolder()
                        return@taskRun
                    }

                    else -> {
                        LogKit.e("删除失败: 不支持的磁盘类型")
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                        return@taskRun
                    }
                }
            } finally {
                taskState.clearSignals(task.key)
            }
        }

        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) { work() }
    }

    init {
        mainScope.launch {
            withContext(Dispatchers.Default) {
                // 预热根路径，避免依赖 AppBar 首项进入可见区后才初始化 rootPath。
                getRootPaths()
                updateFileAndFolder()
            }
        }
    }


    // 执行复制任务（本地/远程/共享）
    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")

        // 校验任务暂停/取消状态
        suspend fun ensureRunningOrThrow() {
            if (!taskState.awaitIfPaused(task.key)) {
                throw cancellation
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw cancellation
            }
        }

        return try {
            ensureRunningOrThrow()
            val result = withContext(Dispatchers.Default) {
                // Share/Network -> Local 必须先于通用 DirectToLocal 命中，
                // 否则会错误走本地文件复制实现，远程保存大文件时会失败。
                val copyRoute = resolveCopyRoute(
                    srcProtocol = srcFileSimpleInfo.protocol,
                    destProtocol = destFileSimpleInfo.protocol,
                    srcProtocolId = srcFileSimpleInfo.protocolId
                )
                LogKit.d(
                    "复制开始: task=${task.key}, route=$copyRoute, " +
                            "src=${srcFileSimpleInfo.protocol}:${srcFileSimpleInfo.protocolId}:${srcFileSimpleInfo.path}, " +
                            "dest=${destFileSimpleInfo.protocol}:${destFileSimpleInfo.protocolId}:${destFileSimpleInfo.path}"
                )
                when (copyRoute) {
                    CopyRoute.LocalToLocal,
                    CopyRoute.DirectToLocal,
                    CopyRoute.SystemShareToLocal -> {
                        srcFileSimpleInfo.copyTo(task, destFileSimpleInfo.path, taskState)
                    }

                    CopyRoute.DeviceRoute -> {
                        ensureRunningOrThrow()
                        val device = when {
                            srcFileSimpleInfo.protocol == FileProtocol.Device ->
                                resolveDevice(_deskType.value, srcFileSimpleInfo.protocolId)

                            destFileSimpleInfo.protocol == FileProtocol.Device ->
                                resolveDevice(_deskType.value, destFileSimpleInfo.protocolId)

                            else -> null
                        }
                        if (device == null) {
                            val currentDeskDeviceId = (_deskType.value as? Device)?.id.orEmpty()
                            val knownDevices =
                                deviceState.devices.joinToString(prefix = "[", postfix = "]") { item -> item.id }
                            val knownSocketDevices =
                                deviceState.socketDevices.joinToString(prefix = "[", postfix = "]") { item ->
                                    "${item.id}:${item.transportType}:${item.connectType}"
                                }
                            LogKit.w(
                                "设备复制未找到设备: task=${task.key}, " +
                                        "src=${srcFileSimpleInfo.protocol}:${srcFileSimpleInfo.protocolId}:${srcFileSimpleInfo.path}, " +
                                        "dest=${destFileSimpleInfo.protocol}:${destFileSimpleInfo.protocolId}:${destFileSimpleInfo.path}, " +
                                        "currentDeskDeviceId=$currentDeskDeviceId, " +
                                        "knownDevices=$knownDevices, " +
                                        "knownSocketDevices=$knownSocketDevices"
                            )
                        }
                        val copyResult = device?.files?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
                            ?: Result.failure(EmptyDataException())
                        if (copyResult.isFailure) {
                            LogKit.e(
                                "设备复制失败: task=${task.key}, deviceId=${device?.id ?: ""}, " +
                                        "src=${srcFileSimpleInfo.path}, dest=${destFileSimpleInfo.path}",
                                copyResult.exceptionOrNull()
                            )
                        }
                        copyResult
                    }

                    CopyRoute.ShareToLocal -> {
                        ensureRunningOrThrow()
                        val share: Share =
                            deviceState.shares.firstOrNull { item -> item.id == srcFileSimpleInfo.protocolId }
                                ?: return@withContext Result.failure(
                                    EmptyDataException()
                                )
                        share.copyTo(
                            task = task,
                            srcFileSimpleInfo = srcFileSimpleInfo,
                            destFileSimpleInfo = destFileSimpleInfo
                        )
                    }

                    CopyRoute.NetworkToLocal -> {
                        ensureRunningOrThrow()
                        val networkAccess = when (val desk = _deskType.value) {
                            is NetworkAccess -> if (
                                srcFileSimpleInfo.protocolId.isBlank() ||
                                desk.protocolId == srcFileSimpleInfo.protocolId
                            ) desk else null

                            else -> null
                        } ?: networkState.networks
                            .firstOrNull { item -> item.protocolId == srcFileSimpleInfo.protocolId }
                        networkAccess?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
                            ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.LocalToNetwork -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = destFileSimpleInfo.protocolId,
                        )
                        networkAccess?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
                            ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.NetworkToDevice -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = srcFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        val device = resolveDevice(
                            preferredDesk = _deskType.value,
                            deviceId = destFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToDevice(
                            task = task,
                            source = srcFileSimpleInfo,
                            destination = destFileSimpleInfo,
                            networkAccess = networkAccess,
                            device = device,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.DeviceToNetwork -> {
                        ensureRunningOrThrow()
                        val device = resolveDevice(
                            preferredDesk = _deskType.value,
                            deviceId = srcFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        val networkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = destFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        copyDeviceToNetwork(
                            task = task,
                            source = srcFileSimpleInfo,
                            destination = destFileSimpleInfo,
                            device = device,
                            networkAccess = networkAccess,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.NetworkToNetwork -> {
                        ensureRunningOrThrow()
                        val sourceNetworkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = srcFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        val targetNetworkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = destFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToNetwork(
                            task = task,
                            source = srcFileSimpleInfo,
                            destination = destFileSimpleInfo,
                            sourceNetworkAccess = sourceNetworkAccess,
                            targetNetworkAccess = targetNetworkAccess,
                        )
                    }

                    CopyRoute.Unsupported -> Result.failure(Exception("不支持复制"))
                }
            }
            if (result.isFailure && result.exceptionOrNull() is CancellationException) throw cancellation
            if (taskState.isTaskCancelled(task.key)) throw cancellation
            recordTransferDestinationIfNeeded(
                taskType = task.taskType,
                destination = destFileSimpleInfo,
                result = result,
                isTaskCancelled = false,
                record = fileRecentState::record,
            )
            result
        } catch (cancel: CancellationException) {
            val message = taskState.resolveTaskFailureMessage(
                task = task,
                preferredPath = destFileSimpleInfo.path,
                error = cancel,
                fallback = "任务已取消",
            )
            taskState.putResult(task, destFileSimpleInfo.path, message)
            taskState.updateStatus(task, StatusEnum.FAILURE)
            taskState.clearSignals(task.key)
            Result.failure(cancel)
        } catch (error: Exception) {
            LogKit.e(
                "复制执行异常: task=${task.key}, " +
                    "src=${srcFileSimpleInfo.protocol}:${srcFileSimpleInfo.protocolId}:${srcFileSimpleInfo.path}, " +
                    "dest=${destFileSimpleInfo.protocol}:${destFileSimpleInfo.protocolId}:${destFileSimpleInfo.path}",
                error,
            )
            Result.failure(error)
        }
    }

    /**
     * 在不切换当前 UI 磁盘上下文的情况下，执行跨端复制。
     * 用于同步任务场景：来源/目标端点由调用方显式提供。
     */
    suspend fun runCopyAcrossEndpoints(
        task: Task,
        src: FileSimpleInfo,
        dest: FileSimpleInfo,
        sourceDesk: DiskBase,
        targetDesk: DiskBase,
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")

        suspend fun ensureRunningOrThrow() {
            if (!taskState.awaitIfPaused(task.key)) {
                throw cancellation
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw cancellation
            }
        }

        return try {
            ensureRunningOrThrow()
            val result = withContext(Dispatchers.Default) {
                // 跨端同步与普通复制复用同一套路由规则，避免两处逻辑再次分叉。
                when (
                    resolveCopyRoute(
                        srcProtocol = src.protocol,
                        destProtocol = dest.protocol,
                        srcProtocolId = src.protocolId
                    )
                ) {
                    CopyRoute.LocalToLocal,
                    CopyRoute.DirectToLocal,
                    CopyRoute.SystemShareToLocal -> {
                        src.copyTo(task, dest.path, taskState)
                    }

                    CopyRoute.DeviceRoute -> {
                        ensureRunningOrThrow()
                        val device: Device? = when {
                            src.protocol == FileProtocol.Device -> {
                                resolveDevice(sourceDesk, src.protocolId)
                            }

                            dest.protocol == FileProtocol.Device -> {
                                resolveDevice(targetDesk, dest.protocolId)
                            }

                            else -> null
                        }
                        device?.files?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.ShareToLocal -> {
                        ensureRunningOrThrow()
                        val share: Share =
                            deviceState.shares.firstOrNull { item -> item.id == src.protocolId }
                                ?: return@withContext Result.failure(EmptyDataException())
                        share.copyTo(task = task, srcFileSimpleInfo = src, destFileSimpleInfo = dest)
                    }

                    CopyRoute.NetworkToLocal -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                        networkAccess?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.LocalToNetwork -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                        networkAccess?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.NetworkToDevice -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        val device = resolveDevice(targetDesk, dest.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToDevice(
                            task = task,
                            source = src,
                            destination = dest,
                            networkAccess = networkAccess,
                            device = device,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.DeviceToNetwork -> {
                        ensureRunningOrThrow()
                        val device = resolveDevice(sourceDesk, src.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        val networkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        copyDeviceToNetwork(
                            task = task,
                            source = src,
                            destination = dest,
                            device = device,
                            networkAccess = networkAccess,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.NetworkToNetwork -> {
                        ensureRunningOrThrow()
                        val sourceNetworkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        val targetNetworkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToNetwork(
                            task = task,
                            source = src,
                            destination = dest,
                            sourceNetworkAccess = sourceNetworkAccess,
                            targetNetworkAccess = targetNetworkAccess,
                        )
                    }

                    CopyRoute.Unsupported -> Result.failure(Exception("不支持复制"))
                }
            }
            if (result.isFailure && result.exceptionOrNull() is CancellationException) throw cancellation
            if (taskState.isTaskCancelled(task.key)) throw cancellation
            recordTransferDestinationIfNeeded(
                taskType = task.taskType,
                destination = dest,
                result = result,
                isTaskCancelled = false,
                record = fileRecentState::record,
            )
            result
        } catch (cancel: CancellationException) {
            val message = taskState.resolveTaskFailureMessage(
                task = task,
                preferredPath = dest.path,
                error = cancel,
                fallback = "任务已取消",
            )
            taskState.putResult(task, dest.path, message)
            taskState.updateStatus(task, StatusEnum.FAILURE)
            taskState.clearSignals(task.key)
            Result.failure(cancel)
        } catch (error: Exception) {
            LogKit.e(
                "跨端复制执行异常: task=${task.key}, " +
                    "src=${src.protocol}:${src.protocolId}:${src.path}, " +
                    "dest=${dest.protocol}:${dest.protocolId}:${dest.path}",
                error,
            )
            Result.failure(error)
        }
    }

    fun retryFailedTask(task: Task) {
        val latestTask = taskState.getTask(task.key) ?: task
        val failedEntries = taskState.getFailedRetryEntries(latestTask)
            .sortedWith(
                compareBy<TaskRetryEntry> {
                    when (it.stage) {
                        TaskRetryStage.COPY -> 0
                        TaskRetryStage.DELETE_SOURCE -> 1
                        TaskRetryStage.DELETE -> 2
                    }
                }.thenBy { it.resultPath }
            )
        if (failedEntries.isEmpty()) return

        taskState.clearSignals(latestTask.key)
        taskState.updateStatus(latestTask, StatusEnum.LOADING)
        taskState.putValue(latestTask, "progressMax", failedEntries.size.toString())
        taskState.putValue(latestTask, "progressCur", "0")
        taskState.putValue(latestTask, "path", failedEntries.first().resultPath)
        taskState.resetRetryEntries(latestTask, failedEntries.map { item -> item.entryKey })

        val currentTask = taskState.getTask(latestTask.key) ?: latestTask.withStatus(StatusEnum.LOADING)
        val resultKeysToClear = currentTask.result.keys.toList()
        resultKeysToClear.forEach { key ->
            taskState.removeResult(currentTask, key)
        }

        taskState.registerTaskHandler(currentTask) {
            try {
                var processed = 0
                failedEntries.forEach { entry ->
                    val latest = taskState.getTask(currentTask.key) ?: currentTask
                    taskState.putValue(latest, "path", entry.resultPath)
                    val result = when (entry.stage) {
                        TaskRetryStage.COPY -> retryCopyEntry(latest, entry)
                        TaskRetryStage.DELETE,
                        TaskRetryStage.DELETE_SOURCE -> retryDeleteEntry(latest, entry)
                    }
                    if (result.isSuccess && result.getOrDefault(false)) {
                        taskState.recordRetrySuccess(latest, entry)
                    } else {
                        val fallback = when (entry.stage) {
                            TaskRetryStage.COPY -> if (entry.isDirectory) "文件夹创建失败" else "复制失败"
                            TaskRetryStage.DELETE -> "删除失败"
                            TaskRetryStage.DELETE_SOURCE -> "删除失败"
                        }
                        taskState.recordRetryFailure(
                            latest,
                            entry,
                            result.exceptionOrNull().toTaskFailureMessage(fallback),
                            fallback,
                        )
                    }
                    processed++
                    taskState.putValue(latest, "progressCur", processed.toString())
                }

                val remaining = taskState.getFailedRetryEntries(currentTask)
                if (remaining.isEmpty()) {
                    taskState.delete(currentTask)
                } else {
                    taskState.updateStatus(currentTask, StatusEnum.FAILURE)
                    val first = remaining.first()
                    val summary = buildBatchTaskFailureMessage(
                        operation = when (currentTask.taskType) {
                            TaskType.Copy -> "复制"
                            TaskType.Move -> "移动"
                            TaskType.Delete -> "删除"
                        },
                        failureCount = remaining.size,
                        firstFailedPath = first.resultPath,
                        firstError = taskState.getMeaningfulResult(currentTask, first.resultPath),
                    )
                    taskState.putResult(
                        currentTask,
                        first.resultPath,
                        taskState.getMeaningfulResult(currentTask, first.resultPath) ?: summary
                    )
                }
            } finally {
                taskState.clearSignals(currentTask.key)
            }
        }
    }

    private suspend fun retryCopyEntry(
        task: Task,
        entry: TaskRetryEntry,
    ): Result<Boolean> {
        val src = buildRetryFileSimpleInfo(
            path = entry.srcPath,
            protocol = entry.srcProtocol,
            protocolId = entry.srcProtocolId,
            isDirectory = entry.isDirectory,
            size = entry.size,
        )
        val dest = buildRetryFileSimpleInfo(
            path = entry.destPath,
            protocol = entry.destProtocol,
            protocolId = entry.destProtocolId,
            isDirectory = entry.isDirectory,
            size = entry.size,
        )
        val sourceDesk = resolveDeskForProtocol(entry.srcProtocol, entry.srcProtocolId)
            ?: return Result.failure(resolveMissingEndpointError(entry.srcProtocol, true))
        val targetDesk = resolveDeskForProtocol(entry.destProtocol, entry.destProtocolId)
            ?: return Result.failure(resolveMissingEndpointError(entry.destProtocol, false))
        return runCopyAcrossEndpoints(task, src, dest, sourceDesk, targetDesk)
    }

    private suspend fun retryDeleteEntry(
        task: Task,
        entry: TaskRetryEntry,
    ): Result<Boolean> {
        suspend fun ensureRunning() {
            if (!taskState.awaitIfPaused(task.key)) {
                throw CancellationException("任务已取消")
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw CancellationException("任务已取消")
            }
        }

        ensureRunning()
        return when (entry.srcProtocol) {
            FileProtocol.Local -> runCatching {
                if (entry.isDirectory) {
                    PathUtils.deleteDirectory(entry.srcPath)
                    true
                } else {
                    FileUtils.deleteFile(entry.srcPath).getOrElse { failure -> throw failure }
                }
            }.fold(
                onSuccess = { Result.success(it) },
                onFailure = { failure -> Result.failure(failure) }
            )

            FileProtocol.Device -> {
                val device = resolveDevice(_deskType.value, entry.srcProtocolId)
                    ?: return Result.failure(DeviceEndpointUnavailableException("来源设备已断开连接"))
                if (entry.isDirectory) {
                    device.paths.deleteDirectory(entry.srcPath)
                } else {
                    device.files.delete(listOf(entry.srcPath)).fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("删除失败"))
                        },
                        onFailure = { failure -> Result.failure(failure) }
                    )
                }
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(_deskType.value, entry.srcProtocolId)
                    ?: return Result.failure(TaskEndpointUnavailableException("来源网络已断开连接"))
                networkAccess.delete(entry.srcPath, entry.isDirectory)
            }

            else -> Result.failure(Exception("删除失败"))
        }
    }

    private fun resolveDeskForProtocol(
        protocol: FileProtocol,
        protocolId: String,
    ): DiskBase? {
        return when (protocol) {
            FileProtocol.Local -> Local()
            FileProtocol.Device -> resolveDevice(_deskType.value, protocolId)
            FileProtocol.Share -> {
                if (protocolId == SYSTEM_SHARE_DESK_ID) Local()
                else deviceState.shares.firstOrNull { item -> item.id == protocolId }
            }

            FileProtocol.Network -> resolveNetworkAccess(_deskType.value, protocolId) as? DiskBase
        }
    }

    private fun resolveMissingEndpointError(
        protocol: FileProtocol,
        isSource: Boolean,
    ): Throwable {
        val label = if (isSource) "来源" else "目标"
        return when (protocol) {
            FileProtocol.Device -> DeviceEndpointUnavailableException("${label}设备已断开连接")
            FileProtocol.Share -> ShareSessionUnavailableException("${label}共享会话已失效")
            FileProtocol.Network -> TaskEndpointUnavailableException("${label}网络已断开连接")
            FileProtocol.Local -> Exception("${label}路径不可用")
        }
    }

    private fun resolveNetworkAccess(
        preferredDesk: DiskBase?,
        protocolId: String,
    ): NetworkAccess? {
        if (preferredDesk is NetworkAccess && (protocolId.isBlank() || preferredDesk.protocolId == protocolId)) {
            return preferredDesk
        }
        return networkState.networks.firstOrNull { item -> item.protocolId == protocolId }
    }

    private fun resolveDevice(
        preferredDesk: DiskBase?,
        deviceId: String,
    ): Device? {
        return deviceState.resolveConnectedDevice(
            deviceId = deviceId,
            preferredDevice = preferredDesk as? Device,
        )
    }

    private fun ensureConnectedDevice(deviceId: String, label: String) {
        if (deviceId.isBlank()) return
        val isConnected = deviceState.socketDevices.any { device ->
            device.id == deviceId && device.hasActiveConnection()
        }
        if (!isConnected) {
            throw DeviceEndpointUnavailableException("${label}已断开连接")
        }
    }

    private suspend fun <T> runWithDeviceDisconnectWatcher(
        task: Task,
        deviceId: String,
        label: String,
        preferredPath: String,
        block: suspend () -> Result<T>,
    ): Result<T> = coroutineScope {
        ensureConnectedDevice(deviceId, label)
        val disconnectMessage = "${label}已断开连接"
        val watcher = launch(Dispatchers.Default) {
            while (isActive && !taskState.isTaskCancelled(task.key)) {
                val isConnected = deviceState.socketDevices.any { device ->
                    device.id == deviceId && device.hasActiveConnection()
                }
                if (!isConnected) {
                    taskState.putResult(task, preferredPath, disconnectMessage)
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                    taskState.requestCancel(task, disconnectMessage)
                    break
                }
                delay(300)
            }
        }
        try {
            block()
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun copyNetworkToDevice(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        networkAccess: NetworkAccess,
        device: Device,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean> {
        return runWithDeviceDisconnectWatcher(
            task = task,
            deviceId = device.id,
            label = "目标设备",
            preferredPath = destination.path,
        ) {
            val directResult = copyNetworkFileToDeviceDirect(
                task = task,
                source = source,
                destination = destination,
                networkAccess = networkAccess,
                device = device,
                ensureRunning = ensureRunning,
            )
            if (directResult != null) {
                return@runWithDeviceDisconnectWatcher directResult
            }
            copyViaLocalTemp(
                source = source,
                copyToTemp = { tempInfo -> networkAccess.copyTo(task, source, tempInfo) },
                copyFromTemp = { tempInfo -> device.files.copyTo(task, tempInfo, destination) }
            )
        }
    }

    private suspend fun copyNetworkToNetwork(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        sourceNetworkAccess: NetworkAccess,
        targetNetworkAccess: NetworkAccess,
    ): Result<Boolean> {
        val separator = (sourceNetworkAccess as? Network)?.pathSeparator ?: "/"
        if (
            source.isDirectory &&
            sourceNetworkAccess.protocolId == targetNetworkAccess.protocolId &&
            isParentPath(source.path, destination.path, separator)
        ) {
            return Result.failure(IllegalArgumentException("目标路径不能位于来源目录内"))
        }

        return copyViaLocalTemp(
            source = source,
            copyToTemp = { tempInfo -> sourceNetworkAccess.copyTo(task, source, tempInfo) },
            copyFromTemp = { tempInfo -> targetNetworkAccess.copyTo(task, tempInfo, destination) }
        )
    }

    private suspend fun copyDeviceToNetwork(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        device: Device,
        networkAccess: NetworkAccess,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean> {
        return runWithDeviceDisconnectWatcher(
            task = task,
            deviceId = device.id,
            label = "源设备",
            preferredPath = source.path,
        ) {
            if (source.isDirectory) {
                return@runWithDeviceDisconnectWatcher copyViaLocalTemp(
                    source = source,
                    copyToTemp = { tempInfo -> device.files.copyTo(task, source, tempInfo) },
                    copyFromTemp = { tempInfo -> networkAccess.copyTo(task, tempInfo, destination) }
                )
            }

            val tempPath = buildSyncTempPath(source.name)
            val tempInfo = buildSyncTempInfo(source, tempPath)
            try {
                val stageResult = stageDeviceFileToLocalForNetworkUpload(
                    task = task,
                    source = source,
                    displayPath = destination.path,
                    tempInfo = tempInfo,
                    device = device,
                    ensureRunning = ensureRunning,
                )
                if (stageResult.isFailure || !stageResult.getOrDefault(false)) {
                    return@runWithDeviceDisconnectWatcher stageResult
                }
                networkAccess.copyTo(task, tempInfo, destination)
            } finally {
                runCatching { FileUtils.deleteFile(tempPath) }
            }
        }
    }

    private suspend fun copyNetworkFileToDeviceDirect(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        networkAccess: NetworkAccess,
        device: Device,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean>? {
        if (source.isDirectory) {
            return null
        }
        if (device.fileClient is WebRtcDeviceFileClient) {
            return null
        }
        val chunkReadable = networkAccess as? ChunkReadableNetworkAccess ?: return null
        val fileClient = device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient
        ?: return Result.failure(EmptyDataException())
        val declaredSize = source.size.coerceAtLeast(0L)
        val pipelineConfig = resolveDeviceRelayPipelineConfig(device)
        taskState.putValue(task, "path", destination.path)

        fun ensureTargetDeviceConnected() {
            ensureConnectedDevice(device.id, "目标设备")
        }

        if (declaredSize == 0L) {
            ensureTargetDeviceConnected()
            val createResult = fileClient.createFiles(listOf(destination.path))
            return createResult.fold(
                onSuccess = { results ->
                    results.firstOrNull() ?: Result.success(false)
                },
                onFailure = { error -> Result.failure(error) }
            )
        }

        var resolvedSize = declaredSize
        var stagedBytes = 0
        var blockIndex = 0L
        var blockStartOffset = 0L
        var writtenBytes = 0L
        val startMs = Clock.System.now().toEpochMilliseconds()
        var lastLogMs = startMs
        val relayBuffer = ByteArray(pipelineConfig.chunkSize)
        val writeSemaphore = kotlinx.coroutines.sync.Semaphore(pipelineConfig.pipelineDepth)
        val writeProgressMutex = kotlinx.coroutines.sync.Mutex()
        val pendingWrites = mutableListOf<Job>()
        taskState.putValue(task, "progressCur", "0")
        taskState.putValue(task, "progressMax", totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toString())
        taskState.putResult(task, destination.path, "开始传输")

        fun updateRelayProgress(force: Boolean = false) {
            val now = Clock.System.now().toEpochMilliseconds()
            if (!force && now - lastLogMs < 1000L && writtenBytes < resolvedSize) {
                return
            }
            val elapsed = maxOf(1L, now - startMs)
            val speedBps = (writtenBytes * 1000.0) / elapsed
            val remainingBytes = (resolvedSize - writtenBytes).coerceAtLeast(0L)
            val etaMs = if (speedBps > 0) ((remainingBytes / speedBps) * 1000).toLong() else -1L
            val totalBlocks = totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize)
            val doneBlocks = ((writtenBytes + pipelineConfig.chunkSize - 1L) / pipelineConfig.chunkSize)
                .coerceIn(0L, totalBlocks.toLong())
            val resultText =
                "传输进度 ${writtenBytes.formatPercent(resolvedSize)} (${doneBlocks}/${totalBlocks}), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
            taskState.putResult(task, destination.path, resultText)
            lastLogMs = now
        }

        suspend fun flushRelayBuffer(scope: CoroutineScope): Result<Unit> {
            if (stagedBytes <= 0) return Result.success(Unit)
            ensureRunning()
            ensureTargetDeviceConnected()
            val blockBytes = stagedBytes
            val writeBlockIndex = blockIndex
            val writeStartOffset = blockStartOffset
            val writeBytes = relayBuffer.copyOf(blockBytes)
            stagedBytes = 0
            blockIndex++
            blockStartOffset += blockBytes.toLong()
            writeSemaphore.acquire()
            val writeJob = scope.launch(Dispatchers.Default) {
                try {
                    ensureRunning()
                    ensureTargetDeviceConnected()
                    val writeResult = fileClient.writeBytes(
                        fileSize = resolvedSize,
                        blockIndex = writeBlockIndex,
                        blockLength = blockBytes.toLong(),
                        path = destination.path,
                        byteArray = writeBytes,
                        startOffset = writeStartOffset,
                    )
                    if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                        throw (writeResult.exceptionOrNull() ?: Exception("写入失败"))
                    }
                    writeProgressMutex.withLock {
                        writtenBytes += blockBytes
                        val completedBlocks =
                            ((writtenBytes + pipelineConfig.chunkSize - 1L) / pipelineConfig.chunkSize)
                                .coerceAtMost(totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toLong())
                        taskState.putValue(
                            task,
                            "progressCur",
                            completedBlocks.toString()
                        )
                        updateRelayProgress()
                    }
                } finally {
                    writeSemaphore.release()
                }
            }
            pendingWrites += writeJob
            pendingWrites.removeAll { it.isCompleted }
            return Result.success(Unit)
        }

        val directResult = try {
            coroutineScope {
                chunkReadable.downloadFileByChunks(task, source) { chunk, totalBytes ->
                    ensureRunning()
                    ensureTargetDeviceConnected()
                    if (totalBytes > 0L) {
                        resolvedSize = totalBytes
                        taskState.putValue(
                            task,
                            "progressMax",
                            totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toString()
                        )
                    }
                    var chunkOffset = 0
                    while (chunkOffset < chunk.size) {
                        val copySize = minOf(pipelineConfig.chunkSize - stagedBytes, chunk.size - chunkOffset)
                        chunk.copyInto(
                            relayBuffer,
                            destinationOffset = stagedBytes,
                            startIndex = chunkOffset,
                            endIndex = chunkOffset + copySize,
                        )
                        stagedBytes += copySize
                        chunkOffset += copySize
                        if (stagedBytes == pipelineConfig.chunkSize) {
                            val flushResult = flushRelayBuffer(this)
                            if (flushResult.isFailure) {
                                return@downloadFileByChunks Result.failure(
                                    flushResult.exceptionOrNull() ?: Exception("写入失败")
                                )
                            }
                        }
                    }
                    Result.success(Unit)
                }
            }
        } catch (error: Exception) {
            Result.failure(error)
        }

        if (directResult.isFailure) {
            val error = directResult.exceptionOrNull()
            if (error is NetworkUnsupportedException) {
                return null
            }
            return Result.failure(error ?: Exception("流式中继失败"))
        }

        val finalFlush = coroutineScope { flushRelayBuffer(this) }
        if (finalFlush.isFailure) {
            return Result.failure(finalFlush.exceptionOrNull() ?: Exception("写入失败"))
        }
        pendingWrites.joinAll()
        updateRelayProgress(force = true)
        taskState.putValue(task, "progressCur", totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toString())
        taskState.removeResult(task, destination.path)
        return Result.success(true)
    }

    private suspend fun stageDeviceFileToLocalForNetworkUpload(
        task: Task,
        source: FileSimpleInfo,
        displayPath: String,
        tempInfo: FileSimpleInfo,
        device: Device,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean> {
        val fileClient = device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient
        ?: return Result.failure(EmptyDataException())
        val declaredSize = source.size.coerceAtLeast(0L)
        val pipelineConfig = resolveDeviceRelayPipelineConfig(device)
        taskState.putValue(task, "path", displayPath)

        fun ensureSourceDeviceConnected() {
            ensureConnectedDevice(device.id, "源设备")
        }

        if (declaredSize == 0L) {
            ensureSourceDeviceConnected()
            val createResult = FileUtils.createFile(tempInfo.path)
            if (createResult.isFailure || !createResult.getOrDefault(false)) {
                return Result.failure(createResult.exceptionOrNull() ?: Exception("创建临时文件失败"))
            }
            return Result.success(true)
        }

        val webRtcClient = fileClient as? WebRtcDeviceFileClient
        if (webRtcClient != null) {
            ensureRunning()
            val startMs = Clock.System.now().toEpochMilliseconds()
            val streamRequestId = "webrtc-stream:${task.key}:${source.path.hashCode()}:${tempInfo.path.hashCode()}"
            val controlMonitor = CoroutineScope(Dispatchers.Default).launch {
                var lastPaused: Boolean? = null
                while (isActive) {
                    if (taskState.isTaskCancelled(task.key)) {
                        runCatching {
                            webRtcClient.cancelTransfer(streamRequestId, "任务已取消")
                        }
                        break
                    }
                    val paused = taskState.isTaskPaused(task.key)
                    if (lastPaused != paused) {
                        if (paused) {
                            taskState.putResult(task, displayPath, "正在请求暂停传输")
                            val result = runCatching {
                                webRtcClient.pauseTransfer(streamRequestId)
                            }.getOrNull()
                            if (result?.isSuccess == true && result.getOrDefault(false)) {
                                taskState.putResult(task, displayPath, "已暂停传输")
                            } else {
                                taskState.putResult(
                                    task,
                                    displayPath,
                                    result?.exceptionOrNull()?.message ?: "暂停传输失败"
                                )
                            }
                        } else if (lastPaused != null) {
                            taskState.putResult(task, displayPath, "正在请求继续传输")
                            val result = runCatching {
                                webRtcClient.resumeTransfer(streamRequestId)
                            }.getOrNull()
                            if (result?.isSuccess == true && result.getOrDefault(false)) {
                                taskState.putResult(task, displayPath, "已恢复传输")
                            } else {
                                taskState.putResult(
                                    task,
                                    displayPath,
                                    result?.exceptionOrNull()?.message ?: "继续传输失败"
                                )
                            }
                        }
                        lastPaused = paused
                    }
                    delay(100)
                }
            }
            val result = try {
                webRtcClient.downloadRemoteFile(
                    source,
                    tempInfo.path,
                    onProgress = { transferredBytes, totalBytes ->
                        val elapsed = maxOf(1L, Clock.System.now().toEpochMilliseconds() - startMs)
                        val speedBps = (transferredBytes * 1000.0) / elapsed
                        val remainingBytes = (totalBytes - transferredBytes).coerceAtLeast(0L)
                        val etaMs = if (speedBps > 0) ((remainingBytes / speedBps) * 1000).toLong() else -1L
                        val totalBlocks = totalRelayBlocks(totalBytes, resolveWebRtcRpcCopyPipelineConfig().chunkSize)
                        val doneBlocks = if (transferredBytes <= 0L) 0 else
                            (((transferredBytes + resolveWebRtcRpcCopyPipelineConfig().chunkSize - 1L) /
                                    resolveWebRtcRpcCopyPipelineConfig().chunkSize).coerceAtMost(totalBlocks.toLong())).toInt()
                        taskState.putValue(task, "progressCur", doneBlocks.toString())
                        taskState.putValue(task, "progressMax", totalBlocks.toString())
                        taskState.putResult(
                            task,
                            displayPath,
                            "传输进度 ${transferredBytes.formatPercent(totalBytes)} (${doneBlocks}/${totalBlocks}), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
                        )
                    },
                    requestId = streamRequestId,
                )
            } finally {
                controlMonitor.cancel()
            }
            if (result.isSuccess && result.getOrDefault(false)) {
                taskState.putValue(
                    task,
                    "progressCur",
                    totalRelayBlocks(declaredSize, resolveWebRtcRpcCopyPipelineConfig().chunkSize).toString()
                )
            }
            return result
        }

        val totalBlocks = totalRelayBlocks(declaredSize, pipelineConfig.chunkSize)
        val startMs = Clock.System.now().toEpochMilliseconds()
        var lastLogMs = startMs
        taskState.putValue(task, "progressCur", "0")
        taskState.putValue(task, "progressMax", totalBlocks.toString())
        taskState.putResult(task, displayPath, "开始传输")

        fun updateStageProgress(transferredBytes: Long, completedChunks: Int, force: Boolean = false) {
            val now = Clock.System.now().toEpochMilliseconds()
            if (!force && now - lastLogMs < 1000L && transferredBytes < declaredSize) {
                return
            }
            val elapsed = maxOf(1L, now - startMs)
            val speedBps = (transferredBytes * 1000.0) / elapsed
            val remainingBytes = (declaredSize - transferredBytes).coerceAtLeast(0L)
            val etaMs = if (speedBps > 0) ((remainingBytes / speedBps) * 1000).toLong() else -1L
            val doneBlocks = completedChunks.toLong().coerceIn(0L, totalBlocks.toLong())
                .coerceIn(0L, totalBlocks.toLong())
            val resultText =
                "传输进度 ${transferredBytes.formatPercent(declaredSize)} (${doneBlocks}/${totalBlocks}), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
            taskState.putResult(task, displayPath, resultText)
            lastLogMs = now
        }

        return runDeviceTransportPipeline(
            totalBytes = declaredSize,
            config = pipelineConfig,
            readChunk = { _, startOffset, endOffset ->
                ensureRunning()
                ensureSourceDeviceConnected()
                fileClient.readBytes(source.path, startOffset, endOffset).mapCatching { bytes ->
                    val expectedBytes = (endOffset - startOffset).coerceAtLeast(0L)
                    if (bytes.size.toLong() != expectedBytes) {
                        throw IllegalStateException("读取的数据长度与请求范围不匹配")
                    }
                    bytes
                }
            },
            writeChunk = { chunk: DeviceTransportChunk ->
                ensureRunning()
                FileUtils.writeBytes(
                    path = tempInfo.path,
                    fileSize = declaredSize,
                    data = chunk.bytes,
                    offset = chunk.startOffset
                )
            },
            onChunkCommitted = { progress ->
                taskState.putValue(task, "progressCur", progress.completedChunks.toString())
                updateStageProgress(progress.transferredBytes, progress.completedChunks)
            }
        ).map {
            updateStageProgress(declaredSize, totalBlocks, force = true)
            true
        }
    }

    private fun totalRelayBlocks(totalBytes: Long, chunkSize: Int = MAX_LENGTH): Int {
        return calculateDeviceTransportChunkCount(totalBytes, chunkSize)
    }

    private suspend fun copyViaLocalTemp(
        source: FileSimpleInfo,
        copyToTemp: suspend (FileSimpleInfo) -> Result<Boolean>,
        copyFromTemp: suspend (FileSimpleInfo) -> Result<Boolean>,
    ): Result<Boolean> {
        val tempPath = buildSyncTempPath(source.name)
        val tempInfo = buildSyncTempInfo(source, tempPath)
        return try {
            val stageResult = copyToTemp(tempInfo)
            if (stageResult.isFailure || !stageResult.getOrDefault(false)) {
                return stageResult
            }
            copyFromTemp(tempInfo)
        } finally {
            runCatching { FileUtils.deleteFile(tempPath) }
        }
    }

    private fun buildSyncTempInfo(source: FileSimpleInfo, tempPath: String): FileSimpleInfo {
        return FileSimpleInfo.nullFileSimpleInfo().copy(
            name = source.name,
            description = source.description,
            isDirectory = source.isDirectory,
            isHidden = source.isHidden,
            path = tempPath,
            mineType = source.mineType,
            size = source.size,
            createdDate = source.createdDate,
            updatedDate = source.updatedDate,
            protocol = FileProtocol.Local,
            protocolId = "",
        )
    }

    private fun buildSyncTempPath(name: String): String {
        val separator = PathUtils.getPathSeparator()
        val directory = PathUtils.getCachePath().trimEnd('/', '\\') + separator + "sync-stage"
        PathUtils.createDirectoryIfNotExists(directory)
        val safeName = name.ifBlank { "sync-item" }
        return directory + separator + "${Clock.System.now().toEpochMilliseconds()}-$safeName"
    }

    // 执行复制粘贴并处理冲突
    suspend fun pasteCopyFile(
        destFileInfo: FileSimpleInfo,
        srcFiles: List<FileSimpleInfo>,
        fileOperationState: FileOperationState
    ) {
        val fileAndFolders = getFileAndFolder(destFileInfo.path).getOrDefault(listOf())

        fileOperationState.updateWarningOperationDialog(
            checkIfNameExists(
                srcFiles,
                destFileInfo,
                fileAndFolders,
                fileOperationState
            )
        )
        // 等待对话框关闭，使用 first 替代 while 循环
        fileOperationState.isWarningOperationDialog.first { item -> !item }
        if (fileOperationState.files.isEmpty()) return

        val fileOperations = mutableListOf<Pair<FileSimpleInfo, FileSimpleInfo>>()

        for (file in fileOperationState.files) {
            if (file.isConflict) {
                when (file.type) {
                    // 覆盖
                    Replace -> fileOperations.add(
                        Pair(
                            file.src,
                            file.dest
                        )
                    )
                    // 跳过
                    Jump -> {}
                    // 保留
                    Reserve -> {
                        val fileName = if (file.src.isDirectory)
                            file.src.name
                        else
                            file.src.name.replaceLast(file.src.mineType, "")

                        val fileNameRegex = "${Regex.escape(fileName)}(\\(\\d*\\))?".toRegex()

                        // 获取相同文件名
                        val files = fileAndFolders
                            .asSequence()
                            .filter { item ->
                                if (item.isDirectory) {
                                    true
                                } else {
                                    !item.isDirectory
                                }
                            }
                            .map { item ->
                                if (item.isDirectory) {
                                    item.name
                                } else {
                                    item.name.replace(item.mineType, "")
                                }
                            }
                            .map { item -> fileNameRegex.find(item) }
                            .filter { item -> item != null }
                            .map { item -> item!!.value }
                            .sortedByDescending { item -> item }
                            .toSet()

                        // 只存在一个文件
                        val size: Int
                        if (files.isEmpty() || files.size == 1) {
                            size = 1
                        } else {
                            // 存在多个文件
                            val oldSize = "\\([^()]*\\)\$".toRegex().find(files.first())!!.value
                                .replace("(", "")
                                .replace(")", "")
                            size = oldSize.toInt()
                        }

                        fileOperations.add(
                            Pair(
                                file.src,
                                file.dest.copy(
                                    path = "${destFileInfo.path}${PathUtils.getPathSeparator()}$fileName(${size + 1})${destFileInfo.mineType}"
                                )
                            )
                        )
                        continue
                    }
                }
                continue
            }

            fileOperations.add(
                Pair(
                    file.src,
                    file.dest.copy(
                        path = if (!file.src.isDirectory && !file.dest.isDirectory) {
                            file.dest.path.replaceLast(file.dest.name, file.src.name)
                        } else {
                            "${file.dest.path}${PathUtils.getPathSeparator()}${file.src.name}"
                        }
                    )
                )
            )
        }

        val tasks = fileOperations.map { operation ->
            Task(
                taskType = TaskType.Copy,
                status = StatusEnum.LOADING,
                values = mapOf("path" to operation.first.path),
                protocol = operation.first.protocol,
                protocolId = operation.first.protocolId,
            ) to operation
        }

        tasks.forEach { (task, operation) ->
            taskState.addOrUpdate(task)
            taskState.registerTaskHandler(task) {
                try {
                    val result = copyTo(task, operation.first, operation.second)
                    if (result.isSuccess && result.getOrDefault(false)) {
                        taskState.delete(task)
                        updateFileAndFolder()
                    } else {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.second.path,
                            error = result.exceptionOrNull(),
                            fallback = "文件复制失败",
                        )
                        if (!taskState.hasFailedRetryEntries(task)) {
                            taskState.recordRetryFailure(
                                task = task,
                                entry = buildCopyRetryEntry(task.taskType, operation.first, operation.second),
                                message = message,
                                fallback = "文件复制失败",
                            )
                        }
                        taskState.putResult(task, operation.second.path, message)
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                    }
                } finally {
                    taskState.clearSignals(task.key)
                }
            }
        }
    }

    // 执行移动粘贴并处理冲突
    suspend fun pasteMoveFile(
        destPath: String,
        srcFiles: List<FileSimpleInfo>,
        fileOperationState: FileOperationState
    ) {
        val destFileInfo = getFile(destPath).getOrNull() ?: return
        val fileAndFolders = getFileAndFolder(destFileInfo.path).getOrDefault(listOf())

        fileOperationState.updateWarningOperationDialog(
            checkIfNameExists(
                srcFiles,
                destFileInfo,
                fileAndFolders,
                fileOperationState
            )
        )
        // 等待对话框关闭，使用 first 替代 while 循环
        fileOperationState.isWarningOperationDialog.first { item -> !item }
        if (fileOperationState.files.isEmpty()) return

        val fileOperations = mutableListOf<Pair<FileSimpleInfo, FileSimpleInfo>>()

        for (file in fileOperationState.files) {
            if (file.isConflict) {
                when (file.type) {
                    // 覆盖
                    Replace -> fileOperations.add(
                        Pair(
                            file.src,
                            file.dest
                        )
                    )
                    // 跳过
                    Jump -> {}
                    // 保留
                    Reserve -> {
                        val fileName = if (file.src.isDirectory)
                            file.src.name
                        else
                            file.src.name.replaceLast(file.src.mineType, "")

                        val fileNameRegex = "${Regex.escape(fileName)}(\\(\\d*\\))?".toRegex()

                        // 获取相同文件名
                        val files = fileAndFolders
                            .asSequence()
                            .filter { item ->
                                if (item.isDirectory) {
                                    true
                                } else {
                                    !item.isDirectory
                                }
                            }
                            .map { item ->
                                if (item.isDirectory) {
                                    item.name
                                } else {
                                    item.name.replace(item.mineType, "")
                                }
                            }
                            .map { item -> fileNameRegex.find(item) }
                            .filter { item -> item != null }
                            .map { item -> item!!.value }
                            .sortedByDescending { item -> item }
                            .toSet()

                        // 只存在一个文件
                        val size: Int
                        if (files.isEmpty() || files.size == 1) {
                            size = 1
                        } else {
                            // 存在多个文件
                            val oldSize = "\\([^()]*\\)\$".toRegex().find(files.first())!!.value
                                .replace("(", "")
                                .replace(")", "")
                            size = oldSize.toInt()
                        }

                        fileOperations.add(
                            Pair(
                                file.src,
                                file.dest.copy(
                                    path = "${destFileInfo.path}${PathUtils.getPathSeparator()}$fileName(${size + 1})${destFileInfo.mineType}"
                                )
                            )
                        )
                        continue
                    }
                }
                continue
            }

            fileOperations.add(
                Pair(
                    file.src,
                    file.dest.copy(
                        path = if (!file.src.isDirectory && !file.dest.isDirectory) {
                            file.dest.path.replaceLast(file.dest.name, file.src.name)
                        } else {
                            "${file.dest.path}${PathUtils.getPathSeparator()}${file.src.name}"
                        }
                    )
                )
            )
        }

        val tasks = fileOperations.map { operation ->
            Task(
                taskType = TaskType.Move,
                status = StatusEnum.LOADING,
                values = mapOf("path" to operation.first.path),
                protocol = operation.first.protocol,
                protocolId = operation.first.protocolId,
            ) to operation
        }

        tasks.forEach { (task, operation) ->
            taskState.addOrUpdate(task)
            taskState.registerTaskHandler(task) {
                var shouldClearSignals = true
                try {
                    val result = copyTo(task, operation.first, operation.second)
                    if (result.isSuccess && result.getOrDefault(false)) {
                        shouldClearSignals = false
                        deleteFile(task, operation.first)
                        return@registerTaskHandler
                    } else {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.second.path,
                            error = result.exceptionOrNull(),
                            fallback = "文件移动失败",
                        )
                        if (!taskState.hasFailedRetryEntries(task)) {
                            taskState.recordRetryFailure(
                                task = task,
                                entry = buildCopyRetryEntry(task.taskType, operation.first, operation.second),
                                message = message,
                                fallback = "文件移动失败",
                            )
                        }
                        taskState.putResult(task, operation.second.path, message)
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                    }
                } finally {
                    if (shouldClearSignals) {
                        taskState.clearSignals(task.key)
                    }
                }
            }
        }
    }

    // 下载远程文件到目标目录并在完成后打开
    fun downloadRemoteFile(file: FileSimpleInfo, destDirectory: String) {
        val separator = PathUtils.getPathSeparator()
        val targetDirectory = if (destDirectory.endsWith(separator)) destDirectory else destDirectory + separator
        val targetPath = targetDirectory + file.name
        PathUtils.createDirectoryIfNotExists(destDirectory)

        val destFileInfo = FileSimpleInfo.nullFileSimpleInfo().copy(
            name = file.name,
            description = file.description,
            isDirectory = false,
            isHidden = file.isHidden,
            path = targetPath,
            mineType = file.mineType,
            size = file.size,
            createdDate = file.createdDate,
            updatedDate = file.updatedDate,
            protocol = FileProtocol.Local,
            protocolId = "",
        )
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            values = mapOf("path" to file.path),
            protocol = file.protocol,
            protocolId = file.protocolId,
        )
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            try {
                val result = copyTo(task, file, destFileInfo)
                if (result.isSuccess && result.getOrDefault(false)) {
                    taskState.delete(task)
                    FileUtils.openFile(targetPath)
                } else {
                    val message = taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = destFileInfo.path,
                        error = result.exceptionOrNull(),
                        fallback = "文件下载失败",
                    )
                    if (!taskState.hasFailedRetryEntries(task)) {
                        taskState.recordRetryFailure(
                            task = task,
                            entry = buildCopyRetryEntry(task.taskType, file, destFileInfo),
                            message = message,
                            fallback = "文件下载失败",
                        )
                    }
                    taskState.putResult(task, destFileInfo.path, message)
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                }
            } finally {
                taskState.clearSignals(task.key)
            }
        }
    }

    // 构建冲突列表并返回是否存在冲突
    private fun checkIfNameExists(
        srcFileInfos: List<FileSimpleInfo>,
        destFileInfo: FileSimpleInfo,
        fileAndFolders: List<FileSimpleInfo>,
        fileOperationState: FileOperationState,
    ): Boolean {
        val fileOperations = mutableListOf<FileOperation>()

        for (srcFileInfo in srcFileInfos) {
            // 文件夹 to 文件夹
            val isConflictFolder = srcFileInfo.isDirectory && destFileInfo.isDirectory && (
                    srcFileInfo.name == destFileInfo.name ||
                            fileAndFolders.any { item -> item.name == srcFileInfo.name }
                    )
            // 文件 to 文件夹
            val isConflictFileFolder = !srcFileInfo.isDirectory && destFileInfo.isDirectory && (
                    srcFileInfo.name == destFileInfo.name ||
                            fileAndFolders.any { item -> item.name == srcFileInfo.name }
                    )
            // 文件 to 文件
            val isConflictFile =
                !srcFileInfo.isDirectory && !destFileInfo.isDirectory && srcFileInfo.name == destFileInfo.name

            // 是否冲突
            val isConflict = isConflictFolder || isConflictFileFolder || isConflictFile

            fileOperations.add(
                FileOperation(
                    isConflict = isConflict,
                    src = srcFileInfo,
                    dest = if (isConflict)
                        fileAndFolders.first { item -> item.name == srcFileInfo.name }
                    else
                        destFileInfo,
                )
            )
        }

        fileOperationState.files.apply {
            clear()
            addAll(fileOperations)
        }
        return fileOperations.any { item -> item.isConflict }
    }

    // 遍历路径并返回文件流
    fun traversePath(path: String): Flow<Result<List<FileSimpleInfo>>> {
        return when (val desk = _deskType.value) {
            is Local -> PathUtils.traverse(path).flowOn(Dispatchers.Default)
            is Device -> desk.paths.traverse(path).flowOn(Dispatchers.Default)
            is Share -> desk.traverse(path).flowOn(Dispatchers.Default)
            is NetworkAccess -> desk.traverse(path).flowOn(Dispatchers.Default)
            else -> callbackFlow {
                trySend(Result.failure(Exception("获取失败")))
                close()
                awaitClose { }
            }
        }
    }

    // 获取指定路径的文件信息
    suspend fun getFile(path: String): Result<FileSimpleInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.getFile(path)
                is Device -> desk.files.get(path)
                is Share -> if (desk.protocol == ShareProtocol.System) {
                    when {
                        path == "/" -> Result.success(
                            FileSimpleInfo.pathFileSimpleInfo("/").withCopy(
                                protocol = FileProtocol.Share,
                                protocolId = SYSTEM_SHARE_DESK_ID
                            )
                        )

                        path.startsWith("content://") -> FileUtils.getFile(path)
                        else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                    }
                } else Result.failure(Exception("获取失败"))

                is NetworkAccess -> desk.getFile(path)
                else -> Result.failure(Exception("获取失败"))
            }
        }
    }
}

data class FileScrollPosition(
    val index: Int,
    val offset: Int
)
