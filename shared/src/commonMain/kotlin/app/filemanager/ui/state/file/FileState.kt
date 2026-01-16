package app.filemanager.ui.state.file

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.Device
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.Share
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

class FileState : KoinComponent {
    val taskState: TaskState by inject()
    val fileOperationState: FileOperationState by inject()
    val fileBookmarkState: FileBookmarkState by inject()
    val fileFavoriteState: FileFavoriteState by inject()
    val deviceState: DeviceState by inject()
    private val mainState: MainState by inject()
    val mainScope = MainScope()


    val fileAndFolder = mutableStateListOf<FileSimpleInfo>()
    private val scrollPositions = mutableStateMapOf<String, FileScrollPosition>()

    private val _rootPath: MutableStateFlow<PathInfo> =
        MutableStateFlow(PathUtils.getRootPaths().getOrDefault(listOf()).first())
    val rootPath: StateFlow<PathInfo> = _rootPath
    suspend fun updateRootPath(value: PathInfo) {
        _rootPath.value = value
        updateFileAndFolder()
    }

    private val _path: MutableStateFlow<String> = MutableStateFlow(PathUtils.getHomePath())
    val path: StateFlow<String> = _path
    suspend fun updatePath(value: String) {
        val oldPath = _path.value
        if (oldPath != value) {
            val separator = _deskType.value.pathSeparator
            if (isParentPath(value, oldPath, separator)) {
                clearScrollPositionsUnder(value, separator)
            }
        }
        _path.value = value
        updateFileAndFolder()
    }

    suspend fun openPathWithHighlight(targetPath: String) {
        val info = getFile(targetPath).getOrNull() ?: return
        val parentPath = info.path.replaceLast(info.name, "")
        applyAutoHighlight(listOf(info))
        updatePath(parentPath.ifBlank { info.path })
    }

    fun updateScrollPosition(path: String, index: Int, offset: Int) {
        scrollPositions[path] = FileScrollPosition(index, offset)
    }

    fun getScrollPosition(path: String): FileScrollPosition? = scrollPositions[path]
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

    private fun isParentPath(parentPath: String, childPath: String, separator: String): Boolean {
        val normalizedParent = normalizePath(parentPath, separator)
        val normalizedChild = normalizePath(childPath, separator)
        if (normalizedParent == normalizedChild) return false
        val prefix = if (normalizedParent == separator) normalizedParent else normalizedParent + separator
        return normalizedChild.startsWith(prefix)
    }

    private fun normalizePath(path: String, separator: String): String {
        var normalized = path.trim()
        if (normalized == separator) return separator
        while (normalized.endsWith(separator) && normalized.length > separator.length) {
            normalized = normalized.dropLast(separator.length)
        }
        return normalized
    }

    private val _isCreateFolder: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isCreateFolder: StateFlow<Boolean> = _isCreateFolder
    fun updateCreateFolder(value: Boolean) {
        _isCreateFolder.value = value
    }

    private val _deskType: MutableStateFlow<DiskBase> = MutableStateFlow(Local())
    val deskType: StateFlow<DiskBase> = _deskType
    fun updateDesk(
        protocol: FileProtocol,
        type: DiskBase,
        isRefresh: Boolean = true,
        pathOverride: String? = null
    ) {
        if (_deskType.value == type) return
        _deskType.value = type
        if (!isRefresh) return
        mainScope.launch {
            withContext(Dispatchers.Default) {
                fileBookmarkState.load()
                val rootPaths = getRootPaths()
                if (rootPaths.isNotEmpty()) {
                    val rootPath = if (pathOverride != null) {
                        rootPaths.firstOrNull { pathOverride.startsWith(it.path) } ?: rootPaths.first()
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

                if (pathOverride != null) {
                    updatePath(pathOverride)
                    return@withContext
                }

                if (type is Share) {
                    updatePath("/")
                    return@withContext
                }

                val homeBookmark = fileBookmarkState.bookmarks.firstOrNull { it.type == DrawerBookmarkType.Home }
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

    suspend fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> path.getFileAndFolder()
                is Device -> desk.paths.getList(path)
                is Share -> desk.getFileList(path)
                else -> Result.failure(EmptyDataException())
            }
        }
    }

    suspend fun updateFileAndFolder() {
        _isLoading.value = true
        _exception.value = null
        fileAndFolder.clear()

        try {
            val fileAndFolderResult = getFileAndFolder(_path.value)
            if (fileAndFolderResult.isSuccess) {
                val files = fileAndFolderResult.getOrNull() ?: emptyList()
                fileAndFolder.addAll(files)

                mainScope.launch {
                    runCatching { fileFavoriteState.loadFavoritesForCurrentFiles(files.map { it.path }) }
                }

                if (_autoHighlightPaths.value.isNotEmpty()) {
                    checkedFileSimpleInfo.clear()
                    checkedFileSimpleInfo.addAll(files.filter { it.path in _autoHighlightPaths.value })
                }

                if (files.isEmpty() && _deskType.value is Share) {
                    _exception.value = EmptyDataException()
                }
            }

            if (fileAndFolderResult.isFailure) {
                _exception.value = fileAndFolderResult.exceptionOrNull()
            }
        } catch (e: Throwable) {
            _exception.value = e
        } finally {
            _isLoading.value = false
        }
    }

    suspend fun getRootPaths(): List<PathInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> PathUtils.getRootPaths().getOrDefault(listOf())
                is Device -> desk.paths.getRootPaths().getOrDefault(listOf())
                is Share -> listOf(PathInfo("/", 0L, 0L))
                else -> listOf()
            }
        }
    }

    suspend fun getFileInfo(path: String): Result<FileInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.getFileInfo(path)
                is Device -> desk.files.getInfo(path)
                else -> Result.failure(Exception("获取失败"))
            }
        }
    }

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

    fun deleteFile(task: Task, deleteFileSimpleInfo: FileSimpleInfo) {
        LogKit.i("开始删除文件: ${deleteFileSimpleInfo.path}")

        val work: suspend () -> Unit = taskRun@{
            suspend fun handleCancellation(): Boolean {
                if (!taskState.isTaskCancelled(task.key)) return false
                LogKit.i("删除任务已取消: ${deleteFileSimpleInfo.path}")
                taskState.updateStatus(task, StatusEnum.FAILURE)
                taskState.clearSignals(task.key)
                updateFileAndFolder()
                return true
            }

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

            val fileInfos = mutableListOf<FileSimpleInfo>()
            var successCount = 0
            var failureCount = 0
            var progressMax = 0

            // 删除失败的文件
            val deleteFailureFilePaths = mutableSetOf<String>()

            try {
                when (val desk = _deskType.value) {
                    is Local -> {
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

                                PathUtils.traverse(deleteFileSimpleInfo.path).collect {
                                    if (!ensureRunning()) throw CancellationException("task cancelled")
                                    if (it.isSuccess) {
                                        val list = (it.getOrNull() ?: emptyList())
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
                            if (fileInfos.none { it.path == deleteFileSimpleInfo.path }) {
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
                            .sortedWith(compareBy<FileSimpleInfo> { it.isDirectory }
                                .thenByDescending { it.path.pathLevel() })

                        for (file in sortedFiles) {
                            if (!ensureRunning()) return@taskRun
                            if (file.isDirectory && deleteFailureFilePaths.contains(file.path)) {
                                continue
                            }
                            deleteFileInternal(
                                file = file,
                                onFailure = { }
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
                                desk.files.delete(files.map { it.path })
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
                            if (fileInfos.none { it.path == deleteFileSimpleInfo.path }) {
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
                            .sortedWith(compareBy<FileSimpleInfo> { it.isDirectory }
                                .thenByDescending { it.path.pathLevel() })

                        for (chunk in sortedFiles.chunked(50)) {
                            val filter = chunk.filter { !(it.isDirectory && deleteFailureFilePaths.contains(it.path)) }
                            if (filter.isEmpty()) continue
                            deleteFileInternal(
                                files = filter,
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

    fun applyAutoHighlight(files: Collection<FileSimpleInfo>) {
        checkedFileSimpleInfo.clear()
        checkedFileSimpleInfo.addAll(files)
        _autoHighlightPaths.value = files.map { it.path }.toSet()
    }

    fun clearAutoHighlightIfNeeded(): Boolean {
        val autoPaths = _autoHighlightPaths.value
        if (autoPaths.isEmpty()) return false
        checkedFileSimpleInfo.removeAll { it.path in autoPaths }
        _autoHighlightPaths.value = emptySet()
        return true
    }

    fun clearCheckedFiles() {
        checkedFileSimpleInfo.clear()
        _autoHighlightPaths.value = emptySet()
    }

    // 是否在复制文件
    private val _isPasteCopyFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isPasteCopyFile: StateFlow<Boolean> = _isPasteCopyFile
    fun copyFile() {
        _isPasteCopyFile.value = true
    }

    suspend fun copyFile(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo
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
                when {
                    srcFileSimpleInfo.protocol == FileProtocol.Local && destFileSimpleInfo.protocol == FileProtocol.Local -> {
                        srcFileSimpleInfo.copyToFile(task, destFileSimpleInfo.path, taskState)
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.Device || destFileSimpleInfo.protocol == FileProtocol.Device -> {
                        ensureRunningOrThrow()
                        var device: Device? = null
                        if (srcFileSimpleInfo.protocol == FileProtocol.Local && destFileSimpleInfo.protocol == FileProtocol.Device) {
                            device = deviceState.devices.firstOrNull { it.id == destFileSimpleInfo.protocolId }
                        }
                        if (
                            (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Local) ||
                            (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Device)
                        ) {
                            device = deviceState.devices.firstOrNull { it.id == srcFileSimpleInfo.protocolId }
                        }

                        if (device == null) {
                            Result.failure(EmptyDataException())
                        } else {
                            device.files.copy(task, srcFileSimpleInfo, destFileSimpleInfo)
                        }
                    }

                    srcFileSimpleInfo.protocol == FileProtocol.Share && destFileSimpleInfo.protocol == FileProtocol.Local -> {
                        ensureRunningOrThrow()
                        val share: Share =
                            deviceState.shares.firstOrNull { it.id == srcFileSimpleInfo.protocolId }
                                ?: return@withContext Result.failure(
                                    EmptyDataException()
                                )
                        share.copyFile(task, srcFileSimpleInfo, destFileSimpleInfo)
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
        fileOperationState.isWarningOperationDialog.first { !it }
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
                            .filter {
                                if (it.isDirectory) {
                                    true
                                } else {
                                    !it.isDirectory
                                }
                            }
                            .map {
                                if (it.isDirectory) {
                                    it.name
                                } else {
                                    it.name.replace(it.mineType, "")
                                }
                            }
                            .map { fileNameRegex.find(it) }
                            .filter { it != null }
                            .map { it!!.value }
                            .sortedByDescending { it }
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

    fun cancelCopyFile() {
        _isPasteCopyFile.value = false
        fileOperationState.files.clear()
        clearCheckedFiles()
    }

    // 是否在移动文件
    private val _isPasteMoveFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isPasteMoveFile: StateFlow<Boolean> = _isPasteMoveFile
    fun moveFile() {
        _isPasteMoveFile.value = true
    }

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
        fileOperationState.isWarningOperationDialog.first { !it }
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
                            .filter {
                                if (it.isDirectory) {
                                    true
                                } else {
                                    !it.isDirectory
                                }
                            }
                            .map {
                                if (it.isDirectory) {
                                    it.name
                                } else {
                                    it.name.replace(it.mineType, "")
                                }
                            }
                            .map { fileNameRegex.find(it) }
                            .filter { it != null }
                            .map { it!!.value }
                            .sortedByDescending { it }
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

    fun cancelMoveFile() {
        _isPasteMoveFile.value = false
        fileOperationState.files.clear()
        clearCheckedFiles()
    }

    private val _isRenameFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isRenameFile: StateFlow<Boolean> = _isRenameFile
    fun updateRenameFile(status: Boolean) {
        _isRenameFile.value = status
    }

    private val _isViewFile: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isViewFile: StateFlow<Boolean> = _isViewFile
    fun updateViewFile(status: Boolean) {
        _isViewFile.value = status
    }

    private val _fileInfo: MutableStateFlow<FileSimpleInfo?> = MutableStateFlow(null)
    val fileInfo: StateFlow<FileSimpleInfo?> = _fileInfo
    fun updateFileInfo(data: FileSimpleInfo?) {
        _fileInfo.value = data
    }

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
                            fileAndFolders.any { it.name == srcFileInfo.name }
                    )
            // 文件 to 文件夹
            val isConflictFileFolder = !srcFileInfo.isDirectory && destFileInfo.isDirectory && (
                    srcFileInfo.name == destFileInfo.name ||
                            fileAndFolders.any { it.name == srcFileInfo.name }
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
                        fileAndFolders.first { it.name == srcFileInfo.name }
                    else
                        destFileInfo,
                )
            )
        }

        fileOperationState.files.apply {
            clear()
            addAll(fileOperations)
        }
        return fileOperations.any { it.isConflict }
    }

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

    suspend fun getFile(path: String): Result<FileSimpleInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.getFile(path)
                is Device -> desk.files.get(path)
                else -> Result.failure(Exception("获取失败"))
            }
        }
    }
}

data class FileScrollPosition(
    val index: Int,
    val offset: Int
)
