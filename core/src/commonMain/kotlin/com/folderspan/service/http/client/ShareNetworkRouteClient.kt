package com.folderspan.service.http.client

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.formatDuration
import com.folderspan.extensions.formatPercent
import com.folderspan.extensions.formatSpeed
import com.folderspan.service.http.server.linkshare.LINK_SHARE_PASSWORD_HEADER
import com.folderspan.service.operation.TraversalEndpointKind
import com.folderspan.service.operation.TraversalScanProgress
import com.folderspan.service.operation.collectDirectoryEntriesAdaptive
import com.folderspan.service.operation.processItemsAdaptive
import com.folderspan.service.operation.resolveOperationParallelism
import com.folderspan.service.operation.resolveOperationRuntimeMaxParallelism
import com.folderspan.service.operation.resolveTraversalParallelism
import com.folderspan.service.operation.resolveTraversalRuntimeMaxParallelism
import com.folderspan.security.DestinationOperation
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.checkedTransferEndOffset
import com.folderspan.security.joinValidatedTransferPath
import com.folderspan.security.parseTransferRelativePath
import com.folderspan.security.requireDeclaredTransferBytes
import com.folderspan.security.resolveContainedTransferPath
import com.folderspan.service.network.readBoundedText
import com.folderspan.ui.state.main.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.util.date.*
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

internal fun calculateCompletedBlocks(doneBytes: Long, totalBytes: Long, maxChunkSize: Int, totalBlocks: Long): Long {
    if (totalBlocks <= 0L) return 0L
    if (totalBytes <= 0L) return totalBlocks
    val normalizedBytes = doneBytes.coerceIn(0L, totalBytes)
    val blockSize = maxChunkSize.toLong().coerceAtLeast(1L)
    val completedBlocks = (normalizedBytes + blockSize - 1L) / blockSize
    return completedBlocks.coerceIn(0L, totalBlocks)
}

internal fun validateShareNetworkListItemCount(
    itemCount: Int,
    maxItems: Int = NetworkSecurityDefaults.networkWork.maxParsedItems,
) {
    if (itemCount > maxItems) {
        throw SecurityBoundaryException(
            code = "RESPONSE_ITEMS",
            message = "Remote listing exceeds the configured item limit",
        )
    }
}

class ShareNetworkRouteClient(
    baseUrl: String,
    private val password: String,
    private val userAgent: String,
    private val httpClient: HttpClient = createNoProxyHttpClient {
        expectSuccess = false
    },
    private val json: Json = Json { ignoreUnknownKeys = true },
) : KoinComponent {
    private val baseUrl = requireSecureLinkShareBaseUrl(baseUrl)
    internal val requestRegistry = HttpClientRequestRegistry()
    private val taskState: TaskState by inject()

    private suspend fun <T> withBlockingFileIo(block: () -> T): T = withContext(Dispatchers.Default) {
        block()
    }

    /**
     * 断开链接分享会话，并取消未完成请求。
     *
     * @return 是否已触发断开流程。
     */
    fun disconnect(): Boolean {
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            runCatching { requestRegistry.cancelAll("链接分享断开") }
        }
        return true
    }

    /**
     * 获取指定路径的文件列表（JSON）。
     *
     * @param path 目标路径。
     * @param requestId 请求标识，用于覆盖/取消同 ID 请求。
     * @param batchId 批次标识，用于批量取消请求。
     * @return 文件列表结果。
     */
    suspend fun getList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>> {
        return requestRegistry.trackResult(requestId, batchId) {
            try {
                val response = httpClient.get {
                    applyRequestDefaults(path)
                    accept(ContentType.Application.Json)
                }
                if (!response.status.isSuccess()) {
                    val error = readHttpResponseException(response)
                    LogKit.w("链接分享列表失败: HTTP ${response.status.value} ${error.message}")
                    return@trackResult Result.failure(error)
                }
                val text = response.readBoundedText().text
                val list = json.decodeFromString<List<FileSimpleInfo>>(text)
                validateShareNetworkListItemCount(list.size)
                Result.success(list)
            } catch (e: CancellationException) {
                Result.failure(e)
            } catch (e: Exception) {
                LogKit.e("链接分享列表异常: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    /**
     * 递归遍历指定路径下的所有文件和文件夹。
     *
     * @param path 要遍历的目录路径。
     * @param requestId 可选请求 ID。
     * @param batchId 可选批次 ID，用于批量取消请求。
     * @return Flow，发射每个子目录的文件列表。
     */
    fun traversePath(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Flow<Result<List<FileSimpleInfo>>> = traversePathInternal(
        path = path,
        requestId = requestId,
        batchId = batchId,
    )

    private fun traversePathInternal(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
        onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
    ): Flow<Result<List<FileSimpleInfo>>> = channelFlow {
        val rootPath = normalizeSharePath(path)

        try {
            collectDirectoryEntriesAdaptive(
                root = FileSimpleInfo.pathFileSimpleInfo(rootPath).withCopy(protocol = FileProtocol.Share),
                config = resolveTraversalParallelism(TraversalEndpointKind.Share),
                pathSeparator = "/",
                ensureRunning = {
                    currentCoroutineContext().ensureActive()
                },
                onScanProgress = onScanProgress,
                onEntriesDiscovered = { entries ->
                    if (entries.isNotEmpty()) {
                        send(Result.success(entries))
                    }
                },
                dynamicMaxParallelismProvider = {
                    resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Share)
                },
            ) { directory ->
                getList(directory.path, requestId = requestId, batchId = batchId)
                    .map { entries ->
                        entries.map { entry ->
                            entry.withCopy(protocol = FileProtocol.Share)
                        }
                    }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogKit.e("链接分享遍历异常: ${e.message}", e)
            send(Result.failure(e))
        }
    }

    /**
     * 从链接分享源复制文件/文件夹到本地目标。
     * - 单文件：分块下载写入本地，更新任务进度与日志。
     * - 文件夹：遍历目录树，先创建目录，再并发下载文件。
     *
     * @param task 任务对象，用于进度追踪与取消控制。
     * @param srcFileSimpleInfo 源文件/目录信息。
     * @param destFileSimpleInfo 目标文件/目录信息。
     * @return 复制是否成功。
     */
    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")
        fun markCopySuccess(src: FileSimpleInfo, dest: FileSimpleInfo) {
            taskState.removeResult(task, dest.path)
        }

        fun markCopyFailure(src: FileSimpleInfo, dest: FileSimpleInfo, message: String, fallback: String): String {
            return taskState.recordRetryFailure(
                task = task,
                entry = buildCopyRetryEntry(task.taskType, src, dest),
                message = message,
                fallback = fallback,
            )
        }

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

        taskState.putValue(task, "path", destFileSimpleInfo.path)
        taskState.ensureRuntimeByteMetrics(task, 0L)
        val destinationRootPath = resolveContainedTransferPath(
            authorizedRoot = destFileSimpleInfo.path,
            relativePath = UntrustedRelativePath.root(),
            operation = if (srcFileSimpleInfo.isDirectory) {
                DestinationOperation.Create
            } else {
                DestinationOperation.Write
            },
        ).getOrElse { error -> return Result.failure(error) }

        if (srcFileSimpleInfo.isDirectory) {
            return try {
                coroutineScope {
                    val batchId = "share-copy:${task.key}"
                    val rootPath = normalizeSharePath(srcFileSimpleInfo.path)
                    val progressMutex = Mutex()
                    val progressStep = 20
                    val progressIntervalMs = 500L

                    var discovered = 0
                    var processed = 0
                    var successCount = 0
                    var failureCount = 0
                    var firstFailedPath: String? = null
                    var firstError: String? = null
                    var emittedMax = 0
                    var lastMaxUpdateMs = 0L
                    var plannedBytes = 0L
                    val discoveredFiles = mutableListOf<ShareNetworkEntry>()

                    suspend fun updateProgressMax(force: Boolean = false) {
                        progressMutex.withLock {
                            val now = getTimeMillis()
                            if (!force && discovered % progressStep != 0 && now - lastMaxUpdateMs < progressIntervalMs) {
                                return
                            }
                            lastMaxUpdateMs = now
                            emittedMax = discovered
                            taskState.putCopyScanProgress(task, discovered)
                        }
                    }

                    suspend fun updateProgress(success: Boolean, destPath: String, message: String = "") {
                        progressMutex.withLock {
                            processed++
                            taskState.putValue(task, "path", destPath)
                            if (success) {
                                successCount++
                                if (message.isNotEmpty()) {
                                    taskState.putResult(task, destPath, message)
                                } else {
                                    taskState.removeResult(task, destPath)
                                }
                            } else {
                                failureCount++
                                val errorText = message.ifEmpty { "复制失败" }
                                if (firstFailedPath == null) {
                                    firstFailedPath = destPath
                                }
                                if (firstError == null) {
                                    firstError = errorText
                                }
                            }
                            val now = getTimeMillis()
                            if (processed > emittedMax) {
                                emittedMax = discovered
                                lastMaxUpdateMs = now
                                taskState.putValue(task, "progressMax", emittedMax.toString())
                            }
                            taskState.putValue(task, "progressCur", processed.toString())
                        }
                    }

                    fun buildEntry(entry: FileSimpleInfo): ShareNetworkEntry? {
                        val relativeEncoded = buildRelativePath(rootPath, entry.path)
                        if (relativeEncoded.isBlank() || relativeEncoded == "/") return null
                        val relativeDecoded =
                            runCatching { relativeEncoded.decodeURLPart() }.getOrDefault(relativeEncoded)
                        return ShareNetworkEntry(
                            entry,
                            parseTransferRelativePath(relativeDecoded),
                        )
                    }

                    taskState.putValue(task, "progressCur", "0")
                    taskState.putValue(task, "progressMax", "0")
                    taskState.putValue(task, "path", destFileSimpleInfo.path)

                    ensureRunning()
                    val rootResult = withBlockingFileIo {
                        FileUtils.createFolder(destinationRootPath)
                    }
                    if (rootResult.isFailure || !rootResult.getOrDefault(false)) {
                        val message = rootResult.exceptionOrNull().toTaskFailureMessage("文件夹创建失败")
                        markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message.ifEmpty { "文件夹创建失败" }, "文件夹创建失败")
                        return@coroutineScope Result.failure(rootResult.exceptionOrNull() ?: Exception("文件夹创建失败"))
                    }

                    suspend fun copyDiscoveredFile(entry: ShareNetworkEntry) {
                        ensureRunning()
                        val destPath = resolveContainedTransferPath(
                            authorizedRoot = destinationRootPath,
                            relativePath = entry.relativePath,
                            operation = DestinationOperation.Write,
                        ).getOrElse { error -> throw error }
                        taskState.putValue(task, "path", destPath)
                        val totalBytes = entry.info.size
                        val totalBlocks = maxOf(1, entry.info.getChunkCount(HttpRouteClientManager.MAX_LENGTH)).toLong()
                        val startMs = getTimeMillis()
                        val rateSampler = TaskProgressRateSampler(initialAt = startMs)
                        var lastLogMs = startMs
                        var doneBytes = 0L
                        taskState.startRuntimeByteItem(task, destPath, totalBytes)
                        if (totalBytes > 0L) {
                            taskState.putResult(task, destPath, "开始下载")
                        }
                        val downloadResult = writeBytes(
                                path = entry.info.path,
                                batchId = batchId,
                                expectedBytes = entry.info.size,
                                onChunk = { chunk, offset, _ ->
                                    ensureRunning()
                                    val currentDestPath = resolveContainedTransferPath(
                                        authorizedRoot = destinationRootPath,
                                        relativePath = entry.relativePath,
                                        operation = DestinationOperation.Write,
                                    ).getOrElse { error -> return@writeBytes Result.failure(error) }
                                    val writeResult = FileUtils.writeBytes(
                                        currentDestPath,
                                        entry.info.size,
                                        chunk,
                                        offset,
                                    )
                                    if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                                        return@writeBytes Result.failure(
                                            writeResult.exceptionOrNull() ?: Exception("写入失败")
                                        )
                                    }
                                    doneBytes += chunk.size
                                    val completedBlocks = calculateCompletedBlocks(
                                        doneBytes = doneBytes,
                                        totalBytes = totalBytes,
                                        maxChunkSize = HttpRouteClientManager.MAX_LENGTH,
                                        totalBlocks = totalBlocks
                                    )
                                    val now = getTimeMillis()
                                    if (now - lastLogMs >= 1000 || doneBytes >= totalBytes) {
                                        val rateSample = rateSampler.update(
                                            completed = doneBytes,
                                            total = totalBytes,
                                            now = now,
                                            force = totalBytes in 1..doneBytes,
                                        )
                                        val resultText =
                                            "下载进度 ${doneBytes.formatPercent(totalBytes)} (${completedBlocks}/${totalBlocks}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
                                        taskState.putResult(task, destPath, resultText)
                                        taskState.putRuntimeByteProgress(task, destPath, doneBytes)
                                        lastLogMs = now
                                    }
                                    Result.success(Unit)
                                }
                        )
                        val result = if (downloadResult.isSuccess &&
                            downloadResult.getOrDefault(false) &&
                            entry.info.size == 0L
                        ) {
                            val currentDestPath = resolveContainedTransferPath(
                                authorizedRoot = destinationRootPath,
                                relativePath = entry.relativePath,
                                operation = DestinationOperation.Create,
                            ).getOrElse { error -> throw error }
                            withBlockingFileIo { FileUtils.createFile(currentDestPath) }
                        } else {
                            downloadResult
                        }
                        val success = result.isSuccess && result.getOrDefault(false)
                        val message = if (success) "" else result.exceptionOrNull().toTaskFailureMessage("复制失败")
                        if (success) {
                            taskState.finishRuntimeByteItem(task, destPath, totalBytes)
                            markCopySuccess(
                                src = entry.info.copy(
                                    protocol = srcFileSimpleInfo.protocol,
                                    protocolId = srcFileSimpleInfo.protocolId,
                                ),
                                dest = buildRetryFileSimpleInfo(
                                    path = destPath,
                                    protocol = destFileSimpleInfo.protocol,
                                    protocolId = destFileSimpleInfo.protocolId,
                                    isDirectory = false,
                                ),
                            )
                        } else {
                            markCopyFailure(
                                src = entry.info.copy(
                                    protocol = srcFileSimpleInfo.protocol,
                                    protocolId = srcFileSimpleInfo.protocolId,
                                ),
                                dest = buildRetryFileSimpleInfo(
                                    path = destPath,
                                    protocol = destFileSimpleInfo.protocol,
                                    protocolId = destFileSimpleInfo.protocolId,
                                    isDirectory = false,
                                ),
                                message = message,
                                fallback = "复制失败",
                            )
                            taskState.clearRuntimeByteItem(task, destPath)
                        }
                        updateProgress(success, destPath, message)
                    }

                    taskState.putCopyScanProgress(task)
                    var traversalError: String? = null
                    traversePathInternal(
                        path = rootPath,
                        batchId = batchId,
                        onScanProgress = taskState.buildCopyScanProgressPublisher(task),
                    ).collect { result ->
                        ensureRunning()
                        if (result.isFailure) {
                            traversalError = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                ?: "遍历源目录失败"
                            LogKit.w("链接分享遍历失败: $traversalError")
                            return@collect
                        }

                        val list = result.getOrDefault(emptyList())
                        if (list.isEmpty()) return@collect

                        val dirEntries = mutableListOf<ShareNetworkEntry>()
                        for (entry in list) {
                            val normalizedPath = normalizeSharePath(entry.path)
                            entry.path = normalizedPath
                            val model = buildEntry(entry) ?: continue
                            if (entry.isDirectory) {
                                discovered++
                                updateProgressMax()
                                dirEntries.add(model)
                            } else {
                                discovered++
                                plannedBytes += entry.size.coerceAtLeast(0L)
                                taskState.updateRuntimeByteMetrics(task, plannedBytes)
                                updateProgressMax()
                                discoveredFiles += model
                            }
                        }

                        if (dirEntries.isNotEmpty()) {
                            for (chunk in dirEntries.chunked(30)) {
                                for ((info, relativePath) in chunk) {
                                    ensureRunning()
                                    val destPath = resolveContainedTransferPath(
                                        authorizedRoot = destinationRootPath,
                                        relativePath = relativePath,
                                        operation = DestinationOperation.Create,
                                    ).getOrElse { error -> throw error }
                                    taskState.putCreatingFolderProgress(task, destPath)
                                    val result = withBlockingFileIo { FileUtils.createFolder(destPath) }
                                    result.fold(
                                        onSuccess = { created ->
                                            if (created) {
                                                val sourcePath = normalizeSharePath(info.path)
                                                markCopySuccess(
                                                    src = buildRetryFileSimpleInfo(
                                                        path = sourcePath,
                                                        protocol = srcFileSimpleInfo.protocol,
                                                        protocolId = srcFileSimpleInfo.protocolId,
                                                        isDirectory = true,
                                                    ),
                                                    dest = buildRetryFileSimpleInfo(
                                                        path = destPath,
                                                        protocol = destFileSimpleInfo.protocol,
                                                        protocolId = destFileSimpleInfo.protocolId,
                                                        isDirectory = true,
                                                    ),
                                                )
                                            }
                                            updateProgress(created, destPath, if (created) "" else "创建失败")
                                        },
                                        onFailure = { failure ->
                                            markCopyFailure(
                                                src = buildRetryFileSimpleInfo(
                                                    path = normalizeSharePath(info.path),
                                                    protocol = srcFileSimpleInfo.protocol,
                                                    protocolId = srcFileSimpleInfo.protocolId,
                                                    isDirectory = true,
                                                ),
                                                dest = buildRetryFileSimpleInfo(
                                                    path = destPath,
                                                    protocol = destFileSimpleInfo.protocol,
                                                    protocolId = destFileSimpleInfo.protocolId,
                                                    isDirectory = true,
                                                ),
                                                message = failure.message.orEmpty(),
                                                fallback = "创建失败",
                                            )
                                            updateProgress(false, destPath, failure.message.orEmpty())
                                        }
                                    )
                                }
                            }
                            taskState.removeResult(task, "")
                        }
                    }
                    taskState.removeResult(task, "")

                    val sourceTraversalError = traversalError
                    if (sourceTraversalError != null) {
                        markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, sourceTraversalError, "遍历源目录失败")
                        return@coroutineScope Result.failure(Exception(sourceTraversalError))
                    }

                    if (discovered == 0) {
                        taskState.putValue(task, "progressMax", "1")
                        taskState.putValue(task, "progressCur", "1")
                        return@coroutineScope Result.success(true)
                    }

                    processItemsAdaptive(
                        items = discoveredFiles,
                        config = resolveOperationParallelism(TraversalEndpointKind.Share),
                        ensureRunning = { ensureRunning() },
                        dynamicMaxParallelismProvider = {
                            resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Share)
                        },
                    ) { entry ->
                        copyDiscoveredFile(entry)
                    }

                    updateProgressMax(force = true)
                    taskState.putValue(task, "progressCur", processed.toString())
                    if (failureCount > 0) {
                        val summary = buildBatchTaskFailureMessage(
                            operation = "复制",
                            failureCount = failureCount,
                            firstFailedPath = firstFailedPath,
                            firstError = firstError,
                        )
                        taskState.putResult(task, destFileSimpleInfo.path, summary)
                        Result.failure(Exception(summary))
                    } else {
                        taskState.removeResult(task, destFileSimpleInfo.path)
                        Result.success(successCount == discovered)
                    }
                }
            } catch (e: CancellationException) {
                Result.failure(e)
            }
        }

        val maxChunkSize = HttpRouteClientManager.MAX_LENGTH
        val totalChunks = maxOf(1, srcFileSimpleInfo.getChunkCount(maxChunkSize))
        taskState.putValue(task, "progressMax", totalChunks.toString())
        taskState.putValue(task, "progressCur", "0")
        val totalBytes = runCatching {
            requireDeclaredTransferBytes(srcFileSimpleInfo.size.coerceAtLeast(0L))
        }.getOrElse { error -> return Result.failure(error) }
        val startMs = getTimeMillis()
        val rateSampler = TaskProgressRateSampler(initialAt = startMs)
        var lastLogMs = startMs
        var doneBytes = 0L
        var lastChunk = 0

        return try {
            if (totalBytes > 0L) {
                taskState.putResult(task, destFileSimpleInfo.path, "开始下载")
            }
            val result = writeBytes(
                path = srcFileSimpleInfo.path,
                requestId = task.key.toString(),
                expectedBytes = totalBytes,
                onChunk = { chunk, offset, _ ->
                    ensureRunning()
                    val nextDoneBytes = checkedTransferEndOffset(
                        offset = doneBytes,
                        chunkBytes = chunk.size,
                        maxBytes = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
                    )
                    if (offset != doneBytes || nextDoneBytes > totalBytes) {
                        return@writeBytes Result.failure(
                            SecurityBoundaryException(
                                code = "TRANSFER_FILE_BYTES",
                                message = "链接分享响应与声明的文件大小不一致",
                            ),
                        )
                    }
                    val currentDestPath = resolveContainedTransferPath(
                        authorizedRoot = destFileSimpleInfo.path,
                        relativePath = UntrustedRelativePath.root(),
                        operation = DestinationOperation.Write,
                    ).getOrElse { error -> return@writeBytes Result.failure(error) }
                    val writeResult = FileUtils.writeBytes(
                        currentDestPath,
                        srcFileSimpleInfo.size,
                        chunk,
                        offset,
                    )
                    if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                        return@writeBytes Result.failure(writeResult.exceptionOrNull() ?: Exception("写入失败"))
                    }
                    doneBytes = nextDoneBytes
                    val completedBlocks = calculateCompletedBlocks(
                        doneBytes = doneBytes,
                        totalBytes = totalBytes,
                        maxChunkSize = maxChunkSize,
                        totalBlocks = totalChunks.toLong()
                    )
                    val now = getTimeMillis()
                    if (now - lastLogMs >= 1000 || doneBytes >= totalBytes) {
                        val rateSample = rateSampler.update(
                            completed = doneBytes,
                            total = totalBytes,
                            now = now,
                            force = totalBytes in 1..doneBytes,
                        )
                        val resultText =
                            "下载进度 ${doneBytes.formatPercent(totalBytes)} (${completedBlocks}/${totalChunks}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
                        taskState.putResult(task, destFileSimpleInfo.path, resultText)
                        lastLogMs = now
                    }
                    val currentChunk = completedBlocks.toInt()
                    if (currentChunk != lastChunk) {
                        lastChunk = currentChunk
                        taskState.putValue(task, "progressCur", currentChunk.toString())
                    }
                    Result.success(Unit)
                }
            )
            if (result.isSuccess && result.getOrDefault(false) && doneBytes != totalBytes) {
                return Result.failure(
                    SecurityBoundaryException(
                        code = "TRANSFER_FILE_BYTES",
                        message = "链接分享响应在声明的文件大小之前提前结束",
                    ),
                )
            }
            if (result.isSuccess && result.getOrDefault(false) && totalBytes == 0L) {
                val currentDestPath = resolveContainedTransferPath(
                    authorizedRoot = destFileSimpleInfo.path,
                    relativePath = UntrustedRelativePath.root(),
                    operation = DestinationOperation.Create,
                ).getOrElse { error -> return Result.failure(error) }
                val createResult = withBlockingFileIo { FileUtils.createFile(currentDestPath) }
                if (createResult.isFailure || !createResult.getOrDefault(false)) {
                    return Result.failure(createResult.exceptionOrNull() ?: Exception("创建空文件失败"))
                }
            }
            if (result.isSuccess && result.getOrDefault(false)) {
                markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
            } else {
                markCopyFailure(
                    srcFileSimpleInfo,
                    destFileSimpleInfo,
                    result.exceptionOrNull().toTaskFailureMessage("复制失败"),
                    "复制失败",
                )
            }
            result
        } catch (e: CancellationException) {
            Result.failure(e)
        }
    }

    /**
     * 下载指定路径内容并回调分片数据。
     *
     * @param path 目标路径。
     * @param requestId 请求标识，用于覆盖/取消同 ID 请求。
     * @param batchId 批次标识，用于批量取消请求。
     * @param onChunk 分片回调：chunk/offset/contentLength。
     * @return 是否下载成功。
     */
    suspend fun writeBytes(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
        expectedBytes: Long? = null,
        maxBytes: Long = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
        onChunk: suspend (chunk: ByteArray, offset: Long, contentLength: Long?) -> Result<Unit>,
    ): Result<Boolean> {
        return requestRegistry.trackResult(requestId, batchId) {
            try {
                val boundedExpectedBytes = expectedBytes?.let { declared ->
                    requireDeclaredTransferBytes(declared, maxBytes)
                }
                httpClient.prepareRequest {
                    method = HttpMethod.Get
                    applyRequestDefaults(path)
                }.execute { response ->
                    if (!response.status.isSuccess()) {
                        val error = readHttpResponseException(response)
                        LogKit.w("链接分享下载失败: HTTP ${response.status.value} ${error.message}")
                        return@execute Result.failure(error)
                    }
                    val channel = response.bodyAsChannel()
                    val contentLength = response.contentLength()?.let { declared ->
                        requireDeclaredTransferBytes(declared, maxBytes)
                    }
                    if (contentLength != null && boundedExpectedBytes != null && contentLength != boundedExpectedBytes) {
                        return@execute Result.failure(
                            SecurityBoundaryException(
                                code = "TRANSFER_FILE_BYTES",
                                message = "链接分享响应大小与已列出的文件大小不一致",
                            ),
                        )
                    }
                    val buffer = ByteArray(HttpRouteClientManager.MAX_LENGTH)
                    var offset = 0L
                    while (true) {
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read <= 0) break
                        val nextOffset = checkedTransferEndOffset(
                            offset = offset,
                            chunkBytes = read,
                            maxBytes = maxBytes,
                        )
                        if (contentLength != null && nextOffset > contentLength) {
                            return@execute Result.failure(
                                SecurityBoundaryException(
                                    code = "TRANSFER_FILE_BYTES",
                                    message = "链接分享响应超过 Content-Length",
                                ),
                            )
                        }
                        val result = onChunk(buffer.copyOf(read), offset, contentLength)
                        if (result.isFailure) {
                            return@execute Result.failure(result.exceptionOrNull() ?: Exception("下载失败"))
                        }
                        offset = nextOffset
                    }
                    if (contentLength != null && offset != contentLength) {
                        return@execute Result.failure(
                            SecurityBoundaryException(
                                code = "TRANSFER_FILE_BYTES",
                                message = "链接分享响应在 Content-Length 之前提前结束",
                            ),
                        )
                    }
                    if (boundedExpectedBytes != null && offset != boundedExpectedBytes) {
                        return@execute Result.failure(
                            SecurityBoundaryException(
                                code = "TRANSFER_FILE_BYTES",
                                message = "链接分享响应未达到已列出的文件大小",
                            ),
                        )
                    }
                    Result.success(true)
                }
            } catch (e: Exception) {
                LogKit.e("链接分享下载异常: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    /**
     * 取消指定批次内的请求。
     *
     * @param batchId 批次标识。
     * @param reason 取消原因。
     * @return 实际取消的请求数量。
     */
    suspend fun cancelBatch(batchId: String, reason: String = "取消请求批次"): Int {
        return requestRegistry.cancelBatch(batchId, reason)
    }

    /**
     * 设置链接分享请求的通用参数（路径、UA、密码等）。
     *
     * @param path 目标路径。
     * @return Unit
     */
    private fun HttpRequestBuilder.applyRequestDefaults(path: String) {
        val normalizedPath = normalizePath(path)
        url.takeFrom(baseUrl)
        url.encodedPath = normalizedPath
        header("X-API-Request", "true")
        header(HttpHeaders.UserAgent, userAgent)
        if (password.isNotBlank()) {
            header(LINK_SHARE_PASSWORD_HEADER, password)
        }
    }

    /**
     * 规范化请求路径，确保以 "/" 开头。
     *
     * @param path 原始路径。
     * @return 规范化后的路径。
     */
    private fun normalizePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    /**
     * 内部临时条目，保存原始信息与解码后的相对路径。
     *
     * @property info 原始文件信息。
     * @property relativePath 解码后的相对路径。
     */
    private data class ShareNetworkEntry(
        val info: FileSimpleInfo,
        val relativePath: UntrustedRelativePath,
    )

    /**
     * 规范化分享路径，去除多余 "/" 并保留根目录。
     *
     * @param path 原始路径。
     * @return 规范化后的路径。
     */
    private fun normalizeSharePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        val normalized = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return if (normalized.length > 1) normalized.trimEnd('/') else normalized
    }

    /**
     * 计算相对于根目录的路径。
     *
     * @param rootPath 根目录路径。
     * @param fullPath 完整路径。
     * @return 相对路径（以 "/" 开头）。
     */
    private fun buildRelativePath(rootPath: String, fullPath: String): String {
        val normalizedRoot = normalizeSharePath(rootPath)
        val normalizedFull = normalizeSharePath(fullPath)
        val relative = if (normalizedRoot == "/") {
            normalizedFull
        } else if (normalizedFull.startsWith(normalizedRoot)) {
            normalizedFull.removePrefix(normalizedRoot)
        } else {
            normalizedFull
        }
        if (relative.isEmpty()) return ""
        return if (relative.startsWith("/")) relative else "/$relative"
    }

    /**
     * 将相对路径转换为本地目标路径。
     *
     * @param basePath 目标根路径。
     * @param relativePath 相对路径。
     * @return 本地目标路径。
     */
    private fun buildDestPath(
        basePath: String,
        relativePath: UntrustedRelativePath,
    ): String = joinValidatedTransferPath(
        rootPath = basePath,
        relativePath = relativePath,
        separator = PathUtils.getPathSeparator(),
    )
}

internal fun requireSecureLinkShareBaseUrl(value: String): String {
    val normalized = value.trim().trimEnd('/')
    require(normalized.startsWith("https://", ignoreCase = true)) {
        "LinkShare 仅允许 HTTPS 地址"
    }
    val authorityAndPath = normalized.substringAfter("://")
    val authority = authorityAndPath.substringBefore('/')
    require(
        authority.isNotBlank() &&
            '@' !in authority &&
            '?' !in authorityAndPath &&
            '#' !in authorityAndPath
    ) {
        "LinkShare 地址不得包含凭据、查询参数或片段"
    }
    return normalized
}
