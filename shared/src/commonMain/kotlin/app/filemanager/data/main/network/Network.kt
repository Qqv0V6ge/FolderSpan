package app.filemanager.data.main.network

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.DiskMenuPermission
import app.filemanager.exception.NetworkUnsupportedException
import app.filemanager.extensions.formatBytes
import app.filemanager.extensions.formatDuration
import app.filemanager.extensions.formatPercent
import app.filemanager.extensions.formatSpeed
import app.filemanager.service.network.ChunkReadableNetworkClient
import app.filemanager.service.network.NetworkClient
import app.filemanager.service.network.NetworkClientFactory
import app.filemanager.service.network.NetworkFileEntry
import app.filemanager.ui.state.main.*
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import app.filemanager.utils.withFileIoWakeLockSuspend
import io.ktor.util.date.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.math.ceil
import kotlin.math.max

private const val NETWORK_PROGRESS_BLOCK_SIZE = 1024 * 1024L
private const val NETWORK_PROGRESS_INTERVAL_MS = 1000L
private const val NETWORK_COPY_PREFETCH_QUEUE_CAPACITY = 128
private const val NETWORK_COPY_PREFETCH_FILE_WORKERS = 6

enum class NetworkProtocol {
    FTP,
    SFTP,
    SMB,
    WebDav,
    S3,
}

open class Network(
    override val name: String,
    override val pathSeparator: String,
    open val protocol: String,
    open val host: String,
    open val username: String,
    open val password: String,
    open val pinned: Boolean = false,
    open val extras: NetworkDriveExtras = NetworkDriveExtras(),
) : DiskBase(), NetworkAccess, ChunkReadableNetworkAccess, KoinComponent {
    override val menuPermission: DiskMenuPermission
        get() = when (protocol) {
            NetworkProtocol.FTP.name,
            NetworkProtocol.SFTP.name,
            NetworkProtocol.SMB.name,
            NetworkProtocol.WebDav.name,
            NetworkProtocol.S3.name -> DiskMenuPermission(
                paste = true,
                copy = true,
                move = true,
                delete = true,
                rename = true,
                setting = false,
                favorite = true,
                share = false,
                info = true,
            )
            else -> DiskMenuPermission()
        }

    protected open val client: NetworkClient by lazy { NetworkClientFactory.create(this) }
    protected open val taskState: TaskState by inject()
    override val protocolId: String
        get() = buildProtocolId()

    private fun buildFileEntry(entry: NetworkFileEntry): FileSimpleInfo {
        val mineType = if (entry.isDirectory) "" else extensionFromName(entry.name)
        return FileSimpleInfo(
            name = entry.name,
            description = "",
            isDirectory = entry.isDirectory,
            isHidden = entry.isHidden,
            path = entry.path,
            mineType = mineType,
            size = entry.size,
            createdDate = entry.createdDate,
            updatedDate = entry.updatedDate,
            protocol = FileProtocol.Network,
            protocolId = protocolId,
        )
    }

    private fun extensionFromName(name: String): String {
        val dotIndex = name.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == name.length - 1) return ""
        return name.substring(dotIndex).lowercase()
    }

    private fun joinPath(parent: String, name: String): String {
        val normalizedParent = parent.ifBlank { pathSeparator }
        return if (normalizedParent.endsWith(pathSeparator)) {
            normalizedParent + name
        } else {
            normalizedParent + pathSeparator + name
        }
    }

    private fun buildEndpoint(): String {
        val hostValue = host.trim()
        if (protocol == NetworkProtocol.SMB.name) {
            val shareName = extras.smb.share.trim()
            if (shareName.isNotBlank()) {
                return "$hostValue/$shareName"
            }
        }
        if (protocol == NetworkProtocol.S3.name) {
            val bucket = extras.s3.bucket.trim()
            if (bucket.isNotBlank()) {
                return if (hostValue.isBlank()) bucket else "$bucket@$hostValue"
            }
        }
        if (hostValue.isBlank()) return hostValue
        return hostValue
    }

    private fun updateTaskDetails(task: Task, sourcePath: String, targetPath: String) {
        taskState.putValue(task, "protocolLabel", protocol)
        val endpoint = buildEndpoint()
        if (endpoint.isNotBlank()) {
            taskState.putValue(task, "endpoint", endpoint)
        }
        if (sourcePath.isNotBlank()) {
            taskState.putValue(task, "sourcePath", sourcePath)
        }
        if (targetPath.isNotBlank()) {
            taskState.putValue(task, "targetPath", targetPath)
        }
    }

    private fun updateTaskPath(task: Task, path: String) {
        if (path.isBlank()) return
        taskState.putValue(task, "path", path)
    }

    private fun updateTaskProgress(task: Task, current: Int, total: Int) {
        taskState.putValue(task, "progressMax", total.toString())
        taskState.putValue(task, "progressCur", current.coerceAtLeast(0).toString())
    }

    private fun calculateTotalBlocks(totalBytes: Long): Int {
        if (totalBytes <= 0L) return 1
        val blocks = ceil(totalBytes / NETWORK_PROGRESS_BLOCK_SIZE.toDouble()).toLong()
        return blocks.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun calculateDoneBlocks(doneBytes: Long, totalBlocks: Int): Int {
        if (totalBlocks <= 1) return totalBlocks
        val blocks = ((doneBytes + NETWORK_PROGRESS_BLOCK_SIZE - 1) / NETWORK_PROGRESS_BLOCK_SIZE)
        return blocks.coerceIn(0L, totalBlocks.toLong()).toInt()
    }

    override suspend fun getList(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Result<List<FileSimpleInfo>> {
        return client.list(path, requestId, batchId)
            .map { list -> list.map(::buildFileEntry) }
    }

    override fun traverse(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Flow<Result<List<FileSimpleInfo>>> = flow {
        suspend fun walk(currentPath: String) {
            val listResult = getList(currentPath, requestId, batchId)
            emit(listResult)
            val entries = listResult.getOrNull() ?: return
            for (entry in entries) {
                if (entry.isDirectory) {
                    walk(entry.path)
                }
            }
        }

        walk(path)
    }

    override fun getRootPaths(): List<PathInfo> {
        return listOf(PathInfo(pathSeparator, 0L, 0L))
    }

    override fun getFile(path: String): Result<FileSimpleInfo> {
        val info = FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
            protocol = FileProtocol.Network,
            protocolId = protocolId,
        )
        return Result.success(info)
    }

    override suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> = withFileIoWakeLockSuspend(
        "networkCopy:${srcFileSimpleInfo.path}->${destFileSimpleInfo.path}"
    ) {
        val cancellation = CancellationException("任务已取消")

        fun markCopySuccess(src: FileSimpleInfo, dest: FileSimpleInfo) {
            val entry = buildCopyRetryEntry(task.taskType, src, dest)
            if (taskState.hasRetryEntry(task, entry.entryKey)) {
                taskState.recordRetrySuccess(task, entry)
            } else {
                taskState.removeResult(task, dest.path)
            }
        }

        fun markCopyFailure(
            src: FileSimpleInfo,
            dest: FileSimpleInfo,
            message: String,
            fallback: String,
        ): String {
            return taskState.recordRetryFailure(
                task = task,
                entry = buildCopyRetryEntry(task.taskType, src, dest),
                message = message,
                fallback = fallback,
            )
        }

        suspend fun ensureRunning() {
            if (!taskState.awaitIfPaused(task.key)) {
                throw cancellation
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw cancellation
            }
        }

        return try {
            when {
                srcFileSimpleInfo.protocol == FileProtocol.Local &&
                        destFileSimpleInfo.protocol == FileProtocol.Network -> {
                    updateTaskDetails(task, srcFileSimpleInfo.path, destFileSimpleInfo.path)
                    if (!srcFileSimpleInfo.isDirectory) {
                        ensureRunning()
                        val totalBytes = srcFileSimpleInfo.size.coerceAtLeast(0L)
                        val totalBlocks = calculateTotalBlocks(totalBytes)
                        updateTaskPath(task, destFileSimpleInfo.path)
                        updateTaskProgress(task, 0, totalBlocks)
                        taskState.putResult(task, destFileSimpleInfo.path, "开始上传")
                        val tracker = NetworkProgressTracker(
                            task = task,
                            destPath = destFileSimpleInfo.path,
                            totalBytes = totalBytes,
                            totalBlocks = totalBlocks,
                            taskState = taskState
                        )
                        val result = client.upload(
                            localPath = srcFileSimpleInfo.path,
                            remotePath = destFileSimpleInfo.path,
                            size = srcFileSimpleInfo.size,
                            onProgress = { doneBytes, total ->
                                if (taskState.isTaskCancelled(task.key)) {
                                    throw cancellation
                                }
                                val resolvedTotal = if (total > 0L) total else totalBytes
                                val resolvedBlocks = if (resolvedTotal > 0L) {
                                    calculateTotalBlocks(resolvedTotal)
                                } else {
                                    totalBlocks
                                }
                                val blocks = calculateDoneBlocks(doneBytes, resolvedBlocks)
                                updateTaskProgress(task, blocks, resolvedBlocks)
                                tracker.update(doneBytes, "上传进度")
                            }
                        )
                        if (result.isSuccess) {
                            updateTaskProgress(task, totalBlocks, totalBlocks)
                            tracker.update(totalBytes, "上传进度")
                            markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                        }
                        if (taskState.isTaskCancelled(task.key)) {
                            throw cancellation
                        }
                        if (result.isFailure) {
                            markCopyFailure(
                                srcFileSimpleInfo,
                                destFileSimpleInfo,
                                result.exceptionOrNull()?.message.orEmpty(),
                                "上传失败",
                            )
                        }
                        result
                    } else {
                        val localSeparator = PathUtils.getPathSeparator()
                        val srcRoot = if (srcFileSimpleInfo.path.endsWith(localSeparator)) {
                            srcFileSimpleInfo.path
                        } else {
                            srcFileSimpleInfo.path + localSeparator
                        }
                        ensureRunning()
                        taskState.putResult(task, "", "正在统计需要复制的数据")
                        var plannedEntries = 0
                        try {
                            PathUtils.traverse(srcFileSimpleInfo.path).collect { result ->
                                ensureRunning()
                                if (result.isSuccess) {
                                    plannedEntries += result.getOrDefault(emptyList()).size
                                } else {
                                    throw (result.exceptionOrNull() ?: Exception("遍历源目录失败"))
                                }
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Throwable) {
                            val message = error.message?.takeIf { it.isNotBlank() } ?: "遍历源目录失败"
                            markCopyFailure(
                                srcFileSimpleInfo,
                                destFileSimpleInfo,
                                message,
                                "遍历源目录失败",
                            )
                            return Result.failure(error)
                        }
                        taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                        val rootCreateResult = client.createFolder(destFileSimpleInfo.path)
                        if (rootCreateResult.isFailure || !rootCreateResult.getOrDefault(false)) {
                            taskState.removeResult(task, "")
                            val message = rootCreateResult.exceptionOrNull()?.message
                                ?.takeIf { it.isNotBlank() }
                                ?: "创建目标文件夹失败"
                            markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message, "创建目标文件夹失败")
                            return Result.failure(rootCreateResult.exceptionOrNull() ?: Exception(message))
                        }
                        updateTaskPath(task, destFileSimpleInfo.path)
                        var processed = 0
                        var failureCount = 0
                        var firstFailedPath: String? = null
                        var firstError: String? = null
                        val progressMutex = Mutex()

                        val resolvedProgressMax = plannedEntries.coerceAtLeast(1)
                        updateTaskProgress(task, processed, resolvedProgressMax)

                        fun recordFailure(path: String, message: String, isDirectory: Boolean) {
                            val errorText = message.ifBlank { "上传失败" }
                            val relative = path.removePrefix(destFileSimpleInfo.path).removePrefix(pathSeparator)
                            val srcPath = if (relative.isBlank()) {
                                srcFileSimpleInfo.path
                            } else {
                                srcRoot.removeSuffix(localSeparator) + localSeparator + relative.replace(pathSeparator, localSeparator)
                            }
                            markCopyFailure(
                                src = buildRetryFileSimpleInfo(
                                    path = srcPath,
                                    protocol = srcFileSimpleInfo.protocol,
                                    protocolId = srcFileSimpleInfo.protocolId,
                                    isDirectory = isDirectory,
                                ),
                                dest = buildRetryFileSimpleInfo(
                                    path = path,
                                    protocol = destFileSimpleInfo.protocol,
                                    protocolId = destFileSimpleInfo.protocolId,
                                    isDirectory = isDirectory,
                                ),
                                message = errorText,
                                fallback = "上传失败",
                            )
                            failureCount++
                            if (firstFailedPath == null) {
                                firstFailedPath = path
                            }
                            if (firstError == null) {
                                firstError = errorText
                            }
                        }

                        suspend fun updateEntryProgress(success: Boolean, path: String) {
                            progressMutex.withLock {
                                processed++
                                updateTaskProgress(task, processed, resolvedProgressMax)
                                if (success) {
                                    taskState.removeResult(task, path)
                                }
                            }
                        }

                        fun buildRemotePath(entry: FileSimpleInfo): String {
                            val relative = entry.path.removePrefix(srcRoot)
                            return joinPath(
                                destFileSimpleInfo.path,
                                relative.replace(localSeparator, pathSeparator)
                            )
                        }

                        suspend fun processDirectoryEntry(entry: FileSimpleInfo) {
                            ensureRunning()
                            val relative = entry.path.removePrefix(srcRoot)
                            if (relative.isBlank()) return
                            val remotePath = buildRemotePath(entry)
                            taskState.putCreatingFolderProgress(task, remotePath)
                            val result = client.createFolder(remotePath)
                            val success = result.isSuccess && result.getOrDefault(false)
                            if (success) {
                                markCopySuccess(
                                    src = entry.copy(protocol = srcFileSimpleInfo.protocol, protocolId = srcFileSimpleInfo.protocolId),
                                    dest = buildRetryFileSimpleInfo(
                                        path = remotePath,
                                        protocol = destFileSimpleInfo.protocol,
                                        protocolId = destFileSimpleInfo.protocolId,
                                        isDirectory = true,
                                    ),
                                )
                            } else {
                                recordFailure(
                                    remotePath,
                                    result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                        ?: "创建文件夹失败",
                                    true,
                                )
                            }
                            updateEntryProgress(success, remotePath)
                        }

                        suspend fun uploadFileEntry(entry: FileSimpleInfo) {
                            ensureRunning()
                            val relative = entry.path.removePrefix(srcRoot)
                            if (relative.isBlank()) return
                            val remotePath = buildRemotePath(entry)
                            updateTaskPath(task, remotePath)
                            val totalBytes = entry.size.coerceAtLeast(0L)
                            val totalBlocks = calculateTotalBlocks(totalBytes)
                            taskState.putResult(task, remotePath, "开始上传")
                            val tracker = NetworkProgressTracker(
                                task = task,
                                destPath = remotePath,
                                totalBytes = totalBytes,
                                totalBlocks = totalBlocks,
                                taskState = taskState
                            )
                            val result = client.upload(
                                localPath = entry.path,
                                remotePath = remotePath,
                                size = entry.size,
                                onProgress = { doneBytes, total ->
                                    if (taskState.isTaskCancelled(task.key)) {
                                        throw cancellation
                                    }
                                    tracker.update(doneBytes, "上传进度")
                                }
                            )
                            if (result.isSuccess) {
                                tracker.update(totalBytes, "上传进度")
                                markCopySuccess(
                                    src = entry.copy(protocol = srcFileSimpleInfo.protocol, protocolId = srcFileSimpleInfo.protocolId),
                                    dest = buildRetryFileSimpleInfo(
                                        path = remotePath,
                                        protocol = destFileSimpleInfo.protocol,
                                        protocolId = destFileSimpleInfo.protocolId,
                                        isDirectory = false,
                                    ),
                                )
                            } else if (result.exceptionOrNull() is CancellationException) {
                                throw cancellation
                            } else {
                                recordFailure(
                                    remotePath,
                                    result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                        ?: "上传失败",
                                    false,
                                )
                            }
                            updateEntryProgress(result.isSuccess, remotePath)
                            ensureRunning()
                        }

                        suspend fun enqueueTraversalBatch(
                            entries: List<FileSimpleInfo>,
                            fileQueue: Channel<FileSimpleInfo>,
                        ) {
                            if (entries.isEmpty()) return
                            val normalizedEntries = entries.sortedWith(
                                compareBy<FileSimpleInfo> { item -> !item.isDirectory }
                                    .thenBy { item -> item.path.length }
                            )
                            normalizedEntries.filter { it.isDirectory }.forEach { entry ->
                                processDirectoryEntry(entry)
                            }
                            normalizedEntries.filterNot { it.isDirectory }.forEach { entry ->
                                ensureRunning()
                                fileQueue.send(entry)
                            }
                            taskState.removeResult(task, "")
                        }

                        if (plannedEntries == 0) {
                            taskState.removeResult(task, "")
                            updateTaskProgress(task, resolvedProgressMax, resolvedProgressMax)
                            taskState.removeResult(task, destFileSimpleInfo.path)
                            return Result.success(true)
                        }

                        try {
                            coroutineScope {
                                val fileQueue = Channel<FileSimpleInfo>(capacity = NETWORK_COPY_PREFETCH_QUEUE_CAPACITY)
                                val workerCount = plannedEntries.coerceAtMost(NETWORK_COPY_PREFETCH_FILE_WORKERS).coerceAtLeast(1)
                                val workers = List(workerCount) {
                                    launch(Dispatchers.Default) {
                                        for (entry in fileQueue) {
                                            uploadFileEntry(entry)
                                        }
                                    }
                                }
                                val producer = launch {
                                    try {
                                        PathUtils.traverse(srcFileSimpleInfo.path).collect { result ->
                                            ensureRunning()
                                            if (result.isSuccess) {
                                                enqueueTraversalBatch(result.getOrDefault(emptyList()), fileQueue)
                                            } else {
                                                throw (result.exceptionOrNull() ?: Exception("遍历源目录失败"))
                                            }
                                        }
                                    } finally {
                                        fileQueue.close()
                                    }
                                }
                                producer.join()
                                workers.joinAll()
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Throwable) {
                            val message = error.message?.takeIf { it.isNotBlank() } ?: "遍历源目录失败"
                            markCopyFailure(
                                srcFileSimpleInfo,
                                destFileSimpleInfo,
                                message,
                                "遍历源目录失败",
                            )
                            return Result.failure(error)
                        }
                        taskState.removeResult(task, "")
                        if (failureCount > 0) {
                            val summary = buildBatchTaskFailureMessage(
                                operation = "上传",
                                failureCount = failureCount,
                                firstFailedPath = firstFailedPath,
                                firstError = firstError
                            )
                            taskState.putResult(task, destFileSimpleInfo.path, summary)
                            Result.failure(Exception(summary))
                        } else {
                            taskState.removeResult(task, destFileSimpleInfo.path)
                            Result.success(true)
                        }
                    }
                }

                srcFileSimpleInfo.protocol == FileProtocol.Network &&
                        destFileSimpleInfo.protocol == FileProtocol.Local -> {
                    updateTaskDetails(task, srcFileSimpleInfo.path, destFileSimpleInfo.path)
                    if (!srcFileSimpleInfo.isDirectory) {
                        ensureRunning()
                        val totalBytes = srcFileSimpleInfo.size.coerceAtLeast(0L)
                        val totalBlocks = calculateTotalBlocks(totalBytes)
                        updateTaskPath(task, destFileSimpleInfo.path)
                        updateTaskProgress(task, 0, totalBlocks)
                        taskState.putResult(task, destFileSimpleInfo.path, "开始下载")
                        val tracker = NetworkProgressTracker(
                            task = task,
                            destPath = destFileSimpleInfo.path,
                            totalBytes = totalBytes,
                            totalBlocks = totalBlocks,
                            taskState = taskState
                        )
                        val result = client.download(
                            remotePath = srcFileSimpleInfo.path,
                            localPath = destFileSimpleInfo.path,
                            size = srcFileSimpleInfo.size,
                            onProgress = { doneBytes, total ->
                                if (taskState.isTaskCancelled(task.key)) {
                                    throw cancellation
                                }
                                val resolvedTotal = if (total > 0L) total else totalBytes
                                val resolvedBlocks = if (resolvedTotal > 0L) {
                                    calculateTotalBlocks(resolvedTotal)
                                } else {
                                    totalBlocks
                                }
                                val blocks = calculateDoneBlocks(doneBytes, resolvedBlocks)
                                updateTaskProgress(task, blocks, resolvedBlocks)
                                tracker.update(doneBytes, "下载进度")
                            }
                        )
                        if (result.isSuccess) {
                            updateTaskProgress(task, totalBlocks, totalBlocks)
                            tracker.update(totalBytes, "下载进度")
                            markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                        }
                        if (taskState.isTaskCancelled(task.key)) {
                            throw cancellation
                        }
                        if (result.isFailure) {
                            markCopyFailure(
                                srcFileSimpleInfo,
                                destFileSimpleInfo,
                                result.exceptionOrNull()?.message.orEmpty(),
                                "下载失败",
                            )
                        }
                        result
                    } else {
                        val localSeparator = PathUtils.getPathSeparator()
                        val srcRoot = if (srcFileSimpleInfo.path.endsWith(pathSeparator)) {
                            srcFileSimpleInfo.path
                        } else {
                            srcFileSimpleInfo.path + pathSeparator
                        }
                        val destRoot = destFileSimpleInfo.path
                        ensureRunning()
                        taskState.putResult(task, "", "正在统计需要复制的数据")
                        var plannedEntries = 0
                        val pendingCountDirs = ArrayDeque<String>()
                        pendingCountDirs.add(srcFileSimpleInfo.path)
                        try {
                            while (pendingCountDirs.isNotEmpty()) {
                                ensureRunning()
                                val currentPath = pendingCountDirs.removeFirst()
                                val listResult = client.list(currentPath)
                                if (listResult.isFailure) {
                                    throw (listResult.exceptionOrNull() ?: Exception("遍历源目录失败"))
                                }
                                val entries = listResult.getOrDefault(emptyList())
                                plannedEntries += entries.size
                                entries.filter { it.isDirectory }.forEach { entry ->
                                    pendingCountDirs.add(entry.path)
                                }
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Throwable) {
                            val message = error.message?.takeIf { it.isNotBlank() } ?: "遍历源目录失败"
                            markCopyFailure(
                                srcFileSimpleInfo,
                                destFileSimpleInfo,
                                message,
                                "遍历源目录失败",
                            )
                            return Result.failure(error)
                        }
                        taskState.putCreatingFolderProgress(task, destRoot)
                        val rootFolder = FileUtils.createFolder(destRoot)
                        if (rootFolder.isFailure || !rootFolder.getOrDefault(false)) {
                            taskState.removeResult(task, "")
                            val message = rootFolder.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                ?: "创建目标文件夹失败"
                            markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message, "创建目标文件夹失败")
                            return Result.failure(rootFolder.exceptionOrNull() ?: Exception(message))
                        }
                        updateTaskPath(task, destRoot)
                        var processed = 0
                        var failureCount = 0
                        var firstFailedPath: String? = null
                        var firstError: String? = null
                        val pendingDirs = ArrayDeque<String>()
                        val resolvedProgressMax = plannedEntries.coerceAtLeast(1)
                        val progressMutex = Mutex()

                        fun recordFailure(path: String, message: String, isDirectory: Boolean) {
                            val errorText = message.ifBlank { "下载失败" }
                            val relative = path.removePrefix(destRoot).removePrefix(localSeparator)
                            val remotePath = if (relative.isBlank()) {
                                srcFileSimpleInfo.path
                            } else {
                                srcRoot.removeSuffix(pathSeparator) + pathSeparator + relative.replace(localSeparator, pathSeparator)
                            }
                            markCopyFailure(
                                src = buildRetryFileSimpleInfo(
                                    path = remotePath,
                                    protocol = srcFileSimpleInfo.protocol,
                                    protocolId = srcFileSimpleInfo.protocolId,
                                    isDirectory = isDirectory,
                                ),
                                dest = buildRetryFileSimpleInfo(
                                    path = path,
                                    protocol = destFileSimpleInfo.protocol,
                                    protocolId = destFileSimpleInfo.protocolId,
                                    isDirectory = isDirectory,
                                ),
                                message = errorText,
                                fallback = "下载失败",
                            )
                            failureCount++
                            if (firstFailedPath == null) {
                                firstFailedPath = path
                            }
                            if (firstError == null) {
                                firstError = errorText
                            }
                        }

                        suspend fun updateEntryProgress(success: Boolean, path: String) {
                            progressMutex.withLock {
                                processed++
                                updateTaskProgress(task, processed, resolvedProgressMax)
                                if (success) {
                                    taskState.removeResult(task, path)
                                }
                            }
                        }

                        fun buildLocalPath(remotePath: String): String {
                            val relative = remotePath.removePrefix(srcRoot)
                            return if (destRoot.endsWith(localSeparator)) {
                                destRoot + relative.replace(pathSeparator, localSeparator)
                            } else {
                                destRoot + localSeparator + relative.replace(pathSeparator, localSeparator)
                            }
                        }

                        suspend fun processDirectoryEntry(entry: NetworkFileEntry) {
                            ensureRunning()
                            val relative = entry.path.removePrefix(srcRoot)
                            if (relative.isBlank()) return
                            val localPath = buildLocalPath(entry.path)
                            updateTaskPath(task, localPath)
                            taskState.putCreatingFolderProgress(task, localPath)
                            val createFolder = FileUtils.createFolder(localPath)
                            val success = createFolder.isSuccess && createFolder.getOrDefault(false)
                            if (success) {
                                markCopySuccess(
                                    src = buildRetryFileSimpleInfo(
                                        path = entry.path,
                                        protocol = srcFileSimpleInfo.protocol,
                                        protocolId = srcFileSimpleInfo.protocolId,
                                        isDirectory = true,
                                    ),
                                    dest = buildRetryFileSimpleInfo(
                                        path = localPath,
                                        protocol = destFileSimpleInfo.protocol,
                                        protocolId = destFileSimpleInfo.protocolId,
                                        isDirectory = true,
                                    ),
                                )
                            } else {
                                recordFailure(
                                    localPath,
                                    createFolder.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                        ?: "文件夹创建失败",
                                    true,
                                )
                            }
                            updateEntryProgress(success, localPath)
                        }

                        suspend fun downloadFileEntry(entry: NetworkFileEntry) {
                            ensureRunning()
                            val relative = entry.path.removePrefix(srcRoot)
                            if (relative.isBlank()) return
                            val localPath = buildLocalPath(entry.path)
                            updateTaskPath(task, localPath)
                            taskState.removeResult(task, "")
                            val totalBytes = entry.size.coerceAtLeast(0L)
                            val totalBlocks = calculateTotalBlocks(totalBytes)
                            taskState.putResult(task, localPath, "开始下载")
                            val tracker = NetworkProgressTracker(
                                task = task,
                                destPath = localPath,
                                totalBytes = totalBytes,
                                totalBlocks = totalBlocks,
                                taskState = taskState
                            )
                            val result = client.download(
                                remotePath = entry.path,
                                localPath = localPath,
                                size = entry.size,
                                onProgress = { doneBytes, total ->
                                    if (taskState.isTaskCancelled(task.key)) {
                                        throw cancellation
                                    }
                                    tracker.update(doneBytes, "下载进度")
                                }
                            )
                            if (result.isSuccess) {
                                tracker.update(totalBytes, "下载进度")
                                markCopySuccess(
                                    src = buildRetryFileSimpleInfo(
                                        path = entry.path,
                                        protocol = srcFileSimpleInfo.protocol,
                                        protocolId = srcFileSimpleInfo.protocolId,
                                        isDirectory = false,
                                    ),
                                    dest = buildRetryFileSimpleInfo(
                                        path = localPath,
                                        protocol = destFileSimpleInfo.protocol,
                                        protocolId = destFileSimpleInfo.protocolId,
                                        isDirectory = false,
                                    ),
                                )
                            } else if (result.exceptionOrNull() is CancellationException) {
                                throw cancellation
                            } else {
                                recordFailure(
                                    localPath,
                                    result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                        ?: "下载失败",
                                    false,
                                )
                            }
                            updateEntryProgress(result.isSuccess, localPath)
                            ensureRunning()
                        }

                        pendingDirs.add(srcFileSimpleInfo.path)
                        updateTaskProgress(task, processed, resolvedProgressMax)

                        if (plannedEntries == 0) {
                            taskState.removeResult(task, "")
                            updateTaskProgress(task, resolvedProgressMax, resolvedProgressMax)
                            taskState.removeResult(task, destRoot)
                            return Result.success(true)
                        }

                        try {
                            coroutineScope {
                                val fileQueue = Channel<NetworkFileEntry>(capacity = NETWORK_COPY_PREFETCH_QUEUE_CAPACITY)
                                val workerCount = plannedEntries.coerceAtMost(NETWORK_COPY_PREFETCH_FILE_WORKERS).coerceAtLeast(1)
                                val workers = List(workerCount) {
                                    launch(Dispatchers.Default) {
                                        for (entry in fileQueue) {
                                            downloadFileEntry(entry)
                                        }
                                    }
                                }
                                val producer = launch {
                                    try {
                                        while (pendingDirs.isNotEmpty()) {
                                            ensureRunning()
                                            val currentPath = pendingDirs.removeFirst()
                                            val listResult = client.list(currentPath)
                                            if (listResult.isFailure) {
                                                throw (listResult.exceptionOrNull() ?: Exception("遍历源目录失败"))
                                            }
                                            val entries = listResult.getOrDefault(emptyList())
                                                .sortedWith(
                                                    compareBy<NetworkFileEntry> { item -> !item.isDirectory }
                                                        .thenBy { item -> item.path.length }
                                                )
                                            if (entries.isEmpty()) continue
                                            entries.filter { it.isDirectory }.forEach { entry ->
                                                pendingDirs.add(entry.path)
                                                processDirectoryEntry(entry)
                                            }
                                            entries.filterNot { it.isDirectory }.forEach { entry ->
                                                ensureRunning()
                                                fileQueue.send(entry)
                                            }
                                        }
                                    } finally {
                                        fileQueue.close()
                                    }
                                }
                                producer.join()
                                workers.joinAll()
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Throwable) {
                            val message = error.message?.takeIf { it.isNotBlank() } ?: "遍历源目录失败"
                            markCopyFailure(
                                srcFileSimpleInfo,
                                destFileSimpleInfo,
                                message,
                                "遍历源目录失败",
                            )
                            return Result.failure(error)
                        }

                        taskState.removeResult(task, "")
                        if (failureCount > 0) {
                            val summary = buildBatchTaskFailureMessage(
                                operation = "下载",
                                failureCount = failureCount,
                                firstFailedPath = firstFailedPath,
                                firstError = firstError,
                            )
                            taskState.putResult(task, destRoot, summary)
                            Result.failure(Exception(summary))
                        } else {
                            taskState.removeResult(task, destRoot)
                            Result.success(true)
                        }
                    }
                }

                else -> Result.failure(Exception("复制失败"))
            }
        } catch (cancel: CancellationException) {
            Result.failure(cancel)
        }
    }

    override suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        val oldPath = joinPath(path, oldName)
        val newPath = joinPath(path, newName)
        return client.rename(oldPath, newPath)
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        return client.delete(path, isDirectory)
    }

    override suspend fun createFolder(path: String, name: String): Result<Boolean> {
        return client.createFolder(joinPath(path, name))
    }

    override suspend fun createFile(path: String, name: String): Result<Boolean> {
        return client.createFile(joinPath(path, name))
    }

    override suspend fun downloadFileByChunks(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
    ): Result<Boolean> {
        if (srcFileSimpleInfo.isDirectory) {
            return Result.failure(NetworkUnsupportedException("目录暂不支持流式中继"))
        }
        val chunkClient = client as? ChunkReadableNetworkClient
            ?: return Result.failure(NetworkUnsupportedException("当前协议暂不支持流式中继"))
        return chunkClient.downloadByChunks(
            remotePath = srcFileSimpleInfo.path,
            size = srcFileSimpleInfo.size,
            onChunk = onChunk,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Network) return false
        return name == other.name &&
                pathSeparator == other.pathSeparator &&
                protocol == other.protocol &&
                host == other.host &&
                username == other.username &&
                password == other.password &&
                pinned == other.pinned &&
                extras == other.extras
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + pathSeparator.hashCode()
        result = 31 * result + protocol.hashCode()
        result = 31 * result + host.hashCode()
        result = 31 * result + username.hashCode()
        result = 31 * result + password.hashCode()
        result = 31 * result + pinned.hashCode()
        result = 31 * result + extras.hashCode()
        return result
    }

    override fun toString(): String {
        return "Network(name=$name, pathSeparator=$pathSeparator, protocol=$protocol, host=$host, username=$username, password=$password, pinned=$pinned, extras=$extras)"
    }
}

private class NetworkProgressTracker(
    private val task: Task,
    private val destPath: String,
    private val totalBytes: Long,
    private val totalBlocks: Int,
    private val taskState: TaskState,
) {
    private val startMs = getTimeMillis()
    private var lastLogMs = startMs
    private var doneBytes = 0L

    fun update(doneBytes: Long, message: String) {
        this.doneBytes = doneBytes.coerceAtLeast(0L)
        val now = getTimeMillis()
        if (now - lastLogMs < NETWORK_PROGRESS_INTERVAL_MS && doneBytes < totalBytes) {
            return
        }
        val elapsed = max(1L, now - startMs)
        val speedBps = (this.doneBytes * 1000.0) / elapsed
        val etaMs = if (totalBytes > 0 && speedBps > 0) {
            (((totalBytes - this.doneBytes).coerceAtLeast(0L) / speedBps) * 1000).toLong()
        } else {
            -1L
        }
        val text = if (totalBytes > 0) {
            val doneBlocks = ((this.doneBytes + NETWORK_PROGRESS_BLOCK_SIZE - 1) / NETWORK_PROGRESS_BLOCK_SIZE)
                .coerceAtMost(totalBlocks.toLong())
            "$message ${this.doneBytes.formatPercent(totalBytes)} ($doneBlocks/$totalBlocks), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
        } else {
            "$message ${this.doneBytes.formatBytes()}, 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
        }
        taskState.putResult(task, destPath, text)
        lastLogMs = now
    }
}

fun Network.buildProtocolId(): String {
    val protocolSegment = when (protocol) {
        NetworkProtocol.SMB.name -> extras.smb.share.takeIf { item -> item.isNotBlank() }
        NetworkProtocol.S3.name -> extras.s3.bucket.takeIf { item -> item.isNotBlank() }
        else -> null
    }
    val suffix = protocolSegment?.let { item -> ":$item" }.orEmpty()
    return "network:$protocol:$host:$username$suffix"
}
