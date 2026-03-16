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
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.network.buildProtocolId
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.data.main.share.SYSTEM_SHARE_DESK_ID
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.pathLevel
import app.filemanager.extensions.replaceLast
import app.filemanager.service.data.RenameInfo
import app.filemanager.ui.state.file.FileOperationType.*
import app.filemanager.ui.state.main.*
import app.filemanager.ui.theme.toColorScheme
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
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

internal fun resolveFavoriteContext(desk: DiskBase): Pair<FileProtocol, String> {
    return when (desk) {
        is Local -> FileProtocol.Local to ""
        is Device -> FileProtocol.Device to desk.id
        is Share -> FileProtocol.Share to desk.id
        is NetworkAccess -> FileProtocol.Network to desk.protocolId
        else -> FileProtocol.Local to ""
    }
}

class FileState : KoinComponent {
    val taskState: TaskState by inject()
    val fileBookmarkState: FileBookmarkState by inject()
    val fileFavoriteState: FileFavoriteState by inject()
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
        if (previousDesk == type) return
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
                        val httpClient = type.host.values.firstOrNull()
                        val isDark = mainState.currentDarkTheme.value
                        val themeResult = httpClient?.deviceRouteClient?.getDeviceTheme(isDark)
                        themeResult?.onSuccess { response ->
                            val colorScheme = response.colorScheme.toColorScheme()
                            LogKit.i("获取到远程设备ColorScheme (isDark=$isDark) 并应用")
                            mainState.setRemoteColorScheme(colorScheme)
                        }?.onFailure { e ->
                            LogKit.w("获取远程设备主题失败: ${e.message}")
                            mainState.setRemoteColorScheme(null)
                        }
                    } catch (e: Exception) {
                        LogKit.e("获取远程设备主题异常: ${e.message}", e)
                        mainState.setRemoteColorScheme(null)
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

                val homeBookmark =
                    fileBookmarkState.bookmarks.firstOrNull { item -> item.type == DrawerBookmarkType.Home }
                if (homeBookmark != null) {
                    updatePath(homeBookmark.path)
                } else {
                    updateFileAndFolder()
                }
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

            // 删除失败的文件
            val deleteFailureFilePaths = mutableSetOf<String>()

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
                                taskState.putResult(
                                    task,
                                    file.path,
                                    deleteFile.exceptionOrNull()?.message ?: ""
                                )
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
                                taskState.putResult(
                                    task,
                                    target.path,
                                    deleteFile.exceptionOrNull()?.message ?: ""
                                )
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
                                taskState.putResult(
                                    task,
                                    file.path,
                                    deleteResult.exceptionOrNull()?.message ?: ""
                                )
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
                when {
                    srcFileSimpleInfo.protocol == FileProtocol.Local && destFileSimpleInfo.protocol == FileProtocol.Local -> {
                        srcFileSimpleInfo.copyTo(task, destFileSimpleInfo.path, taskState)
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.Device || destFileSimpleInfo.protocol == FileProtocol.Device -> {
                        ensureRunningOrThrow()
                        var device: Device? = null
                        if (srcFileSimpleInfo.protocol == FileProtocol.Local && destFileSimpleInfo.protocol == FileProtocol.Device) {
                            device =
                                deviceState.devices.firstOrNull { item -> item.id == destFileSimpleInfo.protocolId }
                        }
                        if (
                            (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Local) ||
                            (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Device)
                        ) {
                            device = deviceState.devices.firstOrNull { item -> item.id == srcFileSimpleInfo.protocolId }
                        }

                        device?.files?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo) ?: Result.failure(
                            EmptyDataException()
                        )
                    }

                    destFileSimpleInfo.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        srcFileSimpleInfo.copyTo(task, destFileSimpleInfo.path, taskState)
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.Share &&
                            destFileSimpleInfo.protocol == FileProtocol.Local &&
                            srcFileSimpleInfo.protocolId == SYSTEM_SHARE_DESK_ID -> {
                        ensureRunningOrThrow()
                        srcFileSimpleInfo.copyTo(task, destFileSimpleInfo.path, taskState)
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.Share && destFileSimpleInfo.protocol == FileProtocol.Local -> {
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

                    srcFileSimpleInfo.protocol == FileProtocol.Network && destFileSimpleInfo.protocol == FileProtocol.Local -> {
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

                    srcFileSimpleInfo.protocol == FileProtocol.Local && destFileSimpleInfo.protocol == FileProtocol.Network -> {
                        ensureRunningOrThrow()
                        val networkAccess = when (val desk = _deskType.value) {
                            is NetworkAccess -> if (
                                destFileSimpleInfo.protocolId.isBlank() ||
                                desk.protocolId == destFileSimpleInfo.protocolId
                            ) desk else null

                            else -> null
                        } ?: networkState.networks
                            .firstOrNull { item -> item.protocolId == destFileSimpleInfo.protocolId }
                        networkAccess?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
                            ?: Result.failure(EmptyDataException())
                    }

                    else -> Result.failure(Exception("复制失败"))
                }
            }
            if (result.isFailure && result.exceptionOrNull() is CancellationException) throw cancellation
            if (taskState.isTaskCancelled(task.key)) throw cancellation
            result
        } catch (cancel: CancellationException) {
            taskState.putResult(task, destFileSimpleInfo.path, cancel.message ?: "任务已取消")
            taskState.updateStatus(task, StatusEnum.FAILURE)
            taskState.clearSignals(task.key)
            Result.failure(cancel)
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
        suspend fun resolveNetworkAccess(
            desk: DiskBase,
            protocolId: String,
        ): NetworkAccess? {
            if (desk is NetworkAccess && (protocolId.isBlank() || desk.protocolId == protocolId)) {
                return desk
            }
            return networkState.networks.firstOrNull { item -> item.protocolId == protocolId }
        }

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
                when {
                    src.protocol == FileProtocol.Local && dest.protocol == FileProtocol.Local -> {
                        src.copyTo(task, dest.path, taskState)
                    }

                    src.protocol == FileProtocol.Device || dest.protocol == FileProtocol.Device -> {
                        ensureRunningOrThrow()
                        val device: Device? = when {
                            src.protocol == FileProtocol.Device -> {
                                (sourceDesk as? Device)
                                    ?: deviceState.devices.firstOrNull { item -> item.id == src.protocolId }
                            }

                            dest.protocol == FileProtocol.Device -> {
                                (targetDesk as? Device)
                                    ?: deviceState.devices.firstOrNull { item -> item.id == dest.protocolId }
                            }

                            else -> null
                        }
                        device?.files?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    dest.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        src.copyTo(task, dest.path, taskState)
                    }

                    src.protocol == FileProtocol.Share &&
                            dest.protocol == FileProtocol.Local &&
                            src.protocolId == SYSTEM_SHARE_DESK_ID -> {
                        ensureRunningOrThrow()
                        src.copyTo(task, dest.path, taskState)
                    }

                    src.protocol == FileProtocol.Share && dest.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        val share: Share =
                            deviceState.shares.firstOrNull { item -> item.id == src.protocolId }
                                ?: return@withContext Result.failure(EmptyDataException())
                        share.copyTo(task = task, srcFileSimpleInfo = src, destFileSimpleInfo = dest)
                    }

                    src.protocol == FileProtocol.Network && dest.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                        networkAccess?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    src.protocol == FileProtocol.Local && dest.protocol == FileProtocol.Network -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                        networkAccess?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    src.protocol == FileProtocol.Network && dest.protocol == FileProtocol.Device -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        val tempPath = buildSyncTempPath(src.name)
                        val tempInfo = FileSimpleInfo.nullFileSimpleInfo().copy(
                            name = src.name,
                            description = src.description,
                            isDirectory = src.isDirectory,
                            isHidden = src.isHidden,
                            path = tempPath,
                            mineType = src.mineType,
                            size = src.size,
                            createdDate = src.createdDate,
                            updatedDate = src.updatedDate,
                            protocol = FileProtocol.Local,
                            protocolId = "",
                        )
                        val downloadResult = networkAccess.copyTo(task, src, tempInfo)
                        if (downloadResult.isFailure || !downloadResult.getOrDefault(false)) {
                            return@withContext downloadResult
                        }
                        val device: Device = (targetDesk as? Device)
                            ?: deviceState.devices.firstOrNull { item -> item.id == dest.protocolId }
                            ?: return@withContext Result.failure(EmptyDataException())
                        try {
                            device.files.copyTo(task, tempInfo, dest)
                        } finally {
                            runCatching { FileUtils.deleteFile(tempPath) }
                        }
                    }

                    src.protocol == FileProtocol.Device && dest.protocol == FileProtocol.Network -> {
                        ensureRunningOrThrow()
                        val device: Device = (sourceDesk as? Device)
                            ?: deviceState.devices.firstOrNull { item -> item.id == src.protocolId }
                            ?: return@withContext Result.failure(EmptyDataException())
                        val tempPath = buildSyncTempPath(src.name)
                        val tempInfo = FileSimpleInfo.nullFileSimpleInfo().copy(
                            name = src.name,
                            description = src.description,
                            isDirectory = src.isDirectory,
                            isHidden = src.isHidden,
                            path = tempPath,
                            mineType = src.mineType,
                            size = src.size,
                            createdDate = src.createdDate,
                            updatedDate = src.updatedDate,
                            protocol = FileProtocol.Local,
                            protocolId = "",
                        )
                        val downloadResult = device.files.copyTo(task, src, tempInfo)
                        if (downloadResult.isFailure || !downloadResult.getOrDefault(false)) {
                            return@withContext downloadResult
                        }
                        val networkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        try {
                            networkAccess.copyTo(task, tempInfo, dest)
                        } finally {
                            runCatching { FileUtils.deleteFile(tempPath) }
                        }
                    }

                    else -> Result.failure(Exception("复制失败"))
                }
            }
            if (result.isFailure && result.exceptionOrNull() is CancellationException) throw cancellation
            if (taskState.isTaskCancelled(task.key)) throw cancellation
            result
        } catch (cancel: CancellationException) {
            taskState.putResult(task, dest.path, cancel.message ?: "任务已取消")
            taskState.updateStatus(task, StatusEnum.FAILURE)
            taskState.clearSignals(task.key)
            Result.failure(cancel)
        }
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
                        val exception = result.exceptionOrNull()
                        val message = when (exception) {
                            is CancellationException -> "任务已取消"
                            else -> exception?.message?.takeIf { it.isNotBlank() }
                                ?: taskState.getMeaningfulResult(task, operation.second.path)
                                ?: "文件复制失败"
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
                        val exception = result.exceptionOrNull()
                        val message = when (exception) {
                            is CancellationException -> "任务已取消"
                            else -> exception?.message ?: "文件移动失败"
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
                    val exception = result.exceptionOrNull()
                    val message = when (exception) {
                        is CancellationException -> "任务已取消"
                        else -> exception?.message ?: "文件下载失败"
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
