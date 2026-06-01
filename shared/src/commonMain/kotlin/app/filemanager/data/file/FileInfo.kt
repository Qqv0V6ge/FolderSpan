package app.filemanager.data.file

import app.filemanager.extensions.*
import app.filemanager.service.data.CopyPathProgress
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.operation.TraversalEndpointKind
import app.filemanager.service.operation.TraversalScanProgress
import app.filemanager.service.operation.collectDirectoryEntriesAdaptive
import app.filemanager.service.operation.processItemsAdaptive
import app.filemanager.service.operation.resolveOperationParallelism
import app.filemanager.service.operation.resolveOperationRuntimeMaxParallelism
import app.filemanager.service.operation.resolveTraversalParallelism
import app.filemanager.service.operation.resolveTraversalRuntimeMaxParallelism
import app.filemanager.ui.state.main.*
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.math.ceil
import kotlin.time.Clock

private suspend fun collectLocalDirectoryEntriesAdaptive(
    root: FileSimpleInfo,
    ensureRunning: suspend () -> Unit,
    onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
    onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
): List<FileSimpleInfo> {
    return collectDirectoryEntriesAdaptive(
        root = root.withCopy(protocol = FileProtocol.Local, protocolId = ""),
        config = resolveTraversalParallelism(TraversalEndpointKind.Local),
        pathSeparator = PathUtils.getPathSeparator(),
        ensureRunning = ensureRunning,
        onScanProgress = onScanProgress,
        onEntriesDiscovered = onEntriesDiscovered,
        dynamicMaxParallelismProvider = {
            resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Local)
        },
    ) { directory ->
        PathUtils.getFileAndFolder(directory.path).map { entries ->
            entries.map { entry -> entry.withCopy(protocol = FileProtocol.Local, protocolId = "") }
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FileSimpleInfo(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val description: String = "",
    @ProtoNumber(3) val isDirectory: Boolean,
    @ProtoNumber(4) val isHidden: Boolean,
    @ProtoNumber(5) var path: String,
    @ProtoNumber(6) val mineType: String,
    @ProtoNumber(7) val size: Long,
    @ProtoNumber(8) val createdDate: Long,
    @ProtoNumber(9) val updatedDate: Long,
    @ProtoNumber(10) var protocol: FileProtocol = FileProtocol.Local,
    @ProtoNumber(11) var protocolId: String = "",
    @ProtoNumber(12) val isIgnored: Boolean = false,
) {
    companion object {
        fun nullFileSimpleInfo() = FileSimpleInfo(
            name = "",
            description = "",
            isDirectory = false,
            isHidden = false,
            path = "",
            mineType = "",
            size = 0,
            createdDate = 0,
            updatedDate = 0
        )

        fun pathFileSimpleInfo(path: String) = FileSimpleInfo(
            name = path,
            description = "",
            isDirectory = true,
            isHidden = false,
            path = path,
            mineType = "",
            size = 0,
            createdDate = 0,
            updatedDate = 0
        )
    }

    fun withCopy(
        name: String? = null,
        description: String? = null,
        isDirectory: Boolean? = null,
        isHidden: Boolean? = null,
        path: String? = null,
        mineType: String? = null,
        size: Long? = null,
        createdDate: Long? = null,
        updatedDate: Long? = null,
        protocol: FileProtocol? = null,
        protocolId: String? = null,
        isIgnored: Boolean? = null,
    ): FileSimpleInfo {
        return FileSimpleInfo(
            name = name ?: this.name,
            description = description ?: this.description,
            isDirectory = isDirectory ?: this.isDirectory,
            isHidden = isHidden ?: this.isHidden,
            path = path ?: this.path,
            mineType = mineType ?: this.mineType,
            size = size ?: this.size,
            createdDate = createdDate ?: this.createdDate,
            updatedDate = updatedDate ?: this.updatedDate,
            protocol = protocol ?: this.protocol,
            protocolId = protocolId ?: this.protocolId,
            isIgnored = isIgnored ?: this.isIgnored,
        )
    }

    suspend fun writeToFile(
        destPath: String,
        onProgress: (suspend (current: Int, total: Int, doneBytes: Long) -> Unit)? = null,
        shouldContinue: suspend () -> Boolean = { true }
    ): Result<Boolean> {
        if (!shouldContinue()) {
            return Result.failure(CancellationException("任务已取消"))
        }
        if (size == 0L) {
            if (isDirectory) {
                return FileUtils.createFolder(destPath)
            }
            return FileUtils.createFile(destPath)
        }

        val totalChunks = getChunkCount()
        var completedChunks = 0
        var writtenBytes = 0L
        return try {
            FileUtils.readFileChunks(path, MAX_LENGTH.toLong()).collect { item ->
                if (!shouldContinue()) {
                    throw CancellationException("任务已取消")
                }
                val result = item.getOrNull() ?: throw (item.exceptionOrNull() ?: Exception("读取失败"))
                val chunkIndex = result.first
                val chunkBytes = result.second
                val writeSuccess = FileUtils.writeBytes(
                    destPath,
                    size,
                    chunkBytes,
                    chunkIndex * MAX_LENGTH
                ).getOrElse { throw it }
                if (!writeSuccess) {
                    throw Exception("写入失败")
                }
                completedChunks++
                writtenBytes = (writtenBytes + chunkBytes.size.toLong()).coerceAtMost(size)
                onProgress?.invoke(completedChunks, totalChunks, writtenBytes)
            }
            if (completedChunks == totalChunks) {
                Result.success(true)
            } else {
                Result.failure(Exception("写入未完成"))
            }
        } catch (cancel: CancellationException) {
            Result.failure(cancel)
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    suspend fun copyTo(
        destPath: String,
        shouldContinue: suspend () -> Boolean = { true },
        onProgress: (suspend (CopyPathProgress) -> Unit)? = null,
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")

        suspend fun ensureRunning() {
            if (!shouldContinue()) {
                throw cancellation
            }
        }

        class DetailedCopyProgressTracker(
            totalBytes: Long,
        ) {
            private val startMs = Clock.System.now().toEpochMilliseconds()
            private val samples = ArrayDeque<Pair<Long, Long>>()
            private var totalBytes = totalBytes.coerceAtLeast(0L)
            private var doneBytes = 0L

            fun setTotalBytes(totalBytes: Long) {
                this.totalBytes = totalBytes.coerceAtLeast(0L)
                doneBytes = doneBytes.coerceIn(0L, this.totalBytes.coerceAtLeast(0L))
            }

            fun setDone(doneBytes: Long) {
                this.doneBytes = doneBytes.coerceIn(0L, totalBytes.coerceAtLeast(0L))
            }

            fun build(current: Long, total: Long, prefix: String): String {
                val normalizedCurrent = current.coerceAtMost(total.coerceAtLeast(0L))
                if (totalBytes <= 0L) {
                    return "$prefix ($normalizedCurrent/$total)"
                }

                val now = Clock.System.now().toEpochMilliseconds()
                val normalizedDoneBytes = doneBytes.coerceIn(0L, totalBytes)
                samples.addLast(now to normalizedDoneBytes)
                while (samples.size > 1 && now - samples.first().first > 1_500L) {
                    samples.removeFirst()
                }

                val oldestSample = samples.firstOrNull() ?: (startMs to 0L)
                val windowElapsed = now - oldestSample.first
                val windowBytes = (normalizedDoneBytes - oldestSample.second).coerceAtLeast(0L)
                val speedBps = if (windowElapsed >= 200L && windowBytes > 0L) {
                    (windowBytes * 1000.0) / windowElapsed
                } else {
                    val elapsed = maxOf(1L, now - startMs)
                    (normalizedDoneBytes * 1000.0) / elapsed
                }
                val remainingBytes = (totalBytes - normalizedDoneBytes).coerceAtLeast(0L)
                val etaMs = if (speedBps > 0) {
                    ((remainingBytes / speedBps) * 1000).toLong()
                } else {
                    -1L
                }

                return "$prefix ${normalizedDoneBytes.formatPercent(totalBytes)} ($normalizedCurrent/$total), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
            }
        }

        suspend fun emitProgress(
            current: Long,
            total: Long,
            path: String,
            message: String,
            done: Boolean = false,
            success: Boolean = false,
        ) {
            onProgress?.invoke(
                CopyPathProgress(
                    progressCur = current,
                    progressMax = total,
                    path = path,
                    message = message,
                    done = done,
                    success = success,
                )
            )
        }

        if (!isDirectory) {
            val totalUnits = if (size == 0L) 1L else getChunkCount().toLong()
            val progressTracker = DetailedCopyProgressTracker(size)
            return if (size == 0L) {
                val result = if (isDirectory) FileUtils.createFolder(destPath) else FileUtils.createFile(destPath)
                if (result.isSuccess && result.getOrDefault(false)) {
                    emitProgress(1, totalUnits, destPath, "复制完成")
                }
                result
            } else {
                writeToFile(
                    destPath = destPath,
                    onProgress = { current, total, doneBytes ->
                        progressTracker.setDone(doneBytes)
                        emitProgress(
                            current = current.toLong(),
                            total = total.toLong(),
                            path = destPath,
                            message = progressTracker.build(
                                current = current.toLong(),
                                total = total.toLong(),
                                prefix = "复制进度"
                            )
                        )
                    },
                    shouldContinue = shouldContinue
                ).onSuccess { success ->
                    if (success) {
                        emitProgress(totalUnits, totalUnits, destPath, "复制完成")
                    }
                }
            }
        }

        val srcRootPath = path

        return try {
            var totalUnits = 1L
            var totalBytes = 0L
            var discoveredEntries = 0
            val progressTracker = DetailedCopyProgressTracker(0L)
            var completedUnits = 0L
            var completedBytes = 0L

            emitProgress(0, 0, destPath, buildCopyScanMessage())
            ensureRunning()

            val traversalEntries = collectLocalDirectoryEntriesAdaptive(
                root = this,
                ensureRunning = { ensureRunning() },
                onEntriesDiscovered = { entries ->
                    if (entries.isNotEmpty()) {
                        discoveredEntries += entries.size
                        totalUnits += entries.sumOf { item ->
                            when {
                                item.isDirectory -> 1L
                                item.size <= 0L -> 1L
                                else -> item.getChunkCount().toLong()
                            }
                        }
                        totalBytes += entries
                            .asSequence()
                            .filter { item -> !item.isDirectory }
                            .sumOf { item -> item.size.coerceAtLeast(0L) }
                        emitProgress(0, totalUnits, destPath, buildCopyScanMessage(discoveredEntries))
                    }
                },
            )
            progressTracker.setTotalBytes(totalBytes)

            ensureRunning()
            emitProgress(0, totalUnits, destPath, buildCreatingFolderMessage(destPath))
            val rootFolder = FileUtils.createFolder(destPath)
            if (rootFolder.isFailure) {
                return Result.failure(rootFolder.exceptionOrNull() ?: Exception("创建文件夹失败"))
            }
            if (!rootFolder.getOrDefault(false)) {
                return Result.failure(Exception("创建文件夹失败"))
            }
            completedUnits++
            progressTracker.setDone(completedBytes)
            emitProgress(
                completedUnits,
                totalUnits,
                destPath,
                progressTracker.build(completedUnits, totalUnits, buildCreatingFolderMessage(destPath))
            )

            val orderedEntries = traversalEntries.sortedWith(
                compareBy<FileSimpleInfo> { item -> !item.isDirectory }
                    .thenBy { item -> item.path.pathLevel() }
            )
            val progressMutex = Mutex()
            orderedEntries.filter { item -> item.isDirectory }.forEach { entry ->
                ensureRunning()
                val targetPath = entry.path.replaceFirst(srcRootPath, destPath)
                val created = FileUtils.createFolder(targetPath)
                if (created.isFailure) {
                    throw (created.exceptionOrNull() ?: Exception("创建文件夹失败"))
                }
                if (!created.getOrDefault(false)) {
                    throw Exception("创建文件夹失败")
                }
                completedUnits++
                progressTracker.setDone(completedBytes)
                emitProgress(
                    completedUnits,
                    totalUnits,
                    targetPath,
                    progressTracker.build(completedUnits, totalUnits, buildCreatingFolderMessage(targetPath))
                )
            }

            val fileEntries = orderedEntries.filterNot { item -> item.isDirectory }
            processItemsAdaptive(
                items = fileEntries,
                config = resolveOperationParallelism(TraversalEndpointKind.Local),
                ensureRunning = { ensureRunning() },
                dynamicMaxParallelismProvider = {
                    resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Local)
                },
            ) { entry ->
                ensureRunning()
                val targetFilePath = entry.path.replaceFirst(srcRootPath, destPath)
                if (entry.size == 0L) {
                    val createFile = FileUtils.createFile(targetFilePath)
                    if (createFile.isFailure) {
                        throw (createFile.exceptionOrNull() ?: Exception("写入失败"))
                    }
                    if (!createFile.getOrDefault(false)) {
                        throw Exception("写入失败")
                    }
                    progressMutex.withLock {
                        completedUnits++
                        progressTracker.setDone(completedBytes)
                        emitProgress(
                            completedUnits,
                            totalUnits,
                            targetFilePath,
                            progressTracker.build(completedUnits, totalUnits, "已复制空文件")
                        )
                    }
                    return@processItemsAdaptive
                }

                val fileTotalUnits = entry.getChunkCount().toLong()
                val write = entry.writeToFile(
                    targetFilePath,
                    onProgress = { current, _, doneBytes ->
                        progressMutex.withLock {
                            val currentUnits = (completedUnits + current).coerceAtMost(totalUnits)
                            progressTracker.setDone((completedBytes + doneBytes).coerceAtMost(totalBytes))
                            emitProgress(
                                current = currentUnits,
                                total = totalUnits,
                                path = targetFilePath,
                                message = progressTracker.build(
                                    current = currentUnits,
                                    total = totalUnits,
                                    prefix = "正在复制 ${entry.name}"
                                )
                            )
                        }
                    },
                    shouldContinue = shouldContinue
                )
                if (write.isFailure) {
                    throw (write.exceptionOrNull() ?: Exception("写入失败"))
                }
                if (!write.getOrDefault(false)) {
                    throw Exception("写入失败")
                }
                progressMutex.withLock {
                    completedUnits += fileTotalUnits
                    completedBytes += entry.size.coerceAtLeast(0L)
                    progressTracker.setDone(completedBytes)
                }
            }

            emitProgress(totalUnits, totalUnits, destPath, "复制完成")
            Result.success(true)
        } catch (cancel: CancellationException) {
            Result.failure(cancel)
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    /**
     * 计算文件传输需要的分片数量
     * Calculate the number of chunks needed for file transfer
     *
     * @param chunkSize 分片大小，默认使用 MAX_LENGTH
     * @return 分片数量
     */
    fun getChunkCount(chunkSize: Int = MAX_LENGTH): Int {
        return if (size <= 0) 0 else ceil(size / chunkSize.toFloat()).toInt()
    }

    /**
     * 计算指定分片索引的偏移量范围
     * Calculate the offset range for a specific chunk index
     *
     * @param chunkIndex 分片索引（从0开始）
     * @param chunkSize 分片大小，默认使用 MAX_LENGTH
     * @return Pair(startOffset, endOffset) - 起始偏移量和结束偏移量
     */
    fun getChunkOffsets(chunkIndex: Int, chunkSize: Int = MAX_LENGTH): Pair<Long, Long> {
        val startOffset = chunkIndex * chunkSize.toLong()
        val endOffset = minOf((chunkIndex + 1) * chunkSize.toLong(), size)
        return Pair(startOffset, endOffset)
    }

    suspend fun copyTo(
        task: Task,
        destPath: String,
        taskState: TaskState
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")

        suspend fun ensureRunning() {
            if (!taskState.awaitIfPaused(task.key)) {
                if (taskState.isTaskCancelled(task.key)) {
                    throw cancellation
                }
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw cancellation
            }
        }

        fun beginRuntimeByteMetrics(totalBytes: Long) {
            taskState.ensureRuntimeByteMetrics(task, totalBytes.coerceAtLeast(0L))
        }

        fun startRuntimeByteItem(path: String, totalBytes: Long) {
            taskState.startRuntimeByteItem(task, path, totalBytes.coerceAtLeast(0L))
        }

        fun updateRuntimeByteItem(path: String, doneBytes: Long) {
            taskState.putRuntimeByteProgress(task, path, doneBytes.coerceAtLeast(0L))
        }

        fun finishRuntimeByteItem(path: String, totalBytes: Long) {
            taskState.finishRuntimeByteItem(task, path, totalBytes.coerceAtLeast(0L))
        }

        fun clearRuntimeByteItem(path: String) {
            taskState.clearRuntimeByteItem(task, path)
        }

        var successCount = 0
        var failureCount = 0

        fun retryEntry(src: FileSimpleInfo, targetPath: String): app.filemanager.ui.state.main.TaskRetryEntry {
            return buildCopyRetryEntry(
                taskType = task.taskType,
                src = src,
                dest = buildRetryFileSimpleInfo(
                    path = targetPath,
                    protocol = FileProtocol.Local,
                    protocolId = "",
                    isDirectory = src.isDirectory,
                )
            )
        }

        fun markSuccess(src: FileSimpleInfo, targetPath: String) {
            taskState.removeResult(task, targetPath)
        }

        fun markFailure(
            src: FileSimpleInfo,
            targetPath: String,
            message: String,
            fallback: String,
        ): String {
            return taskState.recordRetryFailure(
                task = task,
                entry = retryEntry(src, targetPath),
                message = message,
                fallback = fallback,
            )
        }

        class UploadProgressTracker(
            private val totalBytes: Long,
            private val defaultTotalBlocks: Int
        ) {
            private val startMs = Clock.System.now().toEpochMilliseconds()
            private val samples = ArrayDeque<Pair<Long, Long>>()

            fun build(doneBytes: Long, doneBlocks: Int, totalBlocks: Int = defaultTotalBlocks): String {
                val now = Clock.System.now().toEpochMilliseconds()
                val normalizedDoneBytes = doneBytes.coerceIn(0L, totalBytes)
                samples.addLast(now to normalizedDoneBytes)
                while (samples.size > 1 && now - samples.first().first > 1_500L) {
                    samples.removeFirst()
                }

                val oldestSample = samples.firstOrNull() ?: (startMs to 0L)
                val windowElapsed = now - oldestSample.first
                val windowBytes = (normalizedDoneBytes - oldestSample.second).coerceAtLeast(0L)
                val speedBps = if (windowElapsed >= 200L && windowBytes > 0L) {
                    (windowBytes * 1000.0) / windowElapsed
                } else {
                    val elapsed = maxOf(1L, now - startMs)
                    (normalizedDoneBytes * 1000.0) / elapsed
                }
                val remainingBytes = (totalBytes - normalizedDoneBytes).coerceAtLeast(0L)
                val etaMs = if (speedBps > 0) {
                    ((remainingBytes / speedBps) * 1000).toLong()
                } else {
                    -1L
                }
                val normalizedBlocks = doneBlocks.coerceAtMost(totalBlocks)
                return "传输进度 ${normalizedDoneBytes.formatPercent(totalBytes)} ($normalizedBlocks/$totalBlocks), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
            }
        }

        // 复制文件
        if (!isDirectory) {
            val targetFilePath = path.replaceFirst(path, destPath)
            val totalBlocks = getChunkCount()
            val progressTracker = UploadProgressTracker(size, totalBlocks)
            beginRuntimeByteMetrics(size)
            startRuntimeByteItem(targetFilePath, size)
            taskState.putResult(task, targetFilePath, "开始传输")
            return try {
                ensureRunning()
                writeToFile(
                    targetFilePath,
                    onProgress = { current, total, doneBytes ->
                        ensureRunning()
                        val actualTotalBlocks = maxOf(totalBlocks, total)
                        taskState.putValue(task, "progressMax", actualTotalBlocks.toString())
                        taskState.putValue(task, "progressCur", current.toString())
                        updateRuntimeByteItem(targetFilePath, doneBytes)
                        taskState.putResult(
                            task,
                            targetFilePath,
                            progressTracker.build(
                                doneBytes = doneBytes,
                                doneBlocks = current,
                                totalBlocks = actualTotalBlocks
                            )
                        )
                    },
                    shouldContinue = {
                        ensureRunning()
                        true
                    }
                ).onSuccess { success ->
                    if (success) {
                        successCount++
                        finishRuntimeByteItem(targetFilePath, size)
                        markSuccess(this, targetFilePath)
                    } else {
                        failureCount++
                        clearRuntimeByteItem(targetFilePath)
                        markFailure(this, targetFilePath, "写入失败", "写入失败")
                    }
                }
                    .onFailure { item ->
                        clearRuntimeByteItem(targetFilePath)
                        if (item is CancellationException) throw item
                        markFailure(this, targetFilePath, item.message ?: "", "写入失败")
                        failureCount++
                    }
                Result.success(successCount == 1 && failureCount == 0)
            } catch (cancel: CancellationException) {
                Result.failure(cancel)
            }
        }

        // 复制文件夹
        var plannedEntries = 0
        var plannedBytes = 0L
        var firstFailedPath: String? = null
        var firstError: String? = null
        val progressMutex = Mutex()

        fun recordFailure(path: String, message: String) {
            val normalizedMessage = message.ifBlank { "写入失败" }
            taskState.putResult(task, path, normalizedMessage)
            if (firstFailedPath == null) {
                firstFailedPath = path
            }
            if (firstError == null) {
                firstError = normalizedMessage
            }
        }

        suspend fun recordDirectorySuccess(src: FileSimpleInfo, targetPath: String) {
            progressMutex.withLock {
                successCount++
                markSuccess(src, targetPath)
                taskState.putValue(task, "progressCur", (successCount + failureCount).toString())
            }
        }

        suspend fun recordEntryFailure(
            src: FileSimpleInfo,
            targetPath: String,
            message: String,
            fallback: String,
        ) {
            progressMutex.withLock {
                failureCount++
                val normalizedMessage = markFailure(
                    src = src,
                    targetPath = targetPath,
                    message = message,
                    fallback = fallback,
                )
                recordFailure(targetPath, normalizedMessage)
                taskState.putValue(task, "progressCur", (successCount + failureCount).toString())
            }
        }

        suspend fun processDirectoryEntry(entry: FileSimpleInfo) {
            ensureRunning()
            val normalizedEntry = entry.withCopy(protocol = protocol, protocolId = protocolId)
            val targetPath = entry.path.replaceFirst(path, destPath)
            taskState.putCreatingFolderProgress(task, targetPath)
            val result = FileUtils.createFolder(targetPath)
            if (result.isSuccess && result.getOrDefault(false)) {
                recordDirectorySuccess(normalizedEntry, targetPath)
            } else {
                recordEntryFailure(
                    src = normalizedEntry,
                    targetPath = targetPath,
                    message = result.exceptionOrNull()?.message ?: "文件夹创建失败",
                    fallback = "文件夹创建失败",
                )
            }
        }

        suspend fun copyFileEntry(entry: FileSimpleInfo) {
            ensureRunning()
            val normalizedEntry = entry.withCopy(protocol = protocol, protocolId = protocolId)
            val targetPath = entry.path.replaceFirst(path, destPath)
            val totalBlocks = entry.getChunkCount()
            val progressTracker = UploadProgressTracker(entry.size, totalBlocks)
            startRuntimeByteItem(targetPath, entry.size)
            taskState.putResult(task, targetPath, "开始传输")
            val write = entry.writeToFile(
                targetPath,
                onProgress = { current, total, doneBytes ->
                    ensureRunning()
                    updateRuntimeByteItem(targetPath, doneBytes)
                    taskState.putResult(
                        task,
                        targetPath,
                        progressTracker.build(
                            doneBytes = doneBytes,
                            doneBlocks = current,
                            totalBlocks = maxOf(totalBlocks, total)
                        )
                    )
                },
                shouldContinue = {
                    ensureRunning()
                    true
                }
            )

            if (write.isSuccess && write.getOrDefault(false)) {
                progressMutex.withLock {
                    successCount++
                    finishRuntimeByteItem(targetPath, entry.size)
                    markSuccess(normalizedEntry, targetPath)
                    taskState.putValue(task, "progressCur", (successCount + failureCount).toString())
                }
            } else {
                val failure = write.exceptionOrNull()
                if (failure is CancellationException) throw failure
                clearRuntimeByteItem(targetPath)
                recordEntryFailure(
                    src = normalizedEntry,
                    targetPath = targetPath,
                    message = failure?.message ?: "写入失败",
                    fallback = "写入失败",
                )
            }
        }

        suspend fun enqueueTraversalBatch(
            entries: List<FileSimpleInfo>,
        ) {
            if (entries.isEmpty()) return
            val normalizedEntries = entries.sortedWith(
                compareBy<FileSimpleInfo> { item -> !item.isDirectory }
                    .thenBy { item -> item.path.pathLevel() }
            )
            normalizedEntries.filter { it.isDirectory }.forEach { entry ->
                processDirectoryEntry(entry)
            }
            taskState.removeResult(task, "")
            val files = normalizedEntries.filterNot { it.isDirectory }
            processItemsAdaptive(
                items = files,
                config = resolveOperationParallelism(TraversalEndpointKind.Local),
                ensureRunning = { ensureRunning() },
                dynamicMaxParallelismProvider = {
                    resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Local)
                },
            ) { entry ->
                copyFileEntry(entry)
            }
        }

        taskState.putCopyScanProgress(task)
        val traversalEntries: List<FileSimpleInfo>

        try {
            traversalEntries = collectLocalDirectoryEntriesAdaptive(
                root = this,
                ensureRunning = { ensureRunning() },
                onScanProgress = taskState.buildCopyScanProgressPublisher(task),
                onEntriesDiscovered = { entries ->
                    plannedEntries += entries.size
                    plannedBytes += entries
                        .asSequence()
                        .filterNot { item -> item.isDirectory }
                        .sumOf { item -> item.size.coerceAtLeast(0L) }
                    taskState.putCopyScanProgress(task, plannedEntries)
                },
            )
        } catch (cancel: CancellationException) {
            return Result.failure(cancel)
        } catch (error: Throwable) {
            val message = markFailure(this, destPath, error.message ?: "读取失败", "读取失败")
            taskState.putResult(task, destPath, message)
            return Result.failure(error)
        }

        val resolvedProgressMax = plannedEntries.coerceAtLeast(1)
        beginRuntimeByteMetrics(plannedBytes)
        taskState.putValue(task, "progressMax", resolvedProgressMax.toString())
        taskState.putValue(task, "progressCur", "0")

        taskState.putCreatingFolderProgress(task, destPath)
        val rootFolder = FileUtils.createFolder(destPath)
        if (rootFolder.isFailure || !rootFolder.getOrDefault(false)) {
            taskState.putValue(task, "progressCur", "1")
            markFailure(
                this,
                destPath,
                rootFolder.exceptionOrNull()?.message ?: "文件夹创建失败",
                "文件夹创建失败",
            )
            return Result.failure(rootFolder.exceptionOrNull() ?: Exception("文件夹创建失败"))
        }

        if (plannedEntries == 0) {
            taskState.putValue(task, "progressCur", "1")
            taskState.removeResult(task, "")
            taskState.removeResult(task, destPath)
            return Result.success(true)
        }

        return try {
            enqueueTraversalBatch(traversalEntries)
            taskState.removeResult(task, "")
            if (failureCount > 0) {
                val summary = buildBatchTaskFailureMessage(
                    operation = "复制",
                    failureCount = failureCount,
                    firstFailedPath = firstFailedPath,
                    firstError = firstError,
                )
                taskState.putResult(task, destPath, summary)
                Result.failure(Exception(summary))
            } else {
                taskState.removeResult(task, destPath)
                Result.success(successCount == plannedEntries)
            }
        } catch (cancel: CancellationException) {
            Result.failure(cancel)
        } catch (error: Throwable) {
            val message = markFailure(this, destPath, error.message ?: "读取失败", "读取失败")
            taskState.putResult(task, destPath, message)
            Result.failure(error)
        }
    }

    /**
     * 计算文件复制时的目标路径（不包含文件名）
     * Calculate the destination directory path for file copying (excluding filename)
     *
     * @param srcBasePath 源文件的基础路径
     * @param destBasePath 目标文件的基础路径
     * @return 目标目录路径，末尾不包含文件名
     */
    fun getDestinationDirectoryPath(
        srcBasePath: String,
        destBasePath: String
    ): String {
        return path.replaceFirst(srcBasePath, destBasePath)
            .replaceLast(name, "")
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FileInfo(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val description: String = "",
    @ProtoNumber(3) val isDirectory: Boolean,
    @ProtoNumber(4) val isHidden: Boolean,
    @ProtoNumber(5) val path: String,
    @ProtoNumber(6) val mineType: String,
    @ProtoNumber(7) val size: Long,
    @ProtoNumber(8) val permissions: Int,
    @ProtoNumber(9) val user: String,
    @ProtoNumber(10) val userGroup: String,
    @ProtoNumber(11) val createdDate: Long,
    @ProtoNumber(12) val updatedDate: Long,
    @ProtoNumber(13) var protocol: FileProtocol = FileProtocol.Local,
    @ProtoNumber(14) var protocolId: String = "",
) {
    companion object {
        fun nullFileInfo() = FileInfo(
            name = "",
            description = "",
            isDirectory = false,
            isHidden = false,
            path = "",
            mineType = "",
            size = 0,
            permissions = 0,
            user = "",
            userGroup = "",
            createdDate = 0,
            updatedDate = 0
        )

        fun pathFileInfo(path: String) = FileInfo(
            name = path,
            description = "",
            isDirectory = true,
            isHidden = false,
            path = path,
            mineType = "",
            size = 0,
            permissions = 0,
            user = "",
            userGroup = "",
            createdDate = 0,
            updatedDate = 0
        )
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FileSizeInfo(
    @ProtoNumber(1) val fileSize: Long = 0,
    @ProtoNumber(2) val fileCount: Long = 0,
    @ProtoNumber(3) val folderCount: Long = 0,
    @ProtoNumber(4) val totalSpace: Long = 0,
    @ProtoNumber(5) val freeSpace: Long = 0,
)
