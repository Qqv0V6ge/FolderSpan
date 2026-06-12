package app.filemanager.service.http.client

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.extensions.*
import app.filemanager.service.data.*
import app.filemanager.service.file.DeviceTransportPipelineConfig
import app.filemanager.service.file.runDeviceTransportPipeline
import app.filemanager.service.file.sameTargetFileWriteParallelism
import app.filemanager.service.http.archive.SmallFileArchiveBatch
import app.filemanager.service.http.archive.selectSmallFileArchiveBatches
import app.filemanager.service.operation.*
import app.filemanager.service.path.DevicePathClient
import app.filemanager.service.path.normalizeDeviceTraversePath
import app.filemanager.ui.state.main.*
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import app.filemanager.utils.ProtoBufCodec
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.util.date.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Duration.Companion.milliseconds

private val DEVICE_COPY_CHUNK_BYTES = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH
private const val DEVICE_COPY_MIN_CHUNK_BYTES = 64 * 1024
private const val DEVICE_COPY_CHUNK_ALIGNMENT_BYTES = 1024 * 1024
private val DEVICE_COPY_MAX_CHUNK_BYTES = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH
private const val DEVICE_COPY_DOWNLOAD_READ_BYTES_MAX = 4 * 1024 * 1024
private val DEVICE_COPY_STREAM_CHUNK_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_TARGET_RANGE_BYTES
private const val DEVICE_COPY_MAX_CONCURRENT_REQUESTS = HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS
private const val DEVICE_COPY_STREAM_MAX_CONCURRENT_REQUESTS = HttpRouteClientManager.DEVICE_DIRECT_STREAM_PARALLEL_REQUESTS
private const val DEVICE_COPY_MAX_IN_FLIGHT_BYTES = HttpRouteClientManager.DEVICE_DIRECT_MAX_IN_FLIGHT_BYTES
private const val DEVICE_COPY_PROGRESS_BYTES = 1024 * 1024

private fun archiveRelativePath(path: String): String = path.trimStart('/', '\\')

internal enum class PathTransferLogKind {
    Upload,
    Download,
    DeviceTransfer,
}

internal fun shouldWritePathTransferInfoLog(kind: PathTransferLogKind): Boolean {
    return kind != PathTransferLogKind.Download
}

internal enum class DeviceDirectReadRoute {
    ReadBytes,
    StreamFile,
}

internal fun selectDeviceDirectReadRoute(
    expectedSize: Long,
    plan: AdaptiveHttpTransferPlan,
): DeviceDirectReadRoute {
    return if (expectedSize <= plan.byteChunkBytes.toLong()) {
        DeviceDirectReadRoute.ReadBytes
    } else {
        DeviceDirectReadRoute.StreamFile
    }
}

internal fun selectDeviceDirectDownloadToFileRoute(expectedSize: Long): DeviceDirectReadRoute {
    return if (expectedSize <= DEVICE_COPY_DOWNLOAD_READ_BYTES_MAX.toLong()) {
        DeviceDirectReadRoute.ReadBytes
    } else {
        DeviceDirectReadRoute.StreamFile
    }
}

internal fun shouldFallbackDeviceDirectStreamFailure(error: Throwable): Boolean {
    return error !is CancellationException && !error.isTaskLevelTransferFailure()
}

internal fun remainingDeviceDirectFallbackRanges(
    totalBytes: Long,
    streamChunkBytes: Int,
    fallbackChunkBytes: Int,
    streamWrittenBytes: LongArray,
): List<Pair<Long, Long>> {
    if (totalBytes <= 0L) return emptyList()
    val safeStreamChunkBytes = streamChunkBytes.coerceAtLeast(1).toLong()
    val safeFallbackChunkBytes = fallbackChunkBytes.coerceAtLeast(1).toLong()
    val totalBlocks = httpSegmentCount(totalBytes, streamChunkBytes)
    val ranges = mutableListOf<Pair<Long, Long>>()
    repeat(totalBlocks) { segmentIndex ->
        val segmentStart = segmentIndex * safeStreamChunkBytes
        val segmentEnd = minOf(segmentStart + safeStreamChunkBytes, totalBytes)
        val writtenBytes = streamWrittenBytes
            .getOrNull(segmentIndex)
            ?.coerceIn(0L, segmentEnd - segmentStart)
            ?: 0L
        var cursor = segmentStart + writtenBytes
        while (cursor < segmentEnd) {
            val next = minOf(cursor + safeFallbackChunkBytes, segmentEnd)
            ranges += cursor to next
            cursor = next
        }
    }
    return ranges
}

private fun launchPathCopyControlMonitor(block: suspend CoroutineScope.() -> Unit): Job {
    return CoroutineScope(SupervisorJob() + Dispatchers.Main).launch(block = block)
}

private fun Throwable?.isMissingSourceFileFailure(): Boolean {
    var current = this
    while (current != null) {
        val message = current.message.orEmpty().lowercase()
        if (
            message.contains("文件不存在") ||
            message.contains("找不到文件") ||
            message.contains("路径不存在") ||
            message.contains("no such file") ||
            message.contains("not found")
        ) {
            return true
        }
        current = current.cause
    }
    return false
}

internal fun deviceDirectPathCopyChunkBytes(recommendedChunkBytes: Int? = null): Int {
    val advertisedChunkBytes = recommendedChunkBytes ?: DEVICE_COPY_CHUNK_BYTES
    val targetChunkBytes = (
        (DEVICE_COPY_MAX_IN_FLIGHT_BYTES.toLong() / DEVICE_COPY_MAX_CONCURRENT_REQUESTS) /
            DEVICE_COPY_CHUNK_ALIGNMENT_BYTES *
            DEVICE_COPY_CHUNK_ALIGNMENT_BYTES
        )
        .coerceAtLeast(DEVICE_COPY_MIN_CHUNK_BYTES.toLong())
        .coerceAtMost(DEVICE_COPY_MAX_CHUNK_BYTES.toLong())
        .toInt()
    val boundedChunkBytes = minOf(advertisedChunkBytes, targetChunkBytes)
        .coerceIn(DEVICE_COPY_MIN_CHUNK_BYTES, DEVICE_COPY_MAX_CHUNK_BYTES)
    return HttpTransferRuntimeTuning.plan(
        maxChunkBytes = boundedChunkBytes,
        maxParallelRequests = DEVICE_COPY_MAX_CONCURRENT_REQUESTS,
    ).recommendedChunkBytes.coerceIn(DEVICE_COPY_MIN_CHUNK_BYTES, boundedChunkBytes)
}

class PathRouteClient(
    private val httpClient: HttpClient,
    private val manager: HttpRouteClientManager
) : DevicePathClient, KoinComponent {
    private val deviceState: DeviceState by inject()
    private val taskState: TaskState by inject()
    private val transferStatusCache = HttpTransferStatusCache()

    override fun transferStatus(): HttpTransferStatus = transferStatusCache.current()

    /**
     * 消费 Device Server 在路径列表响应里返回的负载状态，让遍历并发跟随远端真实压力变化。
     */
    private fun updateTransferStatus(response: HttpResponse) {
        HttpTransferStatusHeaders.parse { name -> response.headers[name] }?.let { status ->
            transferStatusCache.update(status)
        }
    }

    private fun findConnectedDevice(deviceId: String) =
        deviceState.socketDevices.firstOrNull { device -> device.id == deviceId && device.httpClient != null }

    private fun ensureDeviceConnected(deviceId: String, label: String) {
        if (deviceId.isBlank()) return
        if (findConnectedDevice(deviceId) == null) {
            throw DeviceEndpointUnavailableException("${label}已断开连接")
        }
    }

    private suspend fun ensureCopyActive(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo? = null,
        destFileSimpleInfo: FileSimpleInfo? = null,
    ) {
        if (!taskState.awaitIfPaused(task.key)) {
            throw CancellationException("任务已取消")
        }
        if (taskState.isTaskCancelled(task.key)) {
            throw CancellationException("任务已取消")
        }
        if (srcFileSimpleInfo?.protocol == FileProtocol.Device) {
            ensureDeviceConnected(srcFileSimpleInfo.protocolId, "源设备")
        }
        if (destFileSimpleInfo?.protocol == FileProtocol.Device) {
            ensureDeviceConnected(destFileSimpleInfo.protocolId, "目标设备")
        }
    }

    suspend fun getRootPaths(): Result<List<PathInfo>> {
        return getRootPaths(requestId = null, batchId = null)
    }

    override suspend fun getRootPaths(
        requestId: String?,
        batchId: String?,
    ): Result<List<PathInfo>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("获取根路径（客户端）")
            val response = httpClient.post("/api/paths/rootPaths") {
                setFileManagerRequestBody(ProtoBufCodec.encode(EmptyRequest()), manager.encryptedHttpTransport)
            }
            updateTransferStatus(response)

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("获取根路径失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val list = decodeHttpSuccessBody<List<PathInfo>>(bytes)
            LogKit.d("获取根路径成功: count=${list.size}")
            Result.success(list)
            } catch (e: Exception) {
            LogKit.e("获取根路径异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun listPath(
        request: ListRequest,
    ): Result<List<FileSimpleInfo>> {
        return listPath(request = request, requestId = null, batchId = null)
    }

    override suspend fun listPath(
        request: ListRequest,
        requestId: String?,
        batchId: String?,
    ): Result<List<FileSimpleInfo>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
//                LogKit.i("列出路径（客户端）: path=${request.path}")
                val fileSimpleInfos: MutableList<FileSimpleInfo> = mutableListOf()

                val response = httpClient.post("/api/paths/list") {
                    setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
                }
                updateTransferStatus(response)

                if (!response.status.isSuccess()) {
                    val error = readHttpResponseException(response)
                    LogKit.w("列出路径失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                val responseBody = decodeHttpResultBody<Map<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>>(
                    response.fileManagerBodyBytes()
                )
                if (responseBody.isFailure) {
                    throw responseBody.exceptionOrNull()!!
                }
                responseBody.getOrDefault(mapOf()).forEach { (protocol, fileInfos) ->
                    for (info in fileInfos) {
                        fileSimpleInfos.add(info.apply {
                            this.protocol = protocol.first
                            this.protocolId = protocol.second
                            this.path = request.path + this.path
                        })
                    }
                }

//                LogKit.d("列出路径成功: count=${fileSimpleInfos.size}")
                Result.success(fileSimpleInfos)
            } catch (e: CancellationException) {
                Result.failure(e)
            } catch (e: Exception) {
                LogKit.e("列出路径异常: path=${request.path}, ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    fun traversePath(
        path: String,
    ): Flow<Result<List<FileSimpleInfo>>> {
        return traversePath(path = path, requestId = null, batchId = null)
    }

    override fun traversePath(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Flow<Result<List<FileSimpleInfo>>> {
        return channelFlow {
            val rootPath = normalizeDeviceTraversePath(path)

            manager.requestRegistry.track(requestId, batchId) {
                try {
                    LogKit.i("遍历路径（客户端）: path=$path")
                    fun currentTransferStatus() = this@PathRouteClient
                        .transferStatus()
                        .clamped()
                        .takeIf { status -> status.sampledAtMillis > 0L }
                    fun isRemoteBusy(): Boolean {
                        val status = currentTransferStatus() ?: return false
                        return status.busy ||
                            (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
                    }
                    val transferStatus = currentTransferStatus()
                    collectDirectoryEntriesAdaptive(
                        root = FileSimpleInfo.pathFileSimpleInfo(rootPath).withCopy(protocol = FileProtocol.Device),
                        config = resolveTraversalParallelism(
                            endpointKind = TraversalEndpointKind.Device,
                            remoteRecommendedParallelism = transferStatus?.recommendedParallelRequests,
                            remoteBusy = isRemoteBusy(),
                        ),
                        pathSeparator = "/",
                        ensureRunning = {
                            currentCoroutineContext().ensureActive()
                        },
                        onEntriesDiscovered = { entries ->
                            if (entries.isNotEmpty()) {
                                send(Result.success(entries))
                            }
                        },
                        dynamicMaxParallelismProvider = {
                            val latestStatus = currentTransferStatus()
                            resolveTraversalRuntimeMaxParallelism(
                                endpointKind = TraversalEndpointKind.Device,
                                remoteRecommendedParallelism = latestStatus?.recommendedParallelRequests,
                                remoteBusy = isRemoteBusy(),
                            )
                        },
                    ) { directory ->
                        listPath(
                            request = ListRequest(directory.path),
                            batchId = batchId,
                        )
                    }
                } catch (e: CancellationException) {
                    withContext(NonCancellable) {
                        runCatching { send(Result.failure(e)) }
                    }
                } catch (e: Exception) {
                    LogKit.e("遍历路径异常: ${e.message}", e)
                    send(Result.failure(e))
                }
            }
        }
    }

    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo
    ): Result<Boolean> {
        try {
        LogKit.d("copyFile: $srcFileSimpleInfo -> $destFileSimpleInfo")
        var successCount = 0
        var failureCount = 0

        fun buildTrackedEntry(srcPath: String, destPath: String, isDirectory: Boolean) = buildCopyRetryEntry(
            taskType = task.taskType,
            src = buildRetryFileSimpleInfo(
                path = srcPath,
                protocol = srcFileSimpleInfo.protocol,
                protocolId = srcFileSimpleInfo.protocolId,
                isDirectory = isDirectory,
            ),
            dest = buildRetryFileSimpleInfo(
                path = destPath,
                protocol = destFileSimpleInfo.protocol,
                protocolId = destFileSimpleInfo.protocolId,
                isDirectory = isDirectory,
            ),
        )

        fun markCopySuccess(srcPath: String, destPath: String, isDirectory: Boolean) {
            taskState.removeResult(task, destPath)
        }

        fun markCopyFailure(
            srcPath: String,
            destPath: String,
            isDirectory: Boolean,
            message: String,
            fallback: String,
        ): String {
            return taskState.recordRetryFailure(
                task = task,
                entry = buildTrackedEntry(srcPath, destPath, isDirectory),
                message = message,
                fallback = fallback,
            )
        }

        suspend fun ensureActive() {
            ensureCopyActive(task, srcFileSimpleInfo, destFileSimpleInfo)
        }

        suspend fun collectSourceTraversalEntries(): List<FileSimpleInfo> {
            var discoveredEntries = 0
            val scanProgressPublisher = taskState.buildCopyScanProgressPublisher(task)
            fun updateDiscovered(entries: List<FileSimpleInfo>) {
                discoveredEntries += entries.size
                taskState.putCopyScanProgress(task, discoveredEntries)
            }

            return when (srcFileSimpleInfo.protocol) {
                FileProtocol.Local -> collectDirectoryEntriesAdaptive(
                    root = srcFileSimpleInfo,
                    config = resolveTraversalParallelism(TraversalEndpointKind.Local),
                    pathSeparator = PathUtils.getPathSeparator(),
                    ensureRunning = { ensureActive() },
                    onScanProgress = scanProgressPublisher,
                    onEntriesDiscovered = { entries -> updateDiscovered(entries) },
                    dynamicMaxParallelismProvider = {
                        resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Local)
                    },
                ) { directory ->
                    PathUtils.getFileAndFolder(directory.path).map { entries ->
                        entries.map { entry -> entry.withCopy(protocol = FileProtocol.Local, protocolId = "") }
                    }
                }

                FileProtocol.Device -> {
                    fun currentTransferStatus() = this@PathRouteClient
                        .transferStatus()
                        .clamped()
                        .takeIf { status -> status.sampledAtMillis > 0L }
                    fun isRemoteBusy(): Boolean {
                        val status = currentTransferStatus() ?: return false
                        return status.busy ||
                            (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
                    }
                    val transferStatus = currentTransferStatus()
                    collectDirectoryEntriesAdaptive(
                        root = srcFileSimpleInfo,
                        config = resolveTraversalParallelism(
                            endpointKind = TraversalEndpointKind.Device,
                            remoteRecommendedParallelism = transferStatus?.recommendedParallelRequests,
                            remoteBusy = isRemoteBusy(),
                        ),
                        pathSeparator = "/",
                        ensureRunning = { ensureActive() },
                        onScanProgress = scanProgressPublisher,
                        onEntriesDiscovered = { entries -> updateDiscovered(entries) },
                        dynamicMaxParallelismProvider = {
                            val latestStatus = currentTransferStatus()
                            resolveTraversalRuntimeMaxParallelism(
                                endpointKind = TraversalEndpointKind.Device,
                                remoteRecommendedParallelism = latestStatus?.recommendedParallelRequests,
                                remoteBusy = isRemoteBusy(),
                            )
                        },
                    ) { directory ->
                        listPath(
                            request = ListRequest(directory.path),
                            batchId = "path-copy-scan:${task.key}",
                        ).map { entries ->
                            entries.map { entry ->
                                entry.withCopy(protocol = FileProtocol.Device, protocolId = srcFileSimpleInfo.protocolId)
                            }
                        }
                    }
                }

                else -> emptyList()
            }
        }

        var firstFailedPath: String? = null
        var firstError: String? = null
        val progressMutex = Mutex()
        val deviceTransferSemaphore = Semaphore(DEVICE_COPY_MAX_CONCURRENT_REQUESTS)

        fun fileClientForDeviceProtocol(protocolId: String): FileRouteClient? {
            if (protocolId.isBlank()) return null
            if (srcFileSimpleInfo.protocol == FileProtocol.Device && srcFileSimpleInfo.protocolId == protocolId) {
                return manager.fileRouteClient
            }
            return deviceState.socketDevices
                .firstOrNull { device -> device.id == protocolId && device.httpClient != null }
                ?.httpClient
                ?.fileRouteClient
        }

        fun currentOperationTransferStatuses() = listOfNotNull(
            if (srcFileSimpleInfo.protocol == FileProtocol.Device) {
                fileClientForDeviceProtocol(srcFileSimpleInfo.protocolId)
            } else {
                null
            }?.transferStatus()?.clamped()?.takeIf { status -> status.sampledAtMillis > 0L },
            if (destFileSimpleInfo.protocol == FileProtocol.Device) {
                fileClientForDeviceProtocol(destFileSimpleInfo.protocolId)
            } else {
                null
            }?.transferStatus()?.clamped()?.takeIf { status -> status.sampledAtMillis > 0L },
        )

        fun currentOperationRemoteRecommended() = currentOperationTransferStatuses()
            .map { status -> status.recommendedParallelRequests }
            .minOrNull()

        fun currentOperationRemoteBusy() = currentOperationTransferStatuses().any { status ->
            status.busy || (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
        }

        fun recordFailure(path: String, message: String, isDirectory: Boolean) {
            val errorText = message.ifBlank { "复制失败" }
            val relativePath = path.removePrefix(destFileSimpleInfo.path)
            val resolvedSrcPath = if (relativePath.isBlank()) {
                srcFileSimpleInfo.path
            } else {
                srcFileSimpleInfo.path + relativePath
            }
            markCopyFailure(
                srcPath = resolvedSrcPath,
                destPath = path,
                isDirectory = isDirectory,
                message = errorText,
                fallback = if (isDirectory) "文件夹创建失败" else "复制失败",
            )
            failureCount++
            if (firstFailedPath == null) {
                firstFailedPath = path
            }
            if (firstError == null) {
                firstError = errorText
            }
        }

        suspend fun recordEntrySuccess(srcPath: String, destPath: String, isDirectory: Boolean) {
            progressMutex.withLock {
                successCount++
                markCopySuccess(srcPath, destPath, isDirectory)
                taskState.putValue(task, "progressCur", (successCount + failureCount).toString())
            }
        }

        suspend fun recordEntryFailure(path: String, message: String, isDirectory: Boolean) {
            progressMutex.withLock {
                recordFailure(path, message, isDirectory)
                taskState.putValue(task, "progressCur", (successCount + failureCount).toString())
            }
        }

        // 只复制一个文件
        if (!srcFileSimpleInfo.isDirectory) {
            ensureActive()
            val result = writeBytes(
                task,
                srcFileSimpleInfo,
                destFileSimpleInfo,
                FileSimpleInfo.nullFileSimpleInfo().copy(
                    name = srcFileSimpleInfo.name,
                    description = srcFileSimpleInfo.description,
                    isDirectory = srcFileSimpleInfo.isDirectory,
                    isHidden = srcFileSimpleInfo.isHidden,
                    mineType = srcFileSimpleInfo.mineType,
                    size = srcFileSimpleInfo.size,
                    createdDate = srcFileSimpleInfo.createdDate,
                    updatedDate = srcFileSimpleInfo.updatedDate,
                ),
                sharedTransferSemaphore = deviceTransferSemaphore,
                allowDuplexDeviceTransfer = true,
            ) { current, total ->
                taskState.putValue(task, "progressMax", total.toString())
                taskState.putValue(task, "progressCur", current.toString())
            }
            if (result.isSuccess && result.getOrDefault(false)) {
                markCopySuccess(srcFileSimpleInfo.path, destFileSimpleInfo.path, false)
            } else if (result.isFailure) {
                markCopyFailure(
                    srcFileSimpleInfo.path,
                    destFileSimpleInfo.path,
                    false,
                    result.exceptionOrNull()?.message.orEmpty(),
                    "复制失败",
                )
            }
            return result
        }

        // 只复制一个空文件夹
        if (srcFileSimpleInfo.isDirectory && srcFileSimpleInfo.size == 0L) {
            ensureActive()
            if (destFileSimpleInfo.protocol == FileProtocol.Device) {
                val socketDevice =
                    deviceState.socketDevices.firstOrNull { device -> device.id == destFileSimpleInfo.protocolId && device.httpClient != null }
                if (socketDevice == null) {
                    return Result.failure(DeviceEndpointUnavailableException("目标设备已断开连接"))
                }
                val fileService: FileRouteClient = socketDevice.httpClient!!.fileRouteClient

                taskState.putValue(task, "progressMax", "1")
                taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                val result = fileService.createFolders(
                    listOf(destFileSimpleInfo.path)
                )

                taskState.putValue(task, "progressCur", "1")
                return result.fold(
                    onSuccess = { results ->
                        if (results.isNotEmpty()) {
                            val first = results.first()
                            if (first.isSuccess && first.getOrDefault(false)) {
                                taskState.removeResult(task, "")
                                markCopySuccess(srcFileSimpleInfo.path, destFileSimpleInfo.path, true)
                            } else {
                                markCopyFailure(
                                    srcFileSimpleInfo.path,
                                    destFileSimpleInfo.path,
                                    true,
                                    first.exceptionOrNull()?.message?.ifBlank { "文件夹创建失败" } ?: "文件夹创建失败",
                                    "文件夹创建失败",
                                )
                            }
                            first
                        } else {
                            markCopyFailure(srcFileSimpleInfo.path, destFileSimpleInfo.path, true, "文件夹创建失败", "文件夹创建失败")
                            Result.success(false)
                        }
                    },
                    onFailure = { item ->
                        markCopyFailure(
                            srcFileSimpleInfo.path,
                            destFileSimpleInfo.path,
                            true,
                            item.message?.ifBlank { "文件夹创建失败" } ?: "文件夹创建失败",
                            "文件夹创建失败",
                        )
                        Result.failure(item)
                    }
                )
            }

            taskState.putValue(task, "progressMax", "1")
            taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
            val result = FileUtils.createFolder(destFileSimpleInfo.path)
            taskState.putValue(task, "progressCur", "1")
            return result.fold(
                onSuccess = { status ->
                    if (status) {
                        taskState.removeResult(task, "")
                        markCopySuccess(srcFileSimpleInfo.path, destFileSimpleInfo.path, true)
                    } else {
                        markCopyFailure(srcFileSimpleInfo.path, destFileSimpleInfo.path, true, "文件夹创建失败", "文件夹创建失败")
                    }
                    Result.success(status)
                },
                onFailure = { item ->
                    markCopyFailure(
                        srcFileSimpleInfo.path,
                        destFileSimpleInfo.path,
                        true,
                        item.message?.ifBlank { "文件夹创建失败" } ?: "文件夹创建失败",
                        "文件夹创建失败",
                    )
                    Result.failure(item)
                }
            )
        }

        // 获取本地所有的文件和文件夹
        if (srcFileSimpleInfo.protocol == FileProtocol.Local) {
            taskState.putValue(task, "progressMax", "1")
            // 只有一个文件夹或文件
            if (srcFileSimpleInfo.size == 0L) {
                ensureActive()
                if (srcFileSimpleInfo.isDirectory) {
                    taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                }
                val result = if (srcFileSimpleInfo.isDirectory)
                    FileUtils.createFolder(destFileSimpleInfo.path)
                else
                    FileUtils.createFile(destFileSimpleInfo.path)

                taskState.putValue(task, "progressCur", "1")
                if (srcFileSimpleInfo.isDirectory && result.isSuccess && result.getOrDefault(false)) {
                    taskState.removeResult(task, "")
                    markCopySuccess(srcFileSimpleInfo.path, destFileSimpleInfo.path, true)
                }
                result.onFailure { failure ->
                    markCopyFailure(
                        srcFileSimpleInfo.path,
                        destFileSimpleInfo.path,
                        srcFileSimpleInfo.isDirectory,
                        failure.message?.ifBlank {
                            if (srcFileSimpleInfo.isDirectory) "文件夹创建失败" else "写入失败"
                        } ?: if (srcFileSimpleInfo.isDirectory) "文件夹创建失败" else "写入失败",
                        if (srcFileSimpleInfo.isDirectory) "文件夹创建失败" else "写入失败",
                    )
                }
                return result
            }
        }

        if (destFileSimpleInfo.isDirectory) {
            ensureActive()
            if (destFileSimpleInfo.protocol == FileProtocol.Local) {
                ensureActive()
                taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                val createFolder = FileUtils.createFolder(destFileSimpleInfo.path)
                taskState.putValue(task, "progressCur", "1")
                if (createFolder.isFailure) {
                    markCopyFailure(
                        srcFileSimpleInfo.path,
                        destFileSimpleInfo.path,
                        true,
                        createFolder.exceptionOrNull()?.message?.ifBlank { "文件夹创建失败" } ?: "文件夹创建失败",
                        "文件夹创建失败",
                    )
                    return Result.failure(createFolder.exceptionOrNull() ?: Exception())
                } else {
                    markCopySuccess(srcFileSimpleInfo.path, destFileSimpleInfo.path, true)
                }
            }

            if (destFileSimpleInfo.protocol == FileProtocol.Device) {
                ensureActive()
                taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                var fileService: FileRouteClient = manager.fileRouteClient
                if (srcFileSimpleInfo.protocol == FileProtocol.Device) {
                    ensureActive()
                    val socketDevice =
                        deviceState.socketDevices
                            .firstOrNull { device -> device.id == destFileSimpleInfo.protocolId && device.httpClient != null }
                    if (socketDevice == null) {
                        return Result.failure(DeviceEndpointUnavailableException("目标设备已断开连接"))
                    }
                    fileService = socketDevice.httpClient!!.fileRouteClient
                }

                val path = destFileSimpleInfo.path
                val createFolder = fileService.createFolders(listOf(path))
                if (!createFolder.isSuccess) {
                    markCopyFailure(
                        srcFileSimpleInfo.path,
                        destFileSimpleInfo.path,
                        true,
                        createFolder.exceptionOrNull()?.message?.ifBlank { "文件夹创建失败" } ?: "文件夹创建失败",
                        "文件夹创建失败",
                    )
                    return Result.failure(createFolder.exceptionOrNull() ?: Exception())
                } else {
                    val results = createFolder.getOrDefault(listOf())
                    if (results.isNotEmpty()) {
                        if (!results.first().isSuccess) {
                            markCopyFailure(
                                srcFileSimpleInfo.path,
                                destFileSimpleInfo.path,
                                true,
                                results.first().exceptionOrNull()?.message?.ifBlank { "文件夹创建失败" } ?: "文件夹创建失败",
                                "文件夹创建失败",
                            )
                            return Result.failure(results.first().exceptionOrNull() ?: Exception())
                        }
                        markCopySuccess(srcFileSimpleInfo.path, destFileSimpleInfo.path, true)
                    } else {
                        markCopyFailure(srcFileSimpleInfo.path, destFileSimpleInfo.path, true, "文件夹创建失败", "文件夹创建失败")
                        return Result.failure(Exception("文件夹创建失败"))
                    }
                }
            }
        }

        taskState.putCopyScanProgress(task)
        val traversalEntries: List<FileSimpleInfo>

        try {
            traversalEntries = collectSourceTraversalEntries()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.isTaskLevelTransferFailure()) {
                return Result.failure(e)
            }
            if (e.isMissingSourceFileFailure()) {
                LogKit.w("源路径不存在，跳过复制: src=${srcFileSimpleInfo.path} dest=${destFileSimpleInfo.path}")
                taskState.removeResult(task, destFileSimpleInfo.path)
                return Result.success(true)
            }
            markCopyFailure(
                srcFileSimpleInfo.path,
                destFileSimpleInfo.path,
                true,
                e.message ?: "遍历失败",
                if (srcFileSimpleInfo.protocol == FileProtocol.Device) "遍历失败" else "读取失败",
            )
            return Result.failure(e)
        }

        val plannedEntries = traversalEntries.size
        val resolvedProgressMax = plannedEntries.coerceAtLeast(1)
        taskState.putValue(task, "progressMax", resolvedProgressMax.toString())
        taskState.putValue(task, "progressCur", "0")

        suspend fun createDirectories(directories: List<FileSimpleInfo>) {
            if (directories.isNotEmpty()) {
                var fileService: FileRouteClient = manager.fileRouteClient
                if (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Device) {
                    val socketDevice =
                        deviceState.socketDevices
                            .firstOrNull { device -> device.id == destFileSimpleInfo.protocolId && device.httpClient != null }
                    if (socketDevice == null) {
                        taskState.removeResult(task, "")
                        throw DeviceEndpointUnavailableException("目标设备已断开连接")
                    }
                    fileService = socketDevice.httpClient!!.fileRouteClient
                }

                val directoryTargets = directories.map { entry ->
                    entry to (destFileSimpleInfo.path + entry.path)
                }
                for (chunk in directoryTargets.chunked(30)) {
                    ensureActive()
                    if (destFileSimpleInfo.protocol == FileProtocol.Local) {
                        for ((entry, targetPath) in chunk) {
                            ensureActive()
                            taskState.putCreatingFolderProgress(task, targetPath)
                            val result = FileUtils.createFolder(targetPath)
                            if (result.isSuccess && result.getOrDefault(false)) {
                                recordEntrySuccess(srcFileSimpleInfo.path + entry.path, targetPath, true)
                            } else {
                                recordEntryFailure(
                                    targetPath,
                                    result.exceptionOrNull()?.message.orEmpty().ifBlank { "文件夹创建失败" },
                                    true
                                )
                            }
                        }
                    } else if (destFileSimpleInfo.protocol == FileProtocol.Device) {
                        chunk.forEach { (_, targetPath) ->
                            taskState.putCreatingFolderProgress(task, targetPath)
                        }
                        val paths = chunk.map { (_, targetPath) -> targetPath }
                        val result = fileService.createFolders(paths)
                        if (result.isSuccess) {
                            result.getOrDefault(emptyList()).forEachIndexed { index, item ->
                                ensureActive()
                                val (entry, targetPath) = chunk.getOrNull(index) ?: return@forEachIndexed
                                if (item.isSuccess && item.getOrDefault(false)) {
                                    recordEntrySuccess(srcFileSimpleInfo.path + entry.path, targetPath, true)
                                } else {
                                    recordEntryFailure(
                                        targetPath,
                                        item.exceptionOrNull()?.message.orEmpty().ifBlank { "文件夹创建失败" },
                                        true
                                    )
                                }
                            }
                        } else {
                            paths.forEach { targetPath ->
                                recordEntryFailure(
                                    targetPath,
                                    result.exceptionOrNull()?.message.orEmpty().ifBlank { "文件夹创建失败" },
                                    true
                                )
                            }
                        }
                    }
                }
                taskState.removeResult(task, "")
            }
        }

        suspend fun copyFileEntry(file: FileSimpleInfo) {
            ensureActive()
            val targetPath = destFileSimpleInfo.path + file.path
            val result = writeBytes(
                task,
                srcFileSimpleInfo,
                destFileSimpleInfo,
                file,
                sharedTransferSemaphore = deviceTransferSemaphore,
            )
            if (result.getOrNull() == true) {
                recordEntrySuccess(srcFileSimpleInfo.path + file.path, targetPath, false)
            } else {
                recordEntryFailure(
                    targetPath,
                    taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = targetPath,
                        error = result.exceptionOrNull(),
                        fallback = "复制失败",
                    ),
                    false,
                )
            }
        }

        suspend fun copyDeviceArchiveBatchToLocal(batch: SmallFileArchiveBatch<FileSimpleInfo>) {
            ensureActive()
            val result = manager.fileRouteClient.downloadArchiveToLocal(
                requestEntries = batch.requestEntries,
                destinationRootPath = destFileSimpleInfo.path,
                batchId = "path-copy-archive-download:${task.key}",
            )
            if (result.isFailure) {
                LogKit.w("小文件归档下载失败，回退未完成条目逐文件复制: ${result.exceptionOrNull()?.message.orEmpty()}")
            }
            val completed = result.getOrDefault(emptySet()) +
                result.exceptionOrNull()?.completedArchiveRelativePaths().orEmpty()
            batch.items.forEach { file ->
                ensureActive()
                val relativePath = archiveRelativePath(file.path)
                val targetPath = destFileSimpleInfo.path + file.path
                if (relativePath in completed) {
                    recordEntrySuccess(srcFileSimpleInfo.path + file.path, targetPath, false)
                } else {
                    copyFileEntry(file)
                }
            }
        }

        suspend fun copyLocalArchiveBatchToDevice(batch: SmallFileArchiveBatch<FileSimpleInfo>) {
            ensureActive()
            val result = manager.fileRouteClient.uploadArchiveFromLocal(
                destinationRootPath = destFileSimpleInfo.path,
                requestEntries = batch.requestEntries,
                batchId = "path-copy-archive-upload:${task.key}",
            )
            val completed = result.getOrDefault(emptySet())
            if (result.isSuccess) {
                batch.items.forEach { file ->
                    ensureActive()
                    val relativePath = archiveRelativePath(file.path)
                    val targetPath = destFileSimpleInfo.path + file.path
                    if (relativePath in completed) {
                        recordEntrySuccess(srcFileSimpleInfo.path + file.path, targetPath, false)
                    } else {
                        copyFileEntry(file)
                    }
                }
                return
            }

            LogKit.w("小文件归档上传失败，回退逐文件复制: ${result.exceptionOrNull()?.message.orEmpty()}")
            batch.items.forEach { file -> copyFileEntry(file) }
        }

        suspend fun enqueueTraversalBatch(
            rawEntries: List<FileSimpleInfo>,
        ) {
            if (rawEntries.isEmpty()) return

            val normalizedEntries = rawEntries
                .map { item ->
                    item.withCopy(path = item.path.replaceFirst(srcFileSimpleInfo.path, ""))
                }
                .sortedWith(
                    compareBy<FileSimpleInfo> { item -> !item.isDirectory }
                        .thenBy { item -> item.path.pathLevel() }
                )

            val directories = normalizedEntries.filter { item -> item.isDirectory }
            val files = normalizedEntries.filter { item -> !item.isDirectory }

            createDirectories(directories)
            val shouldUseArchiveTransfer = shouldUseDevicePathArchiveTransfer(
                sourceProtocol = srcFileSimpleInfo.protocol,
                destinationProtocol = destFileSimpleInfo.protocol,
                encryptedHttpTransport = manager.encryptedHttpTransport,
            )
            val archiveSelection = when {
                shouldUseArchiveTransfer &&
                    srcFileSimpleInfo.protocol == FileProtocol.Device &&
                    destFileSimpleInfo.protocol == FileProtocol.Local ->
                    selectSmallFileArchiveBatches(
                        items = files,
                        sourcePath = { file -> srcFileSimpleInfo.path + file.path },
                        relativePath = { file -> archiveRelativePath(file.path) },
                        size = { file -> file.size },
                        hidden = { file -> file.isHidden },
                        mimeType = { file -> file.mineType },
                        modifiedTimeMillis = { file -> file.updatedDate },
                    )

                shouldUseArchiveTransfer &&
                    srcFileSimpleInfo.protocol == FileProtocol.Local &&
                    destFileSimpleInfo.protocol == FileProtocol.Device ->
                    selectSmallFileArchiveBatches(
                        items = files,
                        sourcePath = { file -> srcFileSimpleInfo.path + file.path },
                        relativePath = { file -> archiveRelativePath(file.path) },
                        size = { file -> file.size },
                        hidden = { file -> file.isHidden },
                        mimeType = { file -> file.mineType },
                        modifiedTimeMillis = { file -> file.updatedDate },
                    )

                else -> null
            }
            val baseOperationConfig = resolveOperationParallelism(
                endpointKind = TraversalEndpointKind.Device,
                remoteRecommendedParallelism = currentOperationRemoteRecommended(),
                remoteBusy = currentOperationRemoteBusy(),
            )
            archiveSelection?.let { selection ->
                val batchCount = selection.batches.size
                if (batchCount > 0) {
                    val archivedFileCount = selection.batches.sumOf { batch -> batch.items.size }
                    val archivedBytes = selection.batches.sumOf { batch ->
                        batch.items.sumOf { file -> file.size.coerceAtLeast(0L) }
                    }
                    val batchConfig = archiveTransferBatchOperationConfig(baseOperationConfig, batchCount)
                    LogKit.i(
                        "小文件归档批次计划: direction=${srcFileSimpleInfo.protocol}->${destFileSimpleInfo.protocol}, " +
                            "files=${files.size}, archived=$archivedFileCount, remaining=${selection.remainingItems.size}, " +
                            "batches=$batchCount, bytes=$archivedBytes, parallel=${batchConfig.initialParallelism}/${batchConfig.hardMaxParallelism}, " +
                            "encrypted=${manager.encryptedHttpTransport}"
                    )
                    processItemsAdaptive(
                        items = selection.batches,
                        config = batchConfig,
                        ensureRunning = { ensureActive() },
                        dynamicMaxParallelismProvider = {
                            archiveTransferBatchRuntimeMax(
                                runtimeMaxParallelism = resolveOperationRuntimeMaxParallelism(
                                    endpointKind = TraversalEndpointKind.Device,
                                    remoteRecommendedParallelism = currentOperationRemoteRecommended(),
                                    remoteBusy = currentOperationRemoteBusy(),
                                ),
                                batchCount = batchCount,
                            )
                        },
                    ) { batch ->
                        when {
                            srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Local ->
                                copyDeviceArchiveBatchToLocal(batch)

                            srcFileSimpleInfo.protocol == FileProtocol.Local && destFileSimpleInfo.protocol == FileProtocol.Device ->
                                copyLocalArchiveBatchToDevice(batch)
                        }
                    }
                } else if (files.size >= 2) {
                    LogKit.i(
                        "小文件归档未命中: direction=${srcFileSimpleInfo.protocol}->${destFileSimpleInfo.protocol}, " +
                            "files=${files.size}, remaining=${selection.remainingItems.size}, encrypted=${manager.encryptedHttpTransport}"
                    )
                }
            } ?: run {
                if (files.size >= 2) {
                    LogKit.i(
                        "小文件归档未启用: direction=${srcFileSimpleInfo.protocol}->${destFileSimpleInfo.protocol}, " +
                            "files=${files.size}, encrypted=${manager.encryptedHttpTransport}"
                    )
                }
            }
            val remainingFiles = archiveSelection?.remainingItems ?: files
            processItemsAdaptive(
                items = remainingFiles,
                config = baseOperationConfig,
                ensureRunning = { ensureActive() },
                dynamicMaxParallelismProvider = {
                    resolveOperationRuntimeMaxParallelism(
                        endpointKind = TraversalEndpointKind.Device,
                        remoteRecommendedParallelism = currentOperationRemoteRecommended(),
                        remoteBusy = currentOperationRemoteBusy(),
                    )
                },
            ) { file ->
                copyFileEntry(file)
            }
        }

        if (plannedEntries == 0) {
            taskState.removeResult(task, "")
            taskState.putValue(task, "progressCur", resolvedProgressMax.toString())
            return Result.success(true)
        }

        try {
            enqueueTraversalBatch(traversalEntries)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            markCopyFailure(
                srcFileSimpleInfo.path,
                destFileSimpleInfo.path,
                true,
                e.message ?: "遍历失败",
                if (srcFileSimpleInfo.protocol == FileProtocol.Device) "遍历失败" else "读取失败",
            )
            return Result.failure(e)
        }

        taskState.removeResult(task, "")
        if (failureCount > 0) {
            val summary = buildBatchTaskFailureMessage(
                operation = "复制",
                failureCount = failureCount,
                firstFailedPath = firstFailedPath,
                firstError = firstError,
            )
            LogKit.w(summary)
            return Result.success(successCount + failureCount == plannedEntries)
        }

        return Result.success(successCount == plannedEntries)
        } catch (e: CancellationException) {
            return Result.failure(e)
        }
    }

    /**
     * 并发处理分块传输的通用逻辑
     */
    private suspend fun processConcurrentChunks(
        chunkCount: Int,
        parallelism: Int,
        ensureActive: suspend () -> Unit,
        operationConfig: OperationParallelismConfig? = null,
        dynamicMaxParallelismProvider: (() -> Int)? = null,
        block: suspend (index: Int) -> Boolean
    ): Boolean = coroutineScope {
        if (chunkCount <= 0) return@coroutineScope true
        val resultMutex = Mutex()
        var allOk = true
        val hardWorkerCount = minOf(
            operationConfig?.hardMaxParallelism ?: parallelism.coerceAtLeast(1),
            chunkCount,
        ).coerceAtLeast(1)
        val workerConfig = (operationConfig ?: OperationParallelismConfig(
                initialParallelism = parallelism.coerceAtLeast(1),
                maxParallelism = hardWorkerCount,
                queueCapacity = hardWorkerCount,
                hardMaxParallelism = hardWorkerCount,
            )).copy(
            initialParallelism = minOf(operationConfig?.initialParallelism ?: parallelism, parallelism, hardWorkerCount),
            maxParallelism = minOf(operationConfig?.maxParallelism ?: hardWorkerCount, hardWorkerCount),
            queueCapacity = maxOf(operationConfig?.queueCapacity ?: hardWorkerCount, hardWorkerCount),
            hardMaxParallelism = hardWorkerCount,
        ).normalized()
        class StopChunkProcessing : Exception()

        try {
            processItemsAdaptive(
                items = (0 until chunkCount).toList(),
                config = workerConfig,
                ensureRunning = ensureActive,
                dynamicMaxParallelismProvider = dynamicMaxParallelismProvider?.let { provider ->
                    { provider().coerceIn(1, hardWorkerCount) }
                },
            ) { currentIndex ->
                ensureActive()
                val ok = block(currentIndex)
                if (!ok) {
                    resultMutex.withLock {
                        allOk = false
                    }
                    throw StopChunkProcessing()
                }
            }
        } catch (_: StopChunkProcessing) {
            resultMutex.withLock {
                allOk = false
            }
        }

        ensureActive()
        resultMutex.withLock { allOk }
    }

    private fun transferChunkBytes(vararg clients: FileRouteClient): Int {
        val recommendedChunkBytes = clients
            .mapNotNull { client ->
                client.transferStatus()
                    .takeIf { status -> status.sampledAtMillis > 0L }
                    ?.recommendedChunkBytes
            }
            .minOrNull()
            ?.coerceIn(DEVICE_COPY_MIN_CHUNK_BYTES, DEVICE_COPY_MAX_CHUNK_BYTES)
        return deviceDirectPathCopyChunkBytes(recommendedChunkBytes)
    }

    private fun transferWorkerCount(
        chunkCount: Int,
        chunkBytes: Int,
        vararg clients: FileRouteClient,
    ): Int {
        val statusBound = clients
            .mapNotNull { client ->
                client.transferStatus()
                    .takeIf { status -> status.sampledAtMillis > 0L }
                    ?.recommendedParallelRequests
            }
            .minOrNull()
            ?.coerceIn(1, DEVICE_COPY_MAX_CONCURRENT_REQUESTS)
            ?: DEVICE_COPY_MAX_CONCURRENT_REQUESTS
        val memoryBound = (DEVICE_COPY_MAX_IN_FLIGHT_BYTES / chunkBytes.coerceAtLeast(1).toLong())
            .coerceAtLeast(1L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val runtimeBound = HttpTransferRuntimeTuning.plan(
            maxChunkBytes = chunkBytes,
            maxParallelRequests = DEVICE_COPY_MAX_CONCURRENT_REQUESTS,
        ).recommendedParallelRequests.coerceIn(1, DEVICE_COPY_MAX_CONCURRENT_REQUESTS)
        return minOf(statusBound, runtimeBound, memoryBound, chunkCount).coerceAtLeast(1)
    }

    private fun transferHardMax(
        chunkCount: Int,
        chunkBytes: Int,
        maxParallelRequests: Int = DEVICE_COPY_MAX_CONCURRENT_REQUESTS,
    ): Int {
        val memoryBound = (DEVICE_COPY_MAX_IN_FLIGHT_BYTES / chunkBytes.coerceAtLeast(1).toLong())
            .coerceAtLeast(1L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        return minOf(maxParallelRequests.coerceAtLeast(1), memoryBound, chunkCount).coerceAtLeast(1)
    }

    private fun deviceTransferStatusSamples(vararg clients: FileRouteClient) = clients
        .mapNotNull { client ->
            client.transferStatus()
                .clamped()
                .takeIf { status -> status.sampledAtMillis > 0L }
        }

    private fun deviceTransferRemoteRecommended(vararg clients: FileRouteClient) =
        deviceTransferStatusSamples(*clients)
            .map { status -> status.recommendedParallelRequests }
            .minOrNull()

    private fun deviceTransferRemoteBusy(vararg clients: FileRouteClient): Boolean =
        deviceTransferStatusSamples(*clients).any { status ->
            status.busy ||
                (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
        }

    private fun adaptiveDeviceTransferConfig(
        chunkCount: Int,
        chunkBytes: Int,
        maxParallelRequests: Int = DEVICE_COPY_MAX_CONCURRENT_REQUESTS,
        vararg clients: FileRouteClient,
    ): OperationParallelismConfig {
        val hardMax = transferHardMax(chunkCount, chunkBytes, maxParallelRequests)
        val currentMax = adaptiveDeviceTransferRuntimeMax(chunkCount, chunkBytes, maxParallelRequests, *clients)
        val baseConfig = resolveOperationParallelism(
            endpointKind = TraversalEndpointKind.Device,
            remoteRecommendedParallelism = deviceTransferRemoteRecommended(*clients),
            remoteBusy = deviceTransferRemoteBusy(*clients),
        )
        return baseConfig.copy(
            initialParallelism = minOf(baseConfig.initialParallelism, currentMax, hardMax),
            maxParallelism = hardMax,
            queueCapacity = maxOf(4, hardMax * 4),
            hardMaxParallelism = hardMax,
        ).normalized()
    }

    private fun adaptiveDeviceTransferRuntimeMax(
        chunkCount: Int,
        chunkBytes: Int,
        maxParallelRequests: Int = DEVICE_COPY_MAX_CONCURRENT_REQUESTS,
        vararg clients: FileRouteClient,
    ): Int {
        val hardMax = transferHardMax(chunkCount, chunkBytes, maxParallelRequests)
        return minOf(
            hardMax,
            resolveOperationRuntimeMaxParallelism(
                endpointKind = TraversalEndpointKind.Device,
                remoteRecommendedParallelism = deviceTransferRemoteRecommended(*clients),
                remoteBusy = deviceTransferRemoteBusy(*clients),
            ),
        ).coerceAtLeast(1)
    }

    private fun transferStreamWorkerCount(
        chunkCount: Int,
        vararg clients: FileRouteClient,
    ): Int {
        val recommendedParallelRequests = clients
            .mapNotNull { client ->
                client.transferStatus()
                    .takeIf { status -> status.sampledAtMillis > 0L }
                    ?.recommendedParallelRequests
            }
            .minOrNull()
        return httpStreamWorkerCount(
            chunkCount = chunkCount,
            recommendedParallelRequests = recommendedParallelRequests,
            maxParallelRequests = DEVICE_COPY_STREAM_MAX_CONCURRENT_REQUESTS,
        )
    }

    /**
     * 传输配置数据类
     */
    private data class TransferConfig(
        val totalBytes: Long,
        val totalBlocks: Int,
        val parallelism: Int
    )

    /**
     * 进度追踪辅助类
     */
    private class ProgressTracker(
        private val task: Task,
        private val destPath: String,
        private val totalBytes: Long,
        private val totalBlocks: Long,
        private val taskState: TaskState,
        private val onProgress: (suspend (current: Int, total: Int) -> Unit)?,
        private val infoLogEnabled: Boolean = true,
    ) {
        private val startMs = getTimeMillis()
        private val rateSampler = TaskProgressRateSampler(initialAt = startMs)
        private val progressMutex = Mutex()
        private var lastLogMs = startMs
        private var doneBytes = 0L

        suspend fun updateProgress(bytesProcessed: Long, progressMessage: String) {
            progressMutex.withLock {
                doneBytes = (doneBytes + bytesProcessed).coerceAtMost(totalBytes)
                val doneUnits = if (doneBytes <= 0L) {
                    0L
                } else {
                    ((doneBytes + DEVICE_COPY_PROGRESS_BYTES - 1L) / DEVICE_COPY_PROGRESS_BYTES)
                        .coerceAtMost(totalBlocks)
                }
                val now = getTimeMillis()
                if (now - lastLogMs >= 1000 || doneBytes >= totalBytes) {
                    val rateSample = rateSampler.update(
                        completed = doneBytes,
                        total = totalBytes,
                        now = now,
                        force = totalBytes > 0L && doneBytes >= totalBytes,
                    )
                    val resultText =
                        "$progressMessage ${doneBytes.formatPercent(totalBytes)} (${doneUnits}/${totalBlocks}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
                    if (infoLogEnabled) {
                        LogKit.i(resultText)
                    }
                    taskState.putResult(task, destPath, resultText)
                    onProgress?.invoke(doneUnits.toInt(), totalBlocks.toInt())
                    lastLogMs = now
                }
            }
        }
    }

    suspend fun writeBytes(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
        fileSimpleInfo: FileSimpleInfo,
        sharedTransferSemaphore: Semaphore = Semaphore(DEVICE_COPY_MAX_CONCURRENT_REQUESTS),
        allowDuplexDeviceTransfer: Boolean = false,
        onProgress: (suspend (current: Int, total: Int) -> Unit)? = null
    ): Result<Boolean> {
        try {
        val srcFileSimpleInfoPath = srcFileSimpleInfo.path + fileSimpleInfo.path
        val destFileSimpleInfoPath = destFileSimpleInfo.path + fileSimpleInfo.path
        LogKit.d("任务路径：src=$srcFileSimpleInfoPath dest=$destFileSimpleInfoPath")

        // 当前处理路径用于 UI 展示
        taskState.putValue(task, "path", destFileSimpleInfoPath)

        suspend fun ensureActive() {
            ensureCopyActive(task, srcFileSimpleInfo, destFileSimpleInfo)
        }

        if (
            srcFileSimpleInfo.protocol == FileProtocol.Device &&
            destFileSimpleInfo.protocol == FileProtocol.Device &&
            srcFileSimpleInfo.protocolId.isNotBlank() &&
            srcFileSimpleInfo.protocolId == destFileSimpleInfo.protocolId
        ) {
            ensureActive()
            val copyRequestId = "device-copy:${task.key}"
            val cancelMonitor = launchPathCopyControlMonitor {
                var lastPaused: Boolean? = null
                while (isActive) {
                    if (taskState.isTaskCancelled(task.key)) {
                        runCatching {
                            manager.fileRouteClient.controlCopy(copyRequestId, CopyPathControlAction.Cancel)
                        }
                        manager.cancelRequest(copyRequestId, "任务已取消")
                        break
                    }

                    val paused = taskState.isTaskPaused(task.key)
                    if (lastPaused != paused) {
                        if (paused) {
                            taskState.putResult(task, destFileSimpleInfo.path, "正在请求远端暂停")
                            val result = runCatching {
                                manager.fileRouteClient.controlCopy(copyRequestId, CopyPathControlAction.Pause)
                            }.getOrNull()
                            if (result?.isSuccess == true && result.getOrDefault(false)) {
                                taskState.putResult(task, destFileSimpleInfo.path, "暂停请求已发送，等待远端就绪")
                            } else {
                                taskState.putResult(
                                    task,
                                    destFileSimpleInfo.path,
                                    result?.exceptionOrNull()?.message ?: "远端暂停请求失败"
                                )
                            }
                        } else if (lastPaused != null) {
                            taskState.putResult(task, destFileSimpleInfo.path, "正在请求远端继续")
                            val result = runCatching {
                                manager.fileRouteClient.controlCopy(copyRequestId, CopyPathControlAction.Resume)
                            }.getOrNull()
                            if (result?.isSuccess == true && result.getOrDefault(false)) {
                                taskState.putResult(task, destFileSimpleInfo.path, "已恢复，等待继续复制")
                            } else {
                                taskState.putResult(
                                    task,
                                    destFileSimpleInfo.path,
                                    result?.exceptionOrNull()?.message ?: "远端继续请求失败"
                                )
                            }
                        }
                        lastPaused = paused
                    }
                    delay(100.milliseconds)
                }
            }
            taskState.putValue(task, "progressCur", "0")
            taskState.putValue(task, "progressMax", "0")
            taskState.putResult(task, destFileSimpleInfo.path, "正在设备内复制")
            val copyResult = try {
                manager.fileRouteClient.copyPath(
                    srcPath = srcFileSimpleInfo.path,
                    destPath = destFileSimpleInfo.path,
                    onProgress = { progress ->
                        ensureActive()
                        val targetPath = progress.path.ifBlank { destFileSimpleInfo.path }
                        taskState.putValue(task, "path", targetPath)
                        taskState.putValue(task, "progressCur", progress.progressCur.toString())
                        taskState.putValue(task, "progressMax", progress.progressMax.toString())
                        if (progress.message.isNotBlank()) {
                            taskState.putResult(task, destFileSimpleInfo.path, progress.message)
                        }
                    },
                    requestId = copyRequestId,
                )
            } finally {
                cancelMonitor.cancel()
                manager.cancelRequest(copyRequestId, "复制请求结束")
            }
            if (copyResult.isSuccess && copyResult.getOrDefault(false)) {
                taskState.removeResult(task, destFileSimpleInfo.path)
            } else {
                taskState.putResult(
                    task,
                    destFileSimpleInfo.path,
                    taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = destFileSimpleInfo.path,
                        error = copyResult.exceptionOrNull(),
                        fallback = "复制失败",
                    )
                )
            }
            return copyResult
        }

        // 本地 to 远程
        if (srcFileSimpleInfo.protocol == FileProtocol.Local && destFileSimpleInfo.protocol == FileProtocol.Device) {
            val currentSource = FileUtils.getFile(srcFileSimpleInfoPath)
            if (currentSource.isFailure) {
                val error = currentSource.exceptionOrNull()
                if (error.isMissingSourceFileFailure()) {
                    LogKit.w("源文件不存在，跳过上传: src=$srcFileSimpleInfoPath dest=$destFileSimpleInfoPath")
                    taskState.removeResult(task, destFileSimpleInfoPath)
                    return Result.success(true)
                }
                val msg = error.toTaskFailureMessage("读取失败")
                taskState.putResult(task, destFileSimpleInfoPath, msg)
                return Result.failure(error ?: Exception("读取失败"))
            }
            val currentSourceSize = currentSource.getOrNull()?.size ?: fileSimpleInfo.size
            if (currentSourceSize != fileSimpleInfo.size) {
                LogKit.w(
                    "源文件大小已变化，跳过上传: src=$srcFileSimpleInfoPath, " +
                        "expected=${fileSimpleInfo.size}, actual=$currentSourceSize"
                )
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }

            if (fileSimpleInfo.size == 0L) {
                ensureActive()
                return manager.fileRouteClient
                    .createFiles(listOf(destFileSimpleInfoPath))
                    .fold(
                        onSuccess = { item ->
                            if (item.isNotEmpty()) {
                                val first = item.first()
                                if (first.isFailure) {
                                    val msg = first.exceptionOrNull().toTaskFailureMessage("创建失败")
                                    taskState.putResult(task, destFileSimpleInfoPath, msg)
                                }
                                first
                            } else {
                                Result.success(false)
                            }
                        },
                        onFailure = { error ->
                            taskState.putResult(
                                task,
                                destFileSimpleInfoPath,
                                error.toTaskFailureMessage("创建失败")
                            )
                            Result.failure(error)
                        }
                    )
            }

            val chunkSize = transferChunkBytes(manager.fileRouteClient)
            if (fileSimpleInfo.size <= chunkSize.toLong()) {
                val totalBytes = fileSimpleInfo.size
                LogKit.i("开始上传: ${fileSimpleInfo.name} 大小=${totalBytes.formatBytes()}")
                taskState.putResult(task, destFileSimpleInfoPath, "开始上传")
                val progressTracker = ProgressTracker(
                    task,
                    destFileSimpleInfoPath,
                    totalBytes,
                    httpSegmentCount(totalBytes, DEVICE_COPY_PROGRESS_BYTES).coerceAtLeast(1).toLong(),
                    taskState,
                    onProgress,
                )
                val readResult = FileUtils.readFileRange(srcFileSimpleInfoPath, 0L, totalBytes)
                if (readResult.isFailure) {
                    val error = readResult.exceptionOrNull()
                    if (error.isMissingSourceFileFailure()) {
                        LogKit.w("源文件读取时消失，跳过上传: src=$srcFileSimpleInfoPath dest=$destFileSimpleInfoPath")
                        taskState.removeResult(task, destFileSimpleInfoPath)
                        return Result.success(true)
                    }
                    val msg = error.toTaskFailureMessage("读取失败")
                    taskState.putResult(task, destFileSimpleInfoPath, msg)
                    return Result.failure(error ?: Exception("读取失败"))
                }
                val blockData = readResult.getOrNull() ?: byteArrayOf()
                ensureActive()
                delayForHttpTransferBackoff(manager.fileRouteClient.transferStatus())
                val writeResult = manager.fileRouteClient.writeBytes(
                    fileSize = totalBytes,
                    blockIndex = 0L,
                    blockLength = blockData.size.toLong(),
                    path = destFileSimpleInfoPath,
                    byteArray = blockData,
                    startOffset = 0L,
                )
                val writeOk = writeResult.isSuccess && writeResult.getOrDefault(false)
                if (!writeOk) {
                    val msg = writeResult.exceptionOrNull().toTaskFailureMessage("写入失败")
                    taskState.putResult(task, destFileSimpleInfoPath, msg)
                    return Result.failure(writeResult.exceptionOrNull() ?: Exception("写入失败"))
                }
                ensureActive()
                progressTracker.updateProgress(blockData.size.toLong(), "上传进度")
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }

            val uploadPlan = manager.fileRouteClient.adaptiveTransferPlan()
            val streamChunkSize = minOf(
                DEVICE_COPY_STREAM_CHUNK_BYTES,
                uploadPlan.streamRangeBytes,
            ).coerceAtLeast(chunkSize)
            val streamChunkCount = httpSegmentCount(fileSimpleInfo.size, streamChunkSize)
            val streamWrittenBytes = LongArray(streamChunkCount)
            LogKit.i("开始长流上传: ${fileSimpleInfo.name} 大小=${fileSimpleInfo.size.formatBytes()}")
            taskState.putResult(task, destFileSimpleInfoPath, "开始上传")
            val streamProgressTracker = ProgressTracker(
                task,
                destFileSimpleInfoPath,
                fileSimpleInfo.size,
                httpSegmentCount(fileSimpleInfo.size, DEVICE_COPY_PROGRESS_BYTES).coerceAtLeast(1).toLong(),
                taskState,
                onProgress,
            )
            val streamOk = try {
                processHttpChunksUntilFailure(
                    chunkCount = streamChunkCount,
                    parallelism = 1,
                    ensureActive = { ensureActive() },
                    operationConfig = adaptiveDeviceTransferConfig(
                        streamChunkCount,
                        streamChunkSize,
                        1,
                        manager.fileRouteClient,
                    ),
                    dynamicMaxParallelismProvider = { 1 },
                ) { segmentIndex ->
                    ensureActive()
                    val startOffset = segmentIndex * streamChunkSize.toLong()
                    val endOffset = minOf(startOffset + streamChunkSize.toLong(), fileSimpleInfo.size)
                    val expectedBytes = endOffset - startOffset
                    val upload = sharedTransferSemaphore.withPermit {
                        ensureActive()
                        delayForHttpTransferBackoff(manager.fileRouteClient.transferStatus())
                        manager.fileRouteClient.streamUploadRangeFromLocal(
                            sourcePath = srcFileSimpleInfoPath,
                            destinationPath = destFileSimpleInfoPath,
                            fileSize = fileSimpleInfo.size,
                            sourceOffset = startOffset,
                            destinationOffset = startOffset,
                            expectedBytes = expectedBytes,
                        ) { offset, bytesWritten ->
                            ensureActive()
                            val segmentProgress = ((offset - startOffset) + bytesWritten)
                                .coerceAtLeast(0L)
                                .coerceAtMost(expectedBytes)
                            val delta = segmentProgress - streamWrittenBytes[segmentIndex]
                            if (delta > 0L) {
                                streamWrittenBytes[segmentIndex] = segmentProgress
                                streamProgressTracker.updateProgress(delta, "上传进度")
                            }
                        }
                    }
                    if (upload.isFailure || !upload.getOrDefault(false)) {
                        val error = upload.exceptionOrNull() ?: Exception("写入失败")
                        if (!shouldFallbackDeviceDirectStreamFailure(error)) {
                            val message = error.toTaskFailureMessage("写入失败")
                            taskState.putResult(task, destFileSimpleInfoPath, message)
                            throw error
                        }
                        LogKit.w("长流上传分段失败，准备回退分片补齐: ${error.message}")
                        return@processHttpChunksUntilFailure false
                    }
                    val missingProgress = expectedBytes - streamWrittenBytes[segmentIndex]
                    if (missingProgress > 0L) {
                        streamWrittenBytes[segmentIndex] = expectedBytes
                        streamProgressTracker.updateProgress(missingProgress, "上传进度")
                    }
                    true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                taskState.putResult(task, destFileSimpleInfoPath, error.toTaskFailureMessage("写入失败"))
                return Result.failure(error)
            }
            if (streamOk) {
                LogKit.i("长流上传完成: ${fileSimpleInfo.name} 结果=true")
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }
            LogKit.w("长流上传未完成，回退分片上传: ${fileSimpleInfo.name}")

            val chunkCount = httpSegmentCount(fileSimpleInfo.size, chunkSize)
            val workerCount = sameTargetFileWriteParallelism(
                transferWorkerCount(chunkCount, chunkSize, manager.fileRouteClient)
            )
            val progressUnits = httpSegmentCount(fileSimpleInfo.size, DEVICE_COPY_PROGRESS_BYTES).coerceAtLeast(1)
            val config = TransferConfig(fileSimpleInfo.size, chunkCount, workerCount)
            LogKit.i("开始上传: ${fileSimpleInfo.name} 大小=${config.totalBytes.formatBytes()}")
            taskState.putResult(task, destFileSimpleInfoPath, "开始上传")

            val progressTracker = ProgressTracker(
                task, destFileSimpleInfoPath, config.totalBytes, progressUnits.toLong(), taskState, onProgress
            )
            val uploadStateMutex = Mutex()
            var sourceMissingDuringUpload = false
            var nonSkipFailureDuringUpload = false
            var writtenChunkCount = 0

            val allOk = processConcurrentChunks(
                chunkCount = config.totalBlocks,
                parallelism = config.parallelism,
                ensureActive = { ensureActive() },
                operationConfig = adaptiveDeviceTransferConfig(
                    config.totalBlocks,
                    chunkSize,
                    workerCount,
                    manager.fileRouteClient,
                ),
                dynamicMaxParallelismProvider = {
                    adaptiveDeviceTransferRuntimeMax(
                        config.totalBlocks,
                        chunkSize,
                        workerCount,
                        manager.fileRouteClient,
                    )
                },
            ) { blockIndex ->
                ensureActive()
                val start = blockIndex * chunkSize.toLong()
                val end = minOf(start + chunkSize.toLong(), config.totalBytes)
                ensureActive()
                val readResult = FileUtils.readFileRange(srcFileSimpleInfoPath, start, end)

                if (readResult.isFailure) {
                    val error = readResult.exceptionOrNull()
                    val msg = error.toTaskFailureMessage("读取失败")
                    if (error.isMissingSourceFileFailure()) {
                        uploadStateMutex.withLock {
                            sourceMissingDuringUpload = true
                        }
                    } else {
                        uploadStateMutex.withLock {
                            nonSkipFailureDuringUpload = true
                        }
                        taskState.putResult(task, destFileSimpleInfoPath, msg)
                    }
                    LogKit.w(
                        "上传分块读取失败: path=$srcFileSimpleInfoPath, idx=$blockIndex, " +
                            "range=$start..$end, error=$msg"
                    )
                    return@processConcurrentChunks false
                }

                val blockData = readResult.getOrNull() ?: byteArrayOf()
                val blockBytes = blockData.size.toLong()
                ensureActive()
                val shouldSkipWrite = uploadStateMutex.withLock { sourceMissingDuringUpload }
                if (shouldSkipWrite) {
                    LogKit.w(
                        "源文件已消失，跳过后续分块写入: path=$srcFileSimpleInfoPath, idx=$blockIndex, " +
                            "range=$start..$end"
                    )
                    return@processConcurrentChunks false
                }
                val writeResult = sharedTransferSemaphore.withPermit {
                    ensureActive()
                    delayForHttpTransferBackoff(manager.fileRouteClient.transferStatus())
                    manager.fileRouteClient.writeBytes(
                        fileSize = fileSimpleInfo.size,
                        blockIndex = blockIndex.toLong(),
                        blockLength = blockBytes,
                        path = destFileSimpleInfoPath,
                        byteArray = blockData,
                        startOffset = start,
                    )
                }

                val writeOk = writeResult.isSuccess && writeResult.getOrDefault(false)
                if (!writeOk) {
                    val msg = writeResult.exceptionOrNull().toTaskFailureMessage("写入失败")
                    uploadStateMutex.withLock {
                        nonSkipFailureDuringUpload = true
                    }
                    LogKit.w(
                        "上传分块写入失败: path=$destFileSimpleInfoPath, idx=$blockIndex, " +
                            "range=$start..$end, error=$msg"
                    )
                    taskState.putResult(task, destFileSimpleInfoPath, msg)
                    return@processConcurrentChunks false
                }
                uploadStateMutex.withLock {
                    writtenChunkCount++
                }

                ensureActive()
                progressTracker.updateProgress(blockBytes, "上传进度")
                true
            }

            LogKit.i("上传完成: ${fileSimpleInfo.name} 结果=${allOk}")
            val skippedMissingSource = uploadStateMutex.withLock {
                sourceMissingDuringUpload && writtenChunkCount == 0 && !nonSkipFailureDuringUpload
            }
            if (skippedMissingSource) {
                LogKit.w("源文件不存在，跳过上传: src=$srcFileSimpleInfoPath dest=$destFileSimpleInfoPath")
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }
            val missingAfterPartialWrite = uploadStateMutex.withLock {
                sourceMissingDuringUpload && writtenChunkCount > 0
            }
            if (missingAfterPartialWrite) {
                val msg = "源文件在上传过程中消失"
                taskState.putResult(task, destFileSimpleInfoPath, msg)
                return Result.failure(Exception(msg))
            }
            if (allOk) {
                taskState.removeResult(task, destFileSimpleInfoPath)
            }
            return Result.success(allOk)
        }

        // 远程 to 本地
        if (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Local) {
            if (fileSimpleInfo.size == 0L) {
                ensureActive()
                return FileUtils.createFile(destFileSimpleInfoPath)
                    .fold(
                        onSuccess = { item ->  Result.success(item) },
                        onFailure = { failure ->
                            taskState.putResult(
                                task,
                                destFileSimpleInfoPath,
                                failure.toTaskFailureMessage("写入失败")
                            )
                            Result.failure(failure)
                        }
                    )
            }

            val sourceFileService = manager.fileRouteClient
            val downloadPlan = sourceFileService.adaptiveTransferPlan()
            val fallbackChunkSize = minOf(
                transferChunkBytes(sourceFileService),
                downloadPlan.byteChunkBytes,
            ).coerceAtLeast(DEVICE_COPY_MIN_CHUNK_BYTES)
            val writeDownloadInfoLog = shouldWritePathTransferInfoLog(PathTransferLogKind.Download)
            if (fileSimpleInfo.size <= fallbackChunkSize.toLong()) {
                val totalBytes = fileSimpleInfo.size
                if (writeDownloadInfoLog) {
                    LogKit.i("开始下载: ${fileSimpleInfo.name} 大小=${totalBytes.formatBytes()}")
                }
                taskState.putResult(task, destFileSimpleInfoPath, "开始下载")
                val progressTracker = ProgressTracker(
                    task,
                    destFileSimpleInfoPath,
                    totalBytes,
                    httpSegmentCount(totalBytes, DEVICE_COPY_PROGRESS_BYTES).coerceAtLeast(1).toLong(),
                    taskState,
                    onProgress,
                    infoLogEnabled = writeDownloadInfoLog,
                )
                delayForHttpTransferBackoff(sourceFileService.transferStatus())
                val download = sourceFileService.downloadRangeToFile(
                    remotePath = srcFileSimpleInfoPath,
                    startOffset = 0L,
                    endOffset = totalBytes,
                    localPath = destFileSimpleInfoPath,
                    fileSize = totalBytes,
                    localOffset = 0L,
                ) { _, bytesWritten ->
                    ensureActive()
                    progressTracker.updateProgress(bytesWritten.toLong(), "下载进度")
                }
                if (download.isFailure || !download.getOrDefault(false)) {
                    taskState.putResult(
                        task,
                        destFileSimpleInfoPath,
                        download.exceptionOrNull().toTaskFailureMessage("读取失败")
                    )
                    return Result.failure(download.exceptionOrNull() ?: Exception("读取失败"))
                }

                ensureActive()
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }

            val streamChunkSize = minOf(
                DEVICE_COPY_STREAM_CHUNK_BYTES,
                downloadPlan.streamRangeBytes,
            ).coerceAtLeast(fallbackChunkSize)
            val streamChunkCount = httpSegmentCount(fileSimpleInfo.size, streamChunkSize)
            val streamWorkerCount = minOf(
                transferStreamWorkerCount(streamChunkCount, sourceFileService),
                downloadPlan.readParallelism,
            ).coerceAtLeast(1)
            val progressUnits = httpSegmentCount(fileSimpleInfo.size, DEVICE_COPY_PROGRESS_BYTES).coerceAtLeast(1)
            val streamConfig = TransferConfig(fileSimpleInfo.size, streamChunkCount, streamWorkerCount)
            if (writeDownloadInfoLog) {
                LogKit.i("开始长流下载: ${fileSimpleInfo.name} 大小=${streamConfig.totalBytes.formatBytes()}")
            }
            taskState.putResult(task, destFileSimpleInfoPath, "开始下载")

            val progressTracker = ProgressTracker(
                task,
                destFileSimpleInfoPath,
                streamConfig.totalBytes,
                progressUnits.toLong(),
                taskState,
                onProgress,
                infoLogEnabled = writeDownloadInfoLog,
            )
            val streamWrittenBytes = LongArray(streamConfig.totalBlocks)

            val streamOk = try {
                processHttpChunksUntilFailure(
                    chunkCount = streamConfig.totalBlocks,
                    parallelism = streamConfig.parallelism,
                    ensureActive = { ensureActive() },
                    operationConfig = adaptiveDeviceTransferConfig(
                        streamConfig.totalBlocks,
                        streamChunkSize,
                        DEVICE_COPY_STREAM_MAX_CONCURRENT_REQUESTS,
                        sourceFileService,
                    ),
                    dynamicMaxParallelismProvider = {
                        adaptiveDeviceTransferRuntimeMax(
                            streamConfig.totalBlocks,
                            streamChunkSize,
                            DEVICE_COPY_STREAM_MAX_CONCURRENT_REQUESTS,
                            sourceFileService,
                        )
                    },
                ) { segmentIndex ->
                    ensureActive()
                    val startOffset = segmentIndex * streamChunkSize.toLong()
                    val endOffset = minOf(startOffset + streamChunkSize.toLong(), streamConfig.totalBytes)
                    val expectedBytes = endOffset - startOffset
                    val download = sharedTransferSemaphore.withPermit {
                        ensureActive()
                        delayForHttpTransferBackoff(sourceFileService.transferStatus())
                        sourceFileService.streamFileRangeToFile(
                            remotePath = srcFileSimpleInfoPath,
                            startOffset = startOffset,
                            endOffset = endOffset,
                            localPath = destFileSimpleInfoPath,
                            fileSize = fileSimpleInfo.size,
                            localOffset = startOffset,
                        ) { offset, bytesWritten ->
                            ensureActive()
                            val segmentProgress = ((offset - startOffset) + bytesWritten)
                                .coerceAtLeast(0L)
                                .coerceAtMost(expectedBytes)
                            val delta = segmentProgress - streamWrittenBytes[segmentIndex]
                            if (delta > 0L) {
                                streamWrittenBytes[segmentIndex] = segmentProgress
                                progressTracker.updateProgress(delta, "下载进度")
                            }
                        }
                    }
                    if (download.isFailure || !download.getOrDefault(false)) {
                        val error = download.exceptionOrNull() ?: Exception("读取失败")
                        if (!shouldFallbackDeviceDirectStreamFailure(error)) {
                            val message = error.toTaskFailureMessage("读取失败")
                            LogKit.w("长流下载分段停止: $message")
                            taskState.putResult(task, destFileSimpleInfoPath, message)
                            throw error
                        }
                        LogKit.w("长流下载分段失败，准备回退补齐: ${error.message}")
                        return@processHttpChunksUntilFailure false
                    }
                    val missingProgress = expectedBytes - streamWrittenBytes[segmentIndex]
                    if (missingProgress > 0L) {
                        streamWrittenBytes[segmentIndex] = expectedBytes
                        progressTracker.updateProgress(missingProgress, "下载进度")
                    }
                    true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                taskState.putResult(task, destFileSimpleInfoPath, error.toTaskFailureMessage("读取失败"))
                return Result.failure(error)
            }

            if (streamOk) {
                if (writeDownloadInfoLog) {
                    LogKit.i("长流下载完成: ${fileSimpleInfo.name} 结果=true")
                }
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }

            val fallbackRanges = remainingDeviceDirectFallbackRanges(
                totalBytes = streamConfig.totalBytes,
                streamChunkBytes = streamChunkSize,
                fallbackChunkBytes = fallbackChunkSize,
                streamWrittenBytes = streamWrittenBytes,
            )

            if (fallbackRanges.isEmpty()) {
                if (writeDownloadInfoLog) {
                    LogKit.i("长流下载完成: ${fileSimpleInfo.name} 结果=true")
                }
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }

            LogKit.w("长流下载未完成，回退分片补齐: ${fileSimpleInfo.name}, remainingRanges=${fallbackRanges.size}")
            taskState.putResult(task, destFileSimpleInfoPath, "长流下载降级，补齐剩余数据")
            val fallbackWorkerCount = transferWorkerCount(fallbackRanges.size, fallbackChunkSize, sourceFileService)
            val allOk = processConcurrentChunks(
                chunkCount = fallbackRanges.size,
                parallelism = fallbackWorkerCount,
                ensureActive = { ensureActive() },
                operationConfig = adaptiveDeviceTransferConfig(
                    fallbackRanges.size,
                    fallbackChunkSize,
                    DEVICE_COPY_MAX_CONCURRENT_REQUESTS,
                    sourceFileService,
                ),
                dynamicMaxParallelismProvider = {
                    adaptiveDeviceTransferRuntimeMax(
                        fallbackRanges.size,
                        fallbackChunkSize,
                        DEVICE_COPY_MAX_CONCURRENT_REQUESTS,
                        sourceFileService,
                    )
                },
            ) { rangeIndex ->
                ensureActive()
                val (startOffset, endOffset) = fallbackRanges[rangeIndex]
                val download = sharedTransferSemaphore.withPermit {
                    ensureActive()
                    delayForHttpTransferBackoff(sourceFileService.transferStatus())
                    sourceFileService.downloadBytesToFile(
                        remotePath = srcFileSimpleInfoPath,
                        startOffset = startOffset,
                        endOffset = endOffset,
                        localPath = destFileSimpleInfoPath,
                        fileSize = fileSimpleInfo.size,
                        localOffset = startOffset,
                    ) { _, bytesWritten ->
                        ensureActive()
                        progressTracker.updateProgress(bytesWritten.toLong(), "下载进度")
                    }
                }
                if (download.isFailure || !download.getOrDefault(false)) {
                    val error = download.exceptionOrNull() ?: Exception("读取失败")
                    taskState.putResult(task, destFileSimpleInfoPath, error.toTaskFailureMessage("读取失败"))
                    return@processConcurrentChunks false
                }
                true
            }
            if (!allOk) {
                taskState.putResult(
                    task,
                    destFileSimpleInfoPath,
                    taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = destFileSimpleInfoPath,
                        error = null,
                        fallback = "下载失败",
                    )
                )
            }

            if (writeDownloadInfoLog) {
                LogKit.i("下载完成: ${fileSimpleInfo.name} 结果=${allOk}")
            }
            if (allOk) {
                taskState.removeResult(task, destFileSimpleInfoPath)
            }
            return Result.success(allOk)
        }


        // 远程 to 远程
        if (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Device) {
            var destFileService: FileRouteClient = manager.fileRouteClient
            if (srcFileSimpleInfo.protocol == FileProtocol.Device && destFileSimpleInfo.protocol == FileProtocol.Device) {
                ensureActive()
                val socketDevice =
                    deviceState.socketDevices.firstOrNull { device -> device.id == destFileSimpleInfo.protocolId && device.httpClient != null }
                if (socketDevice == null) {
                    val error = DeviceEndpointUnavailableException("目标设备已断开连接")
                    taskState.putResult(task, destFileSimpleInfoPath, error.message ?: "复制失败")
                    return Result.failure(error)
                }
                destFileService = socketDevice.httpClient!!.fileRouteClient
            }
            if (fileSimpleInfo.size == 0L) {
                ensureActive()
                return destFileService.createFiles(listOf(destFileSimpleInfoPath))
                    .fold(
                        onSuccess = { item ->
                            if (item.isNotEmpty()) {
                                val first = item.first()
                                if (first.isFailure) {
                                    val msg = first.exceptionOrNull().toTaskFailureMessage("创建失败")
                                    taskState.putResult(task, destFileSimpleInfoPath, msg)
                                }
                                first
                            } else {
                                Result.success(false)
                            }
                        },
                        onFailure = { error ->
                            taskState.putResult(
                                task,
                                destFileSimpleInfoPath,
                                error.toTaskFailureMessage("创建失败")
                            )
                            Result.failure(error)
                        }
                    )
            }

            val sourceFileService = manager.fileRouteClient
            val sourcePlan = sourceFileService.adaptiveTransferPlan()
            val destPlan = destFileService.adaptiveTransferPlan()
            val chunkSize = minOf(
                transferChunkBytes(sourceFileService, destFileService),
                sourcePlan.byteChunkBytes,
                destPlan.byteChunkBytes,
            ).coerceAtLeast(DEVICE_COPY_MIN_CHUNK_BYTES)
            if (fileSimpleInfo.size <= chunkSize.toLong()) {
                val totalBytes = fileSimpleInfo.size
                LogKit.i("开始传输: ${fileSimpleInfo.name} 大小=${totalBytes.formatBytes()}")
                taskState.putResult(task, destFileSimpleInfoPath, "开始传输")
                val progressTracker = ProgressTracker(
                    task,
                    destFileSimpleInfoPath,
                    totalBytes,
                    httpSegmentCount(totalBytes, DEVICE_COPY_PROGRESS_BYTES).coerceAtLeast(1).toLong(),
                    taskState,
                    onProgress,
                )
                delayForHttpTransferBackoff(sourceFileService.transferStatus())
                val read = sourceFileService.readBytes(
                    srcFileSimpleInfoPath,
                    0L,
                    totalBytes,
                )
                if (read.isFailure) {
                    taskState.putResult(
                        task,
                        destFileSimpleInfoPath,
                        read.exceptionOrNull().toTaskFailureMessage("读取失败")
                    )
                    return Result.failure(read.exceptionOrNull() ?: Exception("读取失败"))
                }

                val bytes = read.getOrNull() ?: byteArrayOf()
                ensureActive()
                delayForHttpTransferBackoff(destFileService.transferStatus())
                val write = destFileService.writeBytes(
                    fileSize = totalBytes,
                    blockIndex = 0L,
                    blockLength = bytes.size.toLong(),
                    path = destFileSimpleInfoPath,
                    byteArray = bytes,
                    startOffset = 0L,
                )
                val ok = write.isSuccess && write.getOrDefault(false)
                if (!ok) {
                    taskState.putResult(
                        task,
                        destFileSimpleInfoPath,
                        write.exceptionOrNull().toTaskFailureMessage("写入失败")
                    )
                    return Result.failure(write.exceptionOrNull() ?: Exception("写入失败"))
                }

                ensureActive()
                progressTracker.updateProgress(bytes.size.toLong(), "传输进度")
                taskState.removeResult(task, destFileSimpleInfoPath)
                return Result.success(true)
            }

            val chunkCount = httpSegmentCount(fileSimpleInfo.size, chunkSize)
            val workerCount = minOf(
                transferWorkerCount(chunkCount, chunkSize, sourceFileService, destFileService),
                sourcePlan.readParallelism,
                destPlan.writeParallelism,
            ).coerceAtLeast(1)
            val progressUnits = httpSegmentCount(fileSimpleInfo.size, DEVICE_COPY_PROGRESS_BYTES).coerceAtLeast(1)
            val config = TransferConfig(fileSimpleInfo.size, chunkCount, workerCount)
            LogKit.i("开始传输: ${fileSimpleInfo.name} 大小=${config.totalBytes.formatBytes()}")
            taskState.putResult(task, destFileSimpleInfoPath, "开始传输")

            val progressTracker = ProgressTracker(
                task, destFileSimpleInfoPath, config.totalBytes, progressUnits.toLong(), taskState, onProgress
            )

            val readTransferSemaphore =
                if (allowDuplexDeviceTransfer) Semaphore(config.parallelism) else sharedTransferSemaphore
            val writeParallelism = sameTargetFileWriteParallelism(
                minOf(config.parallelism, destPlan.writeParallelism).coerceAtLeast(1)
            )
            val writeTransferSemaphore =
                if (allowDuplexDeviceTransfer) Semaphore(writeParallelism) else sharedTransferSemaphore
            var committedBytes = 0L
            val pipelineResult = runDeviceTransportPipeline(
                totalBytes = config.totalBytes,
                config = DeviceTransportPipelineConfig(
                    chunkSize = chunkSize,
                    readParallelism = config.parallelism,
                    writeParallelism = writeParallelism,
                    queueDepth = minOf(
                        HttpRouteClientManager.DEVICE_DIRECT_PREFETCH_QUEUE_DEPTH,
                        config.parallelism,
                        sourcePlan.queueDepth,
                        destPlan.queueDepth,
                    ).coerceAtLeast(1),
                ),
                readChunk = { _, startOffset, endOffset ->
                    readTransferSemaphore.withPermit {
                        ensureActive()
                        delayForHttpTransferBackoff(sourceFileService.transferStatus())
                        val read = sourceFileService.readBytes(
                            srcFileSimpleInfoPath,
                            startOffset,
                            endOffset,
                        )
                        if (read.isFailure) {
                            taskState.putResult(
                                task,
                                destFileSimpleInfoPath,
                                read.exceptionOrNull().toTaskFailureMessage("读取失败")
                            )
                        }
                        read
                    }
                },
                writeChunk = { chunk ->
                    writeTransferSemaphore.withPermit {
                        ensureActive()
                        delayForHttpTransferBackoff(destFileService.transferStatus())
                        val write = destFileService.writeBytes(
                            fileSize = fileSimpleInfo.size,
                            blockIndex = chunk.index.toLong(),
                            blockLength = chunk.size.toLong(),
                            path = destFileSimpleInfoPath,
                            byteArray = chunk.bytes,
                            startOffset = chunk.startOffset,
                        )
                        if (write.isFailure || !write.getOrDefault(false)) {
                            taskState.putResult(
                                task,
                                destFileSimpleInfoPath,
                                write.exceptionOrNull().toTaskFailureMessage("写入失败")
                            )
                        }
                        write
                    }
                },
                onChunkCommitted = { progress ->
                    ensureActive()
                    val deltaBytes = progress.transferredBytes - committedBytes
                    committedBytes = progress.transferredBytes
                    progressTracker.updateProgress(deltaBytes, "传输进度")
                },
            )
            pipelineResult.exceptionOrNull()?.let { error ->
                if (error is CancellationException) throw error
            }
            val allOk = pipelineResult.isSuccess && pipelineResult.getOrDefault(0L) == config.totalBytes

            LogKit.i("传输完成: ${fileSimpleInfo.name} 结果=${allOk}")
            if (allOk) {
                taskState.removeResult(task, destFileSimpleInfoPath)
            } else {
                taskState.putResult(
                    task,
                    destFileSimpleInfoPath,
                    pipelineResult.exceptionOrNull().toTaskFailureMessage("传输失败")
                )
            }
            return Result.success(allOk)
        }

        return Result.success(false)
        } catch (e: CancellationException) {
            return Result.failure(e)
        }
    }

    override suspend fun exists(path: String): Result<Boolean> {
        return exists(path = path, requestId = null, batchId = null)
    }

    suspend fun exists(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("检查路径存在（客户端）: path=$path")
            val request = PathExistsRequest(path)
            val response = httpClient.post("/api/paths/exists") {
                setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("检查路径存在失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val exists = decodeHttpSuccessBody<Boolean>(bytes)
            LogKit.d("检查路径存在成功: path=$path, exists=$exists")
            Result.success(exists)
            } catch (e: Exception) {
            LogKit.e("检查路径存在异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun createDirectory(path: String): Result<Boolean> {
        return createDirectory(path = path, requestId = null, batchId = null)
    }

    suspend fun createDirectory(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("创建目录（客户端）: path=$path")
            val request = CreateDirectoryRequest(path)
            val response = httpClient.post("/api/paths/create-directory") {
                setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("创建目录失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val success = decodeHttpSuccessBody<Boolean>(bytes)
            LogKit.d("创建目录成功: path=$path")
            Result.success(success)
            } catch (e: Exception) {
            LogKit.e("创建目录异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun deleteDirectory(path: String): Result<Boolean> {
        return deleteDirectory(path = path, requestId = null, batchId = null)
    }

    suspend fun deleteDirectory(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("删除目录（客户端）: path=$path")
            val request = DeleteDirectoryRequest(path)
            val response = httpClient.post("/api/paths/delete-directory") {
                setFileManagerRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("删除目录失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.fileManagerBodyBytes()
            val success = decodeHttpSuccessBody<Boolean>(bytes)
            LogKit.d("删除目录成功: path=$path")
            Result.success(success)
            } catch (e: Exception) {
            LogKit.e("删除目录异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }
}
