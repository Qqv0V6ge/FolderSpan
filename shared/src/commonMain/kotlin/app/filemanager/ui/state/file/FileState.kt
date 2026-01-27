package app.filemanager.ui.state.file

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.*
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.pathLevel
import app.filemanager.extensions.replaceLast
import app.filemanager.service.data.RenameInfo
import app.filemanager.ui.state.file.FileOperationType.*
import app.filemanager.ui.state.main.*
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.ui.theme.toColorScheme
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

// 每个磁盘的稳定键（不包含敏感信息），用于会话内路径记忆。
internal fun buildDiskPathKey(desk: DiskBase): String = when (desk) {
    is Local -> "local"
    is Device -> "device:${desk.id}"
    is Share -> "share:${desk.id}"
    is Network -> desk.buildProtocolId()
    else -> "disk:${desk.name}"
}

// 优先使用显式覆盖路径，其次使用记忆路径。
internal fun resolveRememberedPath(pathOverride: String?, rememberedPath: String?): String? {
    val overridePath = pathOverride?.takeIf { item -> item.isNotBlank() }
    return overridePath ?: rememberedPath?.takeIf { item -> item.isNotBlank() }
}

class FileState : KoinComponent {
    val taskState: TaskState by inject()
    val fileOperationState: FileOperationState by inject()
    val fileBookmarkState: FileBookmarkState by inject()
    val fileFavoriteState: FileFavoriteState by inject()
    val deviceState: DeviceState by inject()
    private val networkState: NetworkState by inject()
    private val settingsState: SettingsState by inject()
    private val mainState: MainState by inject()
    val mainScope = MainScope()

    private val homePath = PathUtils.getHomePath().ifBlank { PathUtils.getAppPath() }
    private val fallbackRootPath = PathInfo(
        path = deriveRootPath(homePath, PathUtils.getPathSeparator()),
        totalSpace = 0L,
        freeSpace = 0L
    )

    // 每个磁盘在当前会话中的最后路径缓存。
    private val lastPathsByDisk = mutableMapOf<String, String>()

    val fileAndFolder = mutableStateListOf<FileSimpleInfo>()
    private val scrollPositions = mutableStateMapOf<String, FileScrollPosition>()

    private val _rootPath: MutableStateFlow<PathInfo> = MutableStateFlow(fallbackRootPath)
    val rootPath: StateFlow<PathInfo> = _rootPath

    // 更新根路径并刷新文件列表
    suspend fun updateRootPath(value: PathInfo) {
        _rootPath.value = value
        updateFileAndFolder()
    }

    private val _path: MutableStateFlow<String> = MutableStateFlow(homePath)
    val path: StateFlow<String> = _path

    // 更新当前路径并处理滚动位置缓存
    suspend fun updatePath(value: String) {
        println("updatePath: $value")
        cancelListRequestsForDesk(_deskType.value)
        val oldPath = _path.value
        if (oldPath != value) {
            val separator = _deskType.value.pathSeparator
            if (isParentPath(value, oldPath, separator)) {
                clearScrollPositionsUnder(value, separator)
            }
        }
        _path.value = value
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

            is ShareNetwork -> {
                runCatching { desk.cancelBatch(batchId, "取消列表请求") }
            }
        }
    }

    // 打开目标所在目录并高亮
    suspend fun openPathWithHighlight(targetPath: String) {
        val info = getFile(targetPath).getOrNull() ?: return
        val parentPath = info.path.replaceLast(info.name, "")
        applyAutoHighlight(listOf(info))
        updatePath(parentPath.ifBlank { info.path })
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

    // 由 home 路径推导根目录，避免启动时扫描所有磁盘
    private fun deriveRootPath(path: String, separator: String): String {
        if (path.isBlank()) return separator
        if (separator == "\\") {
            val normalized = path.replace("/", "\\")
            if (normalized.length >= 2 && normalized[1] == ':') {
                return normalized.substring(0, 2) + separator
            }
            if (normalized.startsWith("\\\\")) {
                val trimmed = normalized.trimStart('\\')
                val parts = trimmed.split('\\')
                if (parts.size >= 2) {
                    return "\\\\" + parts[0] + "\\" + parts[1] + separator
                }
            }
        }
        return separator
    }

    private val _isCreateFolder: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isCreateFolder: StateFlow<Boolean> = _isCreateFolder

    // 更新新建文件夹开关
    fun updateCreateFolder(value: Boolean) {
        _isCreateFolder.value = value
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

                if (type is ShareNetwork) {
                    updatePath("/")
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
                is Share -> desk.getFileList(path, batchId = buildListRequestBatchId(desk))
                is ShareNetwork -> desk.getList(path, batchId = buildListRequestBatchId(desk))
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
                    runCatching { fileFavoriteState.loadFavoritesForCurrentFiles(files.map { item -> item.path }) }
                }

                if (_autoHighlightPaths.value.isNotEmpty()) {
                    checkedFileSimpleInfo.clear()
                    checkedFileSimpleInfo.addAll(files.filter { item -> item.path in _autoHighlightPaths.value })
                }

                if (files.isEmpty() && (_deskType.value is Share || _deskType.value is ShareNetwork)) {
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

    // 判断当前根路径是否仍是启动阶段的占位值
    private fun isFallbackRootPath(current: PathInfo): Boolean {
        return current.path == fallbackRootPath.path &&
                current.totalSpace == 0L &&
                current.freeSpace == 0L
    }

    // 获取当前桌面的根路径列表
    suspend fun getRootPaths(): List<PathInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> {
                    val roots = PathUtils.getRootPaths().getOrDefault(listOf())
                    if (roots.isNotEmpty() && isFallbackRootPath(_rootPath.value)) {
                        val preferredRoot =
                            roots.firstOrNull { item -> item.path == fallbackRootPath.path } ?: roots.first()
                        _rootPath.value = preferredRoot
                    }
                    roots
                }

                is Device -> desk.paths.getRootPaths().getOrDefault(listOf())
                is Share -> listOf(PathInfo("/", 0L, 0L))
                is ShareNetwork -> desk.getRootPaths()
                else -> listOf()
            }
        }
    }

    // 获取文件详细信息
    suspend fun getFileInfo(path: String): Result<FileInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.getFileInfo(path)
                is Device -> desk.files.getInfo(path)
                else -> Result.failure(Exception("获取失败"))
            }
        }
    }

    // 重命名文件或文件夹
    suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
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

                else -> Result.failure(Exception("修改失败"))
            }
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
                updateFileAndFolder()
            }
        }
    }


    val checkedFileSimpleInfo = mutableStateListOf<FileSimpleInfo>()

    private val _autoHighlightPaths = MutableStateFlow<Set<String>>(emptySet())
    val autoHighlightPaths: StateFlow<Set<String>> = _autoHighlightPaths

    // 应用自动高亮并同步选中列表
    fun applyAutoHighlight(files: Collection<FileSimpleInfo>) {
        checkedFileSimpleInfo.clear()
        checkedFileSimpleInfo.addAll(files)
        _autoHighlightPaths.value = files.map { item -> item.path }.toSet()
    }

    // 清除自动高亮并返回是否发生清理
    fun clearAutoHighlightIfNeeded(): Boolean {
        val autoPaths = _autoHighlightPaths.value
        if (autoPaths.isEmpty()) return false
        checkedFileSimpleInfo.removeAll { item -> item.path in autoPaths }
        _autoHighlightPaths.value = emptySet()
        return true
    }

    // 清空选中项并重置高亮
    fun clearCheckedFiles() {
        checkedFileSimpleInfo.clear()
        _autoHighlightPaths.value = emptySet()
    }

    // 是否在复制文件
    private val _isPasteCopyFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isPasteCopyFile: StateFlow<Boolean> = _isPasteCopyFile

    // 标记进入复制粘贴模式
    fun copyFile() {
        _isPasteCopyFile.value = true
    }

    // 执行复制任务（本地/远程/共享）
    suspend fun copyFile(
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
                        srcFileSimpleInfo.copyToFile(task, destFileSimpleInfo.path, taskState)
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

                        if (device == null) {
                            Result.failure(EmptyDataException())
                        } else {
                            device.files.copy(task, srcFileSimpleInfo, destFileSimpleInfo)
                        }
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.SystemShare &&
                            destFileSimpleInfo.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        srcFileSimpleInfo.copyToFile(task, destFileSimpleInfo.path, taskState)
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.Share && destFileSimpleInfo.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        val share: Share =
                            deviceState.shares.firstOrNull { item -> item.id == srcFileSimpleInfo.protocolId }
                                ?: return@withContext Result.failure(
                                    EmptyDataException()
                                )
                        share.copyFile(task, srcFileSimpleInfo, destFileSimpleInfo)
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.Network && destFileSimpleInfo.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        val shareNetwork = when (val desk = _deskType.value) {
                            is ShareNetwork -> if (
                                srcFileSimpleInfo.protocolId.isBlank() ||
                                desk.buildProtocolId() == srcFileSimpleInfo.protocolId
                            ) desk else null

                            else -> null
                        } ?: networkState.networks
                            .filterIsInstance<ShareNetwork>()
                            .firstOrNull { item -> item.buildProtocolId() == srcFileSimpleInfo.protocolId }
                        if (shareNetwork == null) {
                            Result.failure(EmptyDataException())
                        } else {
                            shareNetwork.downloadFile(task, srcFileSimpleInfo, destFileSimpleInfo)
                        }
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

    // 执行复制粘贴并处理冲突
    suspend fun pasteCopyFile(destFileInfo: FileSimpleInfo, fileOperationState: FileOperationState) {
        val fileAndFolders = getFileAndFolder(destFileInfo.path).getOrDefault(listOf())

        fileOperationState.updateWarningOperationDialog(
            checkIfNameExists(
                checkedFileSimpleInfo,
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
                    val result = copyFile(task, operation.first, operation.second)
                    if (result.isSuccess && result.getOrDefault(false)) {
                        taskState.delete(task)
                        updateFileAndFolder()
                    } else {
                        val exception = result.exceptionOrNull()
                        val message = when (exception) {
                            is CancellationException -> "任务已取消"
                            else -> exception?.message ?: "文件复制失败"
                        }
                        taskState.putResult(task, operation.second.path, message)
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                    }
                } finally {
                    taskState.clearSignals(task.key)
                }
            }
        }
        cancelCopyFile()
    }

    // 取消复制粘贴状态并清理选中
    fun cancelCopyFile() {
        _isPasteCopyFile.value = false
        fileOperationState.files.clear()
        clearCheckedFiles()
    }

    // 是否在移动文件
    private val _isPasteMoveFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isPasteMoveFile: StateFlow<Boolean> = _isPasteMoveFile

    // 标记进入移动粘贴模式
    fun moveFile() {
        _isPasteMoveFile.value = true
    }

    // 执行移动粘贴并处理冲突
    suspend fun pasteMoveFile(destPath: String, fileOperationState: FileOperationState) {
        val destFileInfo = getFile(destPath).getOrNull() ?: return
        val fileAndFolders = getFileAndFolder(destFileInfo.path).getOrDefault(listOf())

        fileOperationState.updateWarningOperationDialog(
            checkIfNameExists(
                checkedFileSimpleInfo,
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
                    val result = copyFile(task, operation.first, operation.second)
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
        cancelMoveFile()
    }

    // 取消移动粘贴状态并清理选中
    fun cancelMoveFile() {
        _isPasteMoveFile.value = false
        fileOperationState.files.clear()
        clearCheckedFiles()
    }

    private val _isRenameFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isRenameFile: StateFlow<Boolean> = _isRenameFile

    // 切换重命名对话框状态
    fun updateRenameFile(status: Boolean) {
        _isRenameFile.value = status
    }

    private val _isViewFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isViewFile: StateFlow<Boolean> = _isViewFile

    // 切换查看信息对话框状态
    fun updateViewFile(status: Boolean) {
        _isViewFile.value = status
    }

    private val _isRemoteOpenConfirmDialog: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isRemoteOpenConfirmDialog: StateFlow<Boolean> = _isRemoteOpenConfirmDialog

    private val _remoteOpenFile: MutableStateFlow<FileSimpleInfo?> = MutableStateFlow(null)
    val remoteOpenFile: StateFlow<FileSimpleInfo?> = _remoteOpenFile

    private val _isDeviceDropUploadDialog: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isDeviceDropUploadDialog: StateFlow<Boolean> = _isDeviceDropUploadDialog

    private val _deviceDropUploadRequest: MutableStateFlow<DeviceDropUploadRequest?> = MutableStateFlow(null)
    val deviceDropUploadRequest: StateFlow<DeviceDropUploadRequest?> = _deviceDropUploadRequest

    private val _fileInfo: MutableStateFlow<FileSimpleInfo?> = MutableStateFlow(null)
    val fileInfo: StateFlow<FileSimpleInfo?> = _fileInfo

    // 更新当前文件信息对象
    fun updateFileInfo(data: FileSimpleInfo?) {
        _fileInfo.value = data
    }

    // 统一的文件打开入口：本地直接打开，远程走提示+下载
    fun openFile(file: FileSimpleInfo) {
        if (file.isDirectory) return
        if (_deskType.value is Local) {
            FileUtils.openFile(file.path)
            return
        }
        _remoteOpenFile.value = file
        if (settingsState.remoteOpenConfirmEnabled.value) {
            _isRemoteOpenConfirmDialog.value = true
        } else {
            _isRemoteOpenConfirmDialog.value = false
            startRemoteOpenDownload(file)
        }
    }

    // 处理远程打开确认弹窗的结果
    fun confirmRemoteOpen(dontShowAgain: Boolean, proceed: Boolean) {
        if (dontShowAgain) {
            settingsState.setRemoteOpenConfirmEnabled(false)
        }
        _isRemoteOpenConfirmDialog.value = false
        if (proceed) {
            val target = _remoteOpenFile.value
            if (target != null) {
                startRemoteOpenDownload(target)
            } else {
                clearRemoteOpenRequest()
            }
        } else {
            clearRemoteOpenRequest()
        }
    }

    // 清理远程打开请求状态
    fun clearRemoteOpenRequest() {
        _isRemoteOpenConfirmDialog.value = false
        _remoteOpenFile.value = null
    }

    fun requestDeviceDropUpload(deviceId: String, targetPath: String, sourcePaths: List<String>) {
        if (sourcePaths.isEmpty()) return
        val resolvedPath = targetPath.ifBlank { _rootPath.value.path }
        _deviceDropUploadRequest.value = DeviceDropUploadRequest(
            deviceId = deviceId,
            targetPath = resolvedPath,
            sourcePaths = sourcePaths
        )
        _isDeviceDropUploadDialog.value = true
    }

    fun confirmDeviceDropUpload(proceed: Boolean) {
        val request = _deviceDropUploadRequest.value
        _isDeviceDropUploadDialog.value = false
        _deviceDropUploadRequest.value = null
        if (!proceed || request == null) return
        mainScope.launch {
            startDeviceDropUpload(request)
        }
    }

    private suspend fun startDeviceDropUpload(request: DeviceDropUploadRequest) {
        val device = deviceState.devices.firstOrNull { item -> item.id == request.deviceId }
        if (device == null) {
            LogKit.w("文件拖拽: 设备不存在 (${request.deviceId})")
            return
        }
        val separator = device.pathSeparator.ifBlank { PathUtils.getPathSeparator() }
        val basePath = if (request.targetPath.endsWith(separator)) {
            request.targetPath
        } else {
            request.targetPath + separator
        }
        val sourceFiles = withContext(Dispatchers.Default) {
            request.sourcePaths.mapNotNull { path ->
                FileUtils.getFile(path).getOrNull()?.withCopy(
                    protocol = FileProtocol.Local,
                    protocolId = ""
                )
            }
        }
        if (sourceFiles.isEmpty()) return
        sourceFiles.forEach { src ->
            val destPath = basePath + src.name
            val dest = FileSimpleInfo.nullFileSimpleInfo().copy(
                name = src.name,
                description = src.description,
                isDirectory = src.isDirectory,
                isHidden = src.isHidden,
                path = destPath,
                mineType = src.mineType,
                size = src.size,
                createdDate = src.createdDate,
                updatedDate = src.updatedDate,
                protocol = FileProtocol.Device,
                protocolId = device.id,
            )
            val task = Task(
                taskType = TaskType.Copy,
                status = StatusEnum.LOADING,
                values = mapOf("path" to src.path),
                protocol = src.protocol,
                protocolId = src.protocolId,
            )
            taskState.addOrUpdate(task)
            taskState.registerTaskHandler(task) {
                try {
                    val result = copyFile(task, src, dest)
                    if (result.isSuccess && result.getOrDefault(false)) {
                        taskState.delete(task)
                        updateFileAndFolder()
                    } else {
                        val exception = result.exceptionOrNull()
                        val message = when (exception) {
                            is CancellationException -> "任务已取消"
                            else -> exception?.message ?: "文件复制失败"
                        }
                        taskState.putResult(task, dest.path, message)
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                    }
                } finally {
                    taskState.clearSignals(task.key)
                }
            }
        }
    }

    // 读取设置目录并启动远程下载，成功后自动打开
    private fun startRemoteOpenDownload(file: FileSimpleInfo) {
        val configuredDirectory = settingsState.remoteOpenDownloadDirectory.value.trim()
        val targetDirectory = configuredDirectory.ifBlank {
            PathUtils.getCachePath()
        }
        clearRemoteOpenRequest()
        downloadRemoteFile(file, targetDirectory)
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
                val result = copyFile(task, file, destFileInfo)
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
                is ShareNetwork -> desk.getFile(path)
                else -> Result.failure(Exception("获取失败"))
            }
        }
    }
}

data class FileScrollPosition(
    val index: Int,
    val offset: Int
)

data class DeviceDropUploadRequest(
    val deviceId: String,
    val targetPath: String,
    val sourcePaths: List<String>
)
