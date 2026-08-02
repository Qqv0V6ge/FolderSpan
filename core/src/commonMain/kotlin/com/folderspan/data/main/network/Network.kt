package com.folderspan.data.main.network

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.exception.NetworkUnsupportedException
import com.folderspan.extensions.formatBytes
import com.folderspan.extensions.formatDuration
import com.folderspan.extensions.formatPercent
import com.folderspan.extensions.formatSpeed
import com.folderspan.security.LocalFileStagingTransaction
import com.folderspan.service.network.ChunkReadableNetworkClient
import com.folderspan.service.network.NetworkClient
import com.folderspan.service.network.NetworkClientFactory
import com.folderspan.service.network.NetworkFileEntry
import com.folderspan.service.operation.TraversalEndpointKind
import com.folderspan.service.operation.collectDirectoryEntriesAdaptive
import com.folderspan.service.operation.processItemsAdaptive
import com.folderspan.service.operation.resolveOperationParallelism
import com.folderspan.service.operation.resolveOperationRuntimeMaxParallelism
import com.folderspan.service.operation.resolveTraversalParallelism
import com.folderspan.service.operation.resolveTraversalRuntimeMaxParallelism
import com.folderspan.ui.state.main.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import io.ktor.util.date.*
import korlibs.crypto.SHA256
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.math.ceil

private const val NETWORK_PROGRESS_BLOCK_SIZE = 1024 * 1024L
private const val NETWORK_PROGRESS_INTERVAL_MS = 1000L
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
                read = true,
                write = true,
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
        val updates = buildList {
            add("protocolLabel" to protocol)
            val endpoint = buildEndpoint()
            if (endpoint.isNotBlank()) {
                add("endpoint" to endpoint)
            }
            if (sourcePath.isNotBlank()) {
                add("sourcePath" to sourcePath)
            }
            if (targetPath.isNotBlank()) {
                add("targetPath" to targetPath)
            }
        }
        taskState.putValues(task, updates)
    }

    private fun updateTaskPath(task: Task, path: String) {
        if (path.isBlank()) return
        taskState.putValue(task, "path", path)
    }

    private fun updateTaskProgress(task: Task, current: Int, total: Int) {
        taskState.putValues(
            task,
            listOf(
                "progressMax" to total.toString(),
                "progressCur" to current.coerceAtLeast(0).toString(),
            )
        )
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
            for ((_, _, isDirectory, _, path1) in entries) {
                if (isDirectory) {
                    walk(path1)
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

    override suspend fun copyFileWithinEndpoint(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        if (srcFileSimpleInfo.isDirectory || destFileSimpleInfo.isDirectory) {
            return Result.failure(
                NetworkUnsupportedException("同一网络端点的目录复制必须按文件任务执行")
            )
        }
        if (
            srcFileSimpleInfo.protocol != FileProtocol.Network ||
            destFileSimpleInfo.protocol != FileProtocol.Network ||
            srcFileSimpleInfo.protocolId.isBlank() ||
            srcFileSimpleInfo.protocolId != destFileSimpleInfo.protocolId ||
            srcFileSimpleInfo.protocolId != protocolId
        ) {
            return Result.failure(IllegalArgumentException("来源和目标不属于同一个网络端点"))
        }
        if (srcFileSimpleInfo.path == destFileSimpleInfo.path) {
            return Result.failure(IllegalArgumentException("来源路径和目标路径不能相同"))
        }
        if (!taskState.awaitIfPaused(task.key) || taskState.isTaskCancelled(task.key)) {
            return Result.failure(CancellationException("任务已取消"))
        }

        updateTaskDetails(task, srcFileSimpleInfo.path, destFileSimpleInfo.path)
        updateTaskPath(task, destFileSimpleInfo.path)
        updateTaskProgress(task, 0, 1)
        taskState.putResult(task, destFileSimpleInfo.path, "正在网络端复制")

        val result = client.copyFile(
            sourcePath = srcFileSimpleInfo.path,
            targetPath = destFileSimpleInfo.path,
        )
        if (result.isSuccess && result.getOrDefault(false)) {
            updateTaskProgress(task, 1, 1)
            taskState.removeResult(task, destFileSimpleInfo.path)
        } else {
            val message = result.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?: "网络端复制失败"
            taskState.putResult(task, destFileSimpleInfo.path, message)
        }
        return result
    }

    override suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")

        fun markCopySuccess(src: FileSimpleInfo, dest: FileSimpleInfo) {
            taskState.removeResult(task, dest.path)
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
            when (srcFileSimpleInfo.protocol) {
                FileProtocol.Network if
                    destFileSimpleInfo.protocol == FileProtocol.Network &&
                    srcFileSimpleInfo.protocolId.isNotBlank() &&
                    srcFileSimpleInfo.protocolId == destFileSimpleInfo.protocolId -> {
                    copyFileWithinEndpoint(task, srcFileSimpleInfo, destFileSimpleInfo)
                }

                FileProtocol.Local if destFileSimpleInfo.protocol == FileProtocol.Network -> {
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
                        val succeeded = result.isSuccess && result.getOrDefault(false)
                        if (succeeded) {
                            updateTaskProgress(task, totalBlocks, totalBlocks)
                            tracker.update(totalBytes, "上传进度")
                            markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                        }
                        if (taskState.isTaskCancelled(task.key)) {
                            throw cancellation
                        }
                        if (!succeeded) {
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
                        taskState.putCopyScanProgress(task)
                        val traversalEntries: List<FileSimpleInfo>
                        try {
                            var discoveredEntries = 0
                            val scanProgressPublisher = taskState.buildCopyScanProgressPublisher(task)
                            traversalEntries = collectDirectoryEntriesAdaptive(
                                root = srcFileSimpleInfo,
                                config = resolveTraversalParallelism(TraversalEndpointKind.Local),
                                pathSeparator = localSeparator,
                                ensureRunning = { ensureRunning() },
                                onScanProgress = scanProgressPublisher,
                                onEntriesDiscovered = { entries ->
                                    discoveredEntries += entries.size
                                    taskState.putCopyScanProgress(task, discoveredEntries)
                                },
                                dynamicMaxParallelismProvider = {
                                    resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Local)
                                },
                            ) { directory ->
                                PathUtils.getFileAndFolder(directory.path).map { entries ->
                                    entries.map { entry ->
                                        entry.withCopy(protocol = FileProtocol.Local, protocolId = "")
                                    }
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
                        val plannedEntries = traversalEntries.size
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
                                onProgress = { doneBytes, _ ->
                                    if (taskState.isTaskCancelled(task.key)) {
                                        throw cancellation
                                    }
                                    tracker.update(doneBytes, "上传进度")
                                }
                            )
                            val succeeded = result.isSuccess && result.getOrDefault(false)
                            if (succeeded) {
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
                            updateEntryProgress(succeeded, remotePath)
                            ensureRunning()
                        }

                        suspend fun enqueueTraversalBatch(
                            entries: List<FileSimpleInfo>,
                        ) {
                            if (entries.isEmpty()) return
                            val normalizedEntries = entries.sortedWith(
                                compareBy<FileSimpleInfo> { item -> !item.isDirectory }
                                    .thenBy { item -> item.path.length }
                            )
                            normalizedEntries.filter { it.isDirectory }.forEach { entry ->
                                processDirectoryEntry(entry)
                            }
                            taskState.removeResult(task, "")
                            processItemsAdaptive(
                                items = normalizedEntries.filterNot { it.isDirectory },
                                config = resolveOperationParallelism(TraversalEndpointKind.Network),
                                ensureRunning = { ensureRunning() },
                                dynamicMaxParallelismProvider = {
                                    resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Network)
                                },
                            ) { entry ->
                                uploadFileEntry(entry)
                            }
                        }

                        if (plannedEntries == 0) {
                            taskState.removeResult(task, "")
                            updateTaskProgress(task, resolvedProgressMax, resolvedProgressMax)
                            taskState.removeResult(task, destFileSimpleInfo.path)
                            return Result.success(true)
                        }

                        try {
                            enqueueTraversalBatch(traversalEntries)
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
                FileProtocol.Network if destFileSimpleInfo.protocol == FileProtocol.Local -> {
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
                        val result = downloadToLocalAtomically(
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
                        val succeeded = result.isSuccess && result.getOrDefault(false)
                        if (succeeded) {
                            updateTaskProgress(task, totalBlocks, totalBlocks)
                            tracker.update(totalBytes, "下载进度")
                            markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                        }
                        if (taskState.isTaskCancelled(task.key)) {
                            throw cancellation
                        }
                        if (!succeeded) {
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
                        taskState.putCopyScanProgress(task)
                        var plannedEntries = 0
                        val traversalEntries: List<FileSimpleInfo>
                        try {
                            val scanProgressPublisher = taskState.buildCopyScanProgressPublisher(task)
                            traversalEntries = collectDirectoryEntriesAdaptive(
                                root = srcFileSimpleInfo,
                                config = resolveTraversalParallelism(TraversalEndpointKind.Network),
                                pathSeparator = pathSeparator,
                                ensureRunning = { ensureRunning() },
                                onScanProgress = scanProgressPublisher,
                                onEntriesDiscovered = { entries ->
                                    plannedEntries += entries.size
                                    taskState.putCopyScanProgress(task, plannedEntries)
                                },
                                dynamicMaxParallelismProvider = {
                                    resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Network)
                                },
                            ) { directory ->
                                client.list(directory.path).map { entries ->
                                    entries.map(::buildFileEntry)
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

                        suspend fun processDirectoryEntry(entry: FileSimpleInfo) {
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

                        suspend fun downloadFileEntry(entry: FileSimpleInfo) {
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
                            val result = downloadToLocalAtomically(
                                remotePath = entry.path,
                                localPath = localPath,
                                size = entry.size,
                                onProgress = { doneBytes, _ ->
                                    if (taskState.isTaskCancelled(task.key)) {
                                        throw cancellation
                                    }
                                    tracker.update(doneBytes, "下载进度")
                                }
                            )
                            val succeeded = result.isSuccess && result.getOrDefault(false)
                            if (succeeded) {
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
                            updateEntryProgress(succeeded, localPath)
                            ensureRunning()
                        }

                        updateTaskProgress(task, processed, resolvedProgressMax)

                        if (plannedEntries == 0) {
                            taskState.removeResult(task, "")
                            updateTaskProgress(task, resolvedProgressMax, resolvedProgressMax)
                            taskState.removeResult(task, destRoot)
                            return Result.success(true)
                        }

                        try {
                            val entries = traversalEntries.sortedWith(
                                compareBy<FileSimpleInfo> { item -> !item.isDirectory }
                                    .thenBy { item -> item.path.length }
                            )
                            entries.filter { it.isDirectory }.forEach { entry ->
                                processDirectoryEntry(entry)
                            }
                            processItemsAdaptive(
                                items = entries.filterNot { it.isDirectory },
                                config = resolveOperationParallelism(TraversalEndpointKind.Network),
                                ensureRunning = { ensureRunning() },
                                dynamicMaxParallelismProvider = {
                                    resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Network)
                                },
                            ) { entry ->
                                downloadFileEntry(entry)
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

    override suspend fun downloadFileToLocal(
        file: FileSimpleInfo,
        localPath: String,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Boolean> {
        if (file.isDirectory) {
            return Result.failure(NetworkUnsupportedException("目录不支持作为编辑器内容源"))
        }
        return downloadToLocalAtomically(
            remotePath = file.path,
            localPath = localPath,
            size = file.size,
            onProgress = onProgress,
        )
    }

    private suspend fun downloadToLocalAtomically(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit,
    ): Result<Boolean> {
        val transaction = runCatching {
            LocalFileStagingTransaction(finalPath = localPath, expectedBytes = size)
        }.getOrElse { error -> return Result.failure(error) }
        transaction.prepare().getOrElse { error -> return Result.failure(error) }
        return try {
            val downloaded = client.download(
                remotePath = remotePath,
                localPath = transaction.stagingPath,
                size = size,
                onProgress = onProgress,
            )
            if (downloaded.isFailure || !downloaded.getOrDefault(false)) {
                transaction.rollback()
                Result.failure(downloaded.exceptionOrNull() ?: IllegalStateException("下载失败"))
            } else {
                transaction.commit()
            }
        } catch (cancel: CancellationException) {
            transaction.rollback()
            throw cancel
        } catch (error: Throwable) {
            transaction.rollback()
            Result.failure(error)
        }
    }

    override suspend fun uploadFileFromLocal(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Boolean> {
        if (menuPermission.write.not()) {
            return Result.failure(NetworkUnsupportedException("当前协议不支持写入文件"))
        }
        return client.upload(
            localPath = localPath,
            remotePath = remotePath,
            size = size,
            onProgress = onProgress,
        )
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
        return "Network(name=$name, pathSeparator=$pathSeparator, protocol=$protocol, host=$host, pinned=$pinned, credentials=<redacted>)"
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
    private val rateSampler = TaskProgressRateSampler(initialAt = startMs)

    fun update(doneBytes: Long, message: String) {
        this.doneBytes = doneBytes.coerceAtLeast(0L)
        val now = getTimeMillis()
        if (now - lastLogMs < NETWORK_PROGRESS_INTERVAL_MS && doneBytes < totalBytes) {
            return
        }
        val rateSample = rateSampler.update(
            completed = this.doneBytes,
            total = totalBytes,
            now = now,
            force = totalBytes > 0L && this.doneBytes >= totalBytes,
        )
        val text = if (totalBytes > 0) {
            val doneBlocks = ((this.doneBytes + NETWORK_PROGRESS_BLOCK_SIZE - 1) / NETWORK_PROGRESS_BLOCK_SIZE)
                .coerceAtMost(totalBlocks.toLong())
            "$message ${this.doneBytes.formatPercent(totalBytes)} ($doneBlocks/$totalBlocks), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
        } else {
            "$message ${this.doneBytes.formatBytes()}, 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
        }
        taskState.putResult(task, destPath, text)
        lastLogMs = now
    }
}

fun Network.buildProtocolId(): String {
    val canonicalSecurityConfiguration = buildString {
        fun field(value: Any?) {
            val text = value?.toString().orEmpty()
            append(text.length).append(':').append(text).append('|')
        }
        field(protocol)
        field(host)
        field(username)
        field(password)
        field(pathSeparator)
        field(extras.securityVersion)
        field(extras.ftp.passiveMode)
        field(extras.ftp.ftpsEnabled)
        field(extras.ftp.pathEncoding.name)
        field(extras.sftp.privateKey)
        field(extras.sftp.knownHosts)
        field(extras.sftp.confirmedHostKeyFingerprint)
        field(extras.sftp.confirmedHostKeyEndpoint)
        field(extras.smb.share)
        field(extras.smb.domain)
        field(extras.webdav.authType.name)
        field(extras.webdav.token)
        field(extras.webdav.tokenHeaderName)
        field(extras.webdav.tokenPrefix)
        extras.webdav.headers.entries.sortedBy { entry -> entry.key }.forEach { (name, value) ->
            field(name)
            field(value)
        }
        field(extras.s3.bucket)
        field(extras.s3.region)
        field(extras.s3.endpoint)
        field(extras.s3.sessionToken)
        field(extras.s3.forcePathStyle)
    }
    val sha256 = SHA256()
    sha256.update(canonicalSecurityConfiguration.encodeToByteArray())
    return "network:v2:${sha256.digest().hexLower}"
}
