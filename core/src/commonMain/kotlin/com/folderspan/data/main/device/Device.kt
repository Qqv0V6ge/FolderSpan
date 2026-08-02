package com.folderspan.data.main.device

import com.folderspan.PlatformType
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.extensions.formatDuration
import com.folderspan.extensions.formatPercent
import com.folderspan.extensions.formatSpeed
import com.folderspan.service.bookmark.DeviceBookmarkClient
import com.folderspan.service.data.CopyPathControlAction
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.RenameInfo
import com.folderspan.service.file.*
import com.folderspan.service.http.client.HttpRouteClientManager
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import com.folderspan.service.operation.HttpTransferStatus
import com.folderspan.service.operation.HttpTransferRuntimeTuning
import com.folderspan.service.operation.TraversalEndpointKind
import com.folderspan.service.operation.delayForHttpTransferBackoff
import com.folderspan.service.operation.collectDirectoryEntriesAdaptive
import com.folderspan.service.operation.processItemsAdaptive
import com.folderspan.service.operation.resolveOperationParallelism
import com.folderspan.service.operation.resolveOperationRuntimeMaxParallelism
import com.folderspan.service.operation.resolveTraversalParallelism
import com.folderspan.service.operation.resolveTraversalRuntimeMaxParallelism
import com.folderspan.service.path.DevicePathClient
import com.folderspan.service.webrtc.client.WebRtcDeviceFileClient
import com.folderspan.security.secureRandomToken
import com.folderspan.security.LocalFileStagingTransaction
import com.folderspan.ui.state.file.DrawerBookmark
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.ui.state.main.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private fun launchDeviceControlMonitor(block: suspend CoroutineScope.() -> Unit): Job {
    return CoroutineScope(SupervisorJob() + Dispatchers.Main).launch(block = block)
}

@Serializable
enum class DeviceType(type: String) {
    Android("Android"),
    IOS("IOS"),
    JVM("JVM"),
    JS("JS")
}

/**
 * 设备连接类型的枚举类，用于表示设备的连接状态。
 * @param type 设备连接类型的字符串标识。
 */
@Serializable
enum class DeviceConnectType(type: String) {
    /**
     * 表示设备连接的自动连接类型。
     *
     * AUTO_CONNECT 枚举值用于指示设备可以自动连接，无需进一步用户交互。
     */
    AUTO_CONNECT("AUTO_CONNECT"),

    /**
     * 表示设备连接状态为永久禁止连接。
     *
     * 用于指代设备被明确禁止连接到当前系统的状态。
     * 一旦设置为此状态,设备将不会再请求或尝试建立连接。
     */
    PERMANENTLY_BANNED("PERMANENTLY_BANNED"),

    /**
     * 表示设备连接已被批准的状态。
     */
    APPROVED("APPROVED"),

    /**
     * 表示设备连接已被拒绝的状态。
     *
     * REJECTED 枚举值用于指代设备的连接请求已经被明确拒绝。
     * 设备在此状态下不能建立连接，可能需要用户执行额外操作以更改状态。
     */
    REJECTED("REJECTED"),

    /**
     * 表示设备连接处于等待状态。
     *
     * WAITING 枚举值用于指代设备当前正在等待连接的状态。
     */
    WAITING("WAITING")
}

/**
 * 表示设备类别的枚举类。
 *
 * 该枚举类用于区分设备是客户端类型还是服务器类型。
 */
enum class DeviceCategory(type: String) {
    /**
     * 代表设备类别中的客户端类型。
     * CLIENT 表明该设备是客户端设备。
     * 枚举常量用来区分不同的设备类型。
     */
    CLIENT("CLIENT"),

    /**
     * 表示设备类别中的服务器类型。
     * SERVER 是设备类别的枚举常量之一，代表服务器设备。
     */
    SERVER("SERVER")
}

data class Device(
    val id: String,
    override val name: String,
    override val pathSeparator: String,
    val host: MutableMap<String, HttpRouteClientManager>,
    val type: DeviceType,
    val token: String,
    val pathClient: DevicePathClient? = null,
    val bookmarkClient: DeviceBookmarkClient? = null,
    val fileClient: DeviceFileClient? = null,
) : DiskBase(), KoinComponent {
    override fun toString(): String =
        "Device(id=$id, name=$name, pathSeparator=$pathSeparator, type=$type, hostCount=${host.size}, token=<redacted>)"

    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        read = true,
        write = true,
        paste = true,
        copy = true,
        move = true,
        delete = true,
        rename = true,
        setting = true,
        favorite = true,
        share = true,
        info = true,
    )

    private val deviceState: DeviceState by inject()
    private val taskState: TaskState by inject()

    private fun getConnect(): HttpRouteClientManager {
        return host.values.firstOrNull() ?: throw IllegalStateException("当前设备未建立 HTTP 连接")
    }

    val paths: PathOperations = PathOperations()
    val bookmarks: BookmarkOperations = BookmarkOperations()
    val files: FileOperations = FileOperations()

    inner class PathOperations {
        private fun getPathClient(): DevicePathClient {
            return pathClient ?: getConnect().pathRouteClient
        }

        /**
         * 返回 Device Server 路径列表接口最近上报的运行状态，供复制/移动/删除/属性遍历动态并发使用。
         */
        fun transferStatus(): HttpTransferStatus {
            return runCatching { getPathClient().transferStatus() }
                .getOrDefault(HttpTransferStatus.default())
        }

        suspend fun getRootPaths(): Result<List<PathInfo>> {
            return try {
                getPathClient().getRootPaths()
            } catch (e: Exception) {
                LogKit.e("设备获取根目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun getList(
            path: String,
            requestId: String? = null,
            batchId: String? = null,
        ): Result<List<FileSimpleInfo>> {
            return try {
                getPathClient().listPath(
                    request = ListRequest(path),
                    requestId = requestId,
                    batchId = batchId,
                )
            } catch (e: Exception) {
                LogKit.e("设备获取文件列表失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> {
            return try {
                getPathClient().traversePath(path)
            } catch (e: Exception) {
                LogKit.e("设备遍历路径失败: ${e.message}", e)
                flowOf(Result.failure(e))
            }
        }

        suspend fun exists(path: String): Result<Boolean> {
            return try {
                getPathClient().exists(path)
            } catch (e: Exception) {
                LogKit.e("设备检查路径存在失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createDirectory(path: String): Result<Boolean> {
            return try {
                getPathClient().createDirectory(path)
            } catch (e: Exception) {
                LogKit.e("设备创建目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun deleteDirectory(path: String): Result<Boolean> {
            return try {
                getPathClient().deleteDirectory(path)
            } catch (e: Exception) {
                LogKit.e("设备删除目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    inner class BookmarkOperations {
        private fun getBookmarkClient(): DeviceBookmarkClient {
            return bookmarkClient ?: getConnect().bookmarkRouteClient
        }

        suspend fun get(): Result<List<DrawerBookmark>> {
            return try {
                getBookmarkClient().getBookmarks()
            } catch (e: Exception) {
                LogKit.e("设备获取书签失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun create(
            name: String,
            path: String,
            iconType: DrawerBookmarkType,
            iconPath: String = ""
        ): Result<Boolean> {
            try {
                return getBookmarkClient().createBookmark(name, path, iconType, iconPath)
            } catch (e: Exception) {
                LogKit.e("设备创建书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }

        suspend fun update(
            id: Long,
            name: String,
            path: String,
            iconType: DrawerBookmarkType,
            iconPath: String = "",
        ): Result<Boolean> {
            try {
                return getBookmarkClient().updateBookmark(id, name, path, iconType, iconPath)
            } catch (e: Exception) {
                LogKit.e("设备更新书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }

        suspend fun delete(id: Long): Result<Boolean> {
            try {
                return getBookmarkClient().deleteBookmark(id)
            } catch (e: Exception) {
                LogKit.e("设备删除书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }
    }

    inner class FileOperations {
        private fun getFileClient(): DeviceFileClient {
            return fileClient ?: getConnect().fileRouteClient
        }

        private fun resolveTransferDevice(deviceId: String): Device? {
            if (deviceId.isBlank()) return null
            return deviceState.resolveConnectedDevice(
                deviceId = deviceId,
                preferredDevice = this@Device.takeIf { it.id == deviceId }
            )
        }

        private fun Device.resolveTransferFileClient(): DeviceFileClient {
            return fileClient ?: host.values.firstOrNull()?.fileRouteClient
            ?: throw DeviceEndpointUnavailableException("设备已断开连接")
        }

        private fun Device.peekTransferFileClient(): DeviceFileClient? {
            return fileClient ?: host.values.firstOrNull()?.fileRouteClient
        }

        private fun Device.resolveTransferPathClient(): DevicePathClient {
            return pathClient ?: host.values.firstOrNull()?.pathRouteClient
            ?: throw DeviceEndpointUnavailableException("设备已断开连接")
        }

        private fun Device.requiresTransportAgnosticCopy(): Boolean {
            return host.isEmpty() && fileClient != null
        }

        private fun resolveTransportPipelineConfig(
            sourceDevice: Device?,
            targetDevice: Device?,
        ): DeviceTransportPipelineConfig {
            val isWebRtcTransport = listOfNotNull(sourceDevice, targetDevice)
                .any { it.requiresTransportAgnosticCopy() }
            return if (isWebRtcTransport) {
                resolveWebRtcRpcCopyPipelineConfig()
            } else {
                val sourceStatus = sourceDevice
                    ?.peekTransferFileClient()
                    ?.takeUnless { client -> client is WebRtcDeviceFileClient }
                    ?.transferStatus()
                    ?.clamped()
                val targetStatus = targetDevice
                    ?.peekTransferFileClient()
                    ?.takeUnless { client -> client is WebRtcDeviceFileClient }
                    ?.transferStatus()
                    ?.clamped()
                val statuses = listOfNotNull(sourceStatus, targetStatus)
                val runtimePlan = HttpTransferRuntimeTuning.plan(
                    maxChunkBytes = DEVICE_DIRECT_MAX_LENGTH,
                    maxParallelRequests = HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS,
                )
                val chunkSize = (
                    statuses.map { status -> status.recommendedChunkBytes } +
                        runtimePlan.recommendedChunkBytes
                    ).minOrNull() ?: runtimePlan.recommendedChunkBytes
                val safeChunkSize = chunkSize.coerceIn(1, DEVICE_DIRECT_MAX_LENGTH)
                val memoryBound = (HttpRouteClientManager.DEVICE_DIRECT_MAX_IN_FLIGHT_BYTES / safeChunkSize.toLong())
                    .coerceAtLeast(1L)
                    .coerceAtMost(HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS.toLong())
                    .toInt()
                fun boundedParallelism(requested: Int?): Int {
                    val candidate = requested ?: HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS
                    return minOf(
                        candidate.coerceAtLeast(1),
                        memoryBound,
                        runtimePlan.recommendedParallelRequests,
                    )
                }
                val queueDepth = minOf(
                    HttpRouteClientManager.DEVICE_DIRECT_PREFETCH_QUEUE_DEPTH,
                    memoryBound,
                    runtimePlan.recommendedParallelRequests,
                ).coerceAtLeast(1)
                DeviceTransportPipelineConfig(
                    chunkSize = safeChunkSize,
                    readParallelism = boundedParallelism(sourceStatus?.recommendedParallelRequests),
                    writeParallelism = sameTargetFileWriteParallelism(
                        boundedParallelism(targetStatus?.recommendedParallelRequests)
                    ),
                    queueDepth = queueDepth,
                )
            }
        }

        private suspend fun ensureTransportCopyActive(
            task: Task,
            srcDevice: Device?,
            destDevice: Device?,
        ) {
            if (!taskState.awaitIfPaused(task.key)) {
                throw CancellationException("任务已取消")
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw CancellationException("任务已取消")
            }
            if (srcDevice != null && srcDevice.id != this@Device.id && deviceState.devices.none { it.id == srcDevice.id }) {
                throw DeviceEndpointUnavailableException("源设备已断开连接")
            }
            if (destDevice != null && destDevice.id != this@Device.id && deviceState.devices.none { it.id == destDevice.id }) {
                throw DeviceEndpointUnavailableException("目标设备已断开连接")
            }
        }

        private suspend fun createRemoteDirectory(path: String, client: DeviceFileClient): Result<Boolean> {
            return client.createFolders(listOf(path)).fold(
                onSuccess = { results ->
                    if (results.isNotEmpty()) results.first() else Result.failure(Exception("文件夹创建失败"))
                },
                onFailure = { error -> Result.failure(error) }
            )
        }

        private suspend fun createRemoteFile(path: String, client: DeviceFileClient): Result<Boolean> {
            return client.createFiles(listOf(path)).fold(
                onSuccess = { results ->
                    if (results.isNotEmpty()) results.first() else Result.failure(Exception("创建失败"))
                },
                onFailure = { error -> Result.failure(error) }
            )
        }

        private suspend fun transferSingleFileViaClients(
            task: Task,
            sourcePath: String,
            targetPath: String,
            file: FileSimpleInfo,
            sourceDevice: Device?,
            targetDevice: Device?,
            reportTaskChunkProgress: Boolean = true,
        ): Result<Boolean> {
            suspend fun ensureRunning() = ensureTransportCopyActive(task, sourceDevice, targetDevice)
            val progressLabel = when {
                sourceDevice == null && targetDevice != null -> "上传"
                sourceDevice != null && targetDevice == null -> "下载"
                else -> "传输"
            }
            val startText = "开始$progressLabel"
            // Directory copies keep task counters on item granularity; only single-file
            // transfers should expose chunk counts as the task-level progress range.
            fun updateTaskChunkProgress(
                progressCur: String? = null,
                progressMax: String? = null,
            ) {
                if (!reportTaskChunkProgress) return
                progressCur?.let { taskState.putValue(task, "progressCur", it) }
                progressMax?.let { taskState.putValue(task, "progressMax", it) }
            }

            if (
                sourceDevice != null &&
                targetDevice != null &&
                sourceDevice.id == targetDevice.id
            ) {
                val copyRequestId = "device-copy:${task.key}:${file.path.ifBlank { file.name }}"
                val activeFileClient = sourceDevice.resolveTransferFileClient()
                return activeFileClient.copyPath(
                    srcPath = sourcePath,
                    destPath = targetPath,
                    requestId = copyRequestId,
                    onProgress = { progress ->
                        ensureRunning()
                        val resolvedPath = progress.path.ifBlank { targetPath }
                        taskState.putValue(task, "path", resolvedPath)
                        updateTaskChunkProgress(
                            progressCur = progress.progressCur.toString(),
                            progressMax = progress.progressMax.toString(),
                        )
                        if (progress.message.isNotBlank()) {
                            taskState.putResult(task, targetPath, progress.message)
                        }
                    }
                )
            }

            if (file.size == 0L) {
                val localTransaction = if (targetDevice == null) {
                    LocalFileStagingTransaction(targetPath, 0L).also { transaction ->
                        transaction.prepare().getOrThrow()
                    }
                } else {
                    null
                }
                val remoteTransaction = targetDevice?.let { device ->
                    RemoteDeviceStagingTransaction(device, targetPath)
                }
                val stagedPath = localTransaction?.stagingPath
                    ?: remoteTransaction?.stagingPath
                    ?: targetPath
                val created = when {
                    targetDevice != null -> createRemoteFile(stagedPath, targetDevice.resolveTransferFileClient())
                    else -> FileUtils.createFile(stagedPath)
                }
                if (created.isFailure || !created.getOrDefault(false)) {
                    localTransaction?.rollback()
                    remoteTransaction?.rollback()
                    return Result.failure(created.exceptionOrNull() ?: Exception("创建空文件暂存目标失败"))
                }
                val committed = when {
                    localTransaction != null -> localTransaction.commit()
                    remoteTransaction != null -> remoteTransaction.commit()
                    else -> Result.success(true)
                }
                if (committed.isFailure || !committed.getOrDefault(false)) {
                    localTransaction?.rollback()
                    remoteTransaction?.rollback()
                    return Result.failure(committed.exceptionOrNull() ?: Exception("发布空文件失败"))
                }
                return Result.success(true)
            }

            // For small files, skip stream-channel transfer and fall through to the RPC
            // pipeline.  Creating / destroying dedicated SCTP streams for every small file
            // in a folder copy causes delivery failures on some WebRTC stacks.
            val sourceWebRtcClient = sourceDevice?.resolveTransferFileClient() as? WebRtcDeviceFileClient
            val targetWebRtcClient = targetDevice?.resolveTransferFileClient() as? WebRtcDeviceFileClient
            val webRtcStreamFileThreshold = if (PlatformType == DeviceType.JS && sourceWebRtcClient != null && targetDevice == null) {
                1L
            } else {
                256L * 1024L
            }
            if (sourceWebRtcClient != null && targetDevice == null && file.size >= webRtcStreamFileThreshold) {
                ensureRunning()
                val startMs = Clock.System.now().toEpochMilliseconds()
                val rateSampler = TaskProgressRateSampler(initialAt = startMs)
                val streamRequestId = "webrtc-stream:${task.key}:${secureRandomToken(16)}"
                val controlMonitor = launchDeviceControlMonitor {
                    var lastPaused: Boolean? = null
                    while (isActive) {
                        if (taskState.isTaskCancelled(task.key)) {
                            runCatching {
                                sourceWebRtcClient.cancelTransfer(streamRequestId, "任务已取消")
                            }
                            break
                        }
                        val paused = taskState.isTaskPaused(task.key)
                        if (lastPaused != paused) {
                            if (paused) {
                                taskState.putResult(task, targetPath, TASK_REMOTE_PAUSE_REQUEST_MESSAGE)
                                val result = runCatching {
                                    sourceWebRtcClient.pauseTransfer(streamRequestId)
                                }.getOrNull()
                                if (result?.isSuccess == true && result.getOrDefault(false)) {
                                    taskState.putResult(task, targetPath, TASK_REMOTE_PAUSE_WAITING_MESSAGE)
                                } else {
                                    taskState.putResult(
                                        task,
                                        targetPath,
                                        result?.exceptionOrNull()?.message ?: TASK_REMOTE_PAUSE_FAILURE_MESSAGE
                                    )
                                }
                            } else if (lastPaused != null) {
                                taskState.putResult(task, targetPath, TASK_REMOTE_RESUME_REQUEST_MESSAGE)
                                val result = runCatching {
                                    sourceWebRtcClient.resumeTransfer(streamRequestId)
                                }.getOrNull()
                                if (result?.isSuccess == true && result.getOrDefault(false)) {
                                    taskState.putResult(task, targetPath, TASK_REMOTE_RESUME_WAITING_MESSAGE)
                                } else {
                                    taskState.putResult(
                                        task,
                                        targetPath,
                                        result?.exceptionOrNull()?.message ?: TASK_REMOTE_RESUME_FAILURE_MESSAGE
                                    )
                                }
                            }
                            lastPaused = paused
                        }
                        delay(100.milliseconds)
                    }
                }
                return try {
                    sourceWebRtcClient.downloadRemoteFile(
                        file.withCopy(path = sourcePath),
                        targetPath,
                        onProgress = { transferredBytes, totalBytes ->
                            val now = Clock.System.now().toEpochMilliseconds()
                            val rateSample = rateSampler.update(
                                completed = transferredBytes,
                                total = totalBytes,
                                now = now,
                                force = totalBytes in 1..transferredBytes,
                            )
                            val chunkCount = calculateDeviceTransportChunkCount(totalBytes, resolveWebRtcRpcCopyChunkSize())
                            val completedChunks = if (transferredBytes <= 0L) 0 else
                                calculateDeviceTransportChunkCount(transferredBytes, resolveWebRtcRpcCopyChunkSize())
                                    .coerceAtMost(chunkCount)
                            taskState.putValue(task, "path", targetPath)
                            updateTaskChunkProgress(
                                progressCur = completedChunks.toString(),
                                progressMax = chunkCount.toString(),
                            )
                            taskState.putResult(
                                task,
                                targetPath,
                                "下载进度 ${transferredBytes.formatPercent(totalBytes)} (${completedChunks}/${chunkCount}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
                            )
                        },
                        requestId = streamRequestId,
                    )
                } finally {
                    controlMonitor.cancel()
                }
            }
            if (targetWebRtcClient != null && sourceDevice == null && file.size >= webRtcStreamFileThreshold) {
                ensureRunning()
                val startMs = Clock.System.now().toEpochMilliseconds()
                val rateSampler = TaskProgressRateSampler(initialAt = startMs)
                val streamRequestId = "webrtc-stream:${task.key}:${secureRandomToken(16)}"
                val controlMonitor = launchDeviceControlMonitor {
                    var lastPaused: Boolean? = null
                    while (isActive) {
                        if (taskState.isTaskCancelled(task.key)) {
                            runCatching {
                                targetWebRtcClient.cancelTransfer(streamRequestId, "任务已取消")
                            }
                            break
                        }
                        val paused = taskState.isTaskPaused(task.key)
                        if (lastPaused != paused) {
                            if (paused) {
                                taskState.putResult(task, targetPath, TASK_REMOTE_PAUSE_REQUEST_MESSAGE)
                                val result = runCatching {
                                    targetWebRtcClient.pauseTransfer(streamRequestId)
                                }.getOrNull()
                                if (result?.isSuccess == true && result.getOrDefault(false)) {
                                    taskState.putResult(task, targetPath, TASK_REMOTE_PAUSE_WAITING_MESSAGE)
                                } else {
                                    taskState.putResult(
                                        task,
                                        targetPath,
                                        result?.exceptionOrNull()?.message ?: TASK_REMOTE_PAUSE_FAILURE_MESSAGE
                                    )
                                }
                            } else if (lastPaused != null) {
                                taskState.putResult(task, targetPath, TASK_REMOTE_RESUME_REQUEST_MESSAGE)
                                val result = runCatching {
                                    targetWebRtcClient.resumeTransfer(streamRequestId)
                                }.getOrNull()
                                if (result?.isSuccess == true && result.getOrDefault(false)) {
                                    taskState.putResult(task, targetPath, TASK_REMOTE_RESUME_WAITING_MESSAGE)
                                } else {
                                    taskState.putResult(
                                        task,
                                        targetPath,
                                        result?.exceptionOrNull()?.message ?: TASK_REMOTE_RESUME_FAILURE_MESSAGE
                                    )
                                }
                            }
                            lastPaused = paused
                        }
                        delay(100.milliseconds)
                    }
                }
                return try {
                    targetWebRtcClient.uploadLocalFile(
                        file.withCopy(path = sourcePath),
                        targetPath,
                        onProgress = { transferredBytes, totalBytes ->
                            val now = Clock.System.now().toEpochMilliseconds()
                            val rateSample = rateSampler.update(
                                completed = transferredBytes,
                                total = totalBytes,
                                now = now,
                                force = totalBytes in 1..transferredBytes,
                            )
                            val chunkCount = calculateDeviceTransportChunkCount(totalBytes, resolveWebRtcRpcCopyChunkSize())
                            val completedChunks = if (transferredBytes <= 0L) 0 else
                                calculateDeviceTransportChunkCount(transferredBytes, resolveWebRtcRpcCopyChunkSize())
                                    .coerceAtMost(chunkCount)
                            taskState.putValue(task, "path", targetPath)
                            updateTaskChunkProgress(
                                progressCur = completedChunks.toString(),
                                progressMax = chunkCount.toString(),
                            )
                            taskState.putResult(
                                task,
                                targetPath,
                                "上传进度 ${transferredBytes.formatPercent(totalBytes)} (${completedChunks}/${chunkCount}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
                            )
                        },
                        requestId = streamRequestId,
                    )
                } finally {
                    controlMonitor.cancel()
                }
            }

            val pipelineConfig = resolveTransportPipelineConfig(sourceDevice, targetDevice)
            val chunkCount = calculateDeviceTransportChunkCount(file.size, pipelineConfig.chunkSize)
            val startMs = Clock.System.now().toEpochMilliseconds()
            val rateSampler = TaskProgressRateSampler(initialAt = startMs)
            taskState.putResult(task, targetPath, startText)
            updateTaskChunkProgress(progressMax = chunkCount.toString())
            val localTransaction = if (targetDevice == null) {
                LocalFileStagingTransaction(targetPath, file.size).also { transaction ->
                    transaction.prepare().getOrThrow()
                }
            } else {
                null
            }
            val remoteTransaction = targetDevice?.let { device ->
                RemoteDeviceStagingTransaction(device, targetPath)
            }
            val pipelineTargetPath = localTransaction?.stagingPath
                ?: remoteTransaction?.stagingPath
                ?: targetPath
            val pipelineResult = runDeviceTransportPipeline(
                totalBytes = file.size,
                config = pipelineConfig,
                readChunk = { _, startOffset, endOffset ->
                    ensureRunning()
                    when {
                        sourceDevice != null -> {
                            val sourceClient = sourceDevice.resolveTransferFileClient()
                            delayForHttpTransferBackoff(sourceClient.transferStatus())
                            sourceClient.readBytes(
                                sourcePath,
                                startOffset,
                                endOffset,
                            )
                        }
                        else -> FileUtils.readFileRange(sourcePath, startOffset, endOffset)
                    }.mapCatching { bytes ->
                        val expectedBytes = (endOffset - startOffset).coerceAtLeast(0L)
                        if (bytes.size.toLong() != expectedBytes) {
                            throw IllegalStateException("读取的数据长度与请求范围不匹配")
                        }
                        bytes
                    }
                },
                writeChunk = { chunk: DeviceTransportChunk ->
                    ensureRunning()
                    when {
                        targetDevice != null -> {
                            val targetClient = targetDevice.resolveTransferFileClient()
                            delayForHttpTransferBackoff(targetClient.transferStatus())
                            targetClient.writeBytes(
                                fileSize = file.size,
                                blockIndex = chunk.index.toLong(),
                                blockLength = chunk.size.toLong(),
                                path = pipelineTargetPath,
                                byteArray = chunk.bytes,
                                startOffset = chunk.startOffset,
                            )
                        }
                        else -> FileUtils.writeBytes(
                            path = pipelineTargetPath,
                            fileSize = file.size,
                            data = chunk.bytes,
                            offset = chunk.startOffset,
                        )
                    }
                },
                onChunkCommitted = { progress ->
                    val now = Clock.System.now().toEpochMilliseconds()
                    val rateSample = rateSampler.update(
                        completed = progress.transferredBytes,
                        total = file.size,
                        now = now,
                        force = file.size > 0L && progress.transferredBytes >= file.size,
                    )
                    val doneBlocks = progress.completedChunks.toLong()
                    val totalBlocks = progress.totalChunks.toLong().coerceAtLeast(1L)
                    taskState.putValue(task, "path", targetPath)
                    updateTaskChunkProgress(progressCur = progress.completedChunks.toString())
                    taskState.putResult(
                        task,
                        targetPath,
                        "${progressLabel}进度 ${progress.transferredBytes.formatPercent(file.size)} (${doneBlocks}/${totalBlocks}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
                    )
                },
            )
            if (pipelineResult.isFailure) {
                localTransaction?.rollback()
                remoteTransaction?.rollback()
                return Result.failure(pipelineResult.exceptionOrNull() ?: Exception("设备分块传输失败"))
            }
            val committed = when {
                localTransaction != null -> localTransaction.commit()
                remoteTransaction != null -> remoteTransaction.commit()
                else -> Result.success(true)
            }
            if (committed.isFailure || !committed.getOrDefault(false)) {
                localTransaction?.rollback()
                remoteTransaction?.rollback()
                return Result.failure(committed.exceptionOrNull() ?: Exception("发布完整传输文件失败"))
            }
            return Result.success(true)
        }

        private inner class RemoteDeviceStagingTransaction(
            private val targetDevice: Device,
            private val finalPath: String,
        ) {
            private val separator = targetDevice.pathSeparator.ifBlank { "/" }
            private val separatorIndex = finalPath.lastIndexOf(separator)
            private val parentPath = when {
                separatorIndex < 0 -> separator
                separatorIndex == 0 -> separator
                else -> finalPath.substring(0, separatorIndex)
            }
            private val finalName = finalPath.substring(separatorIndex + separator.length)
            private val token = secureRandomToken(18)
            private val stagingName = ".folderspan-transfer-$token.part"
            private val backupName = ".folderspan-transfer-$token.backup"
            val stagingPath = join(stagingName)
            private val backupPath = join(backupName)
            private var backupActive = false
            private var committed = false

            init {
                require(finalName.isNotBlank()) { "远端传输目标路径无效" }
            }

            suspend fun commit(): Result<Boolean> = runCatching {
                if (committed) return@runCatching true
                val targetExists = targetDevice.paths.exists(finalPath).getOrThrow()
                if (targetExists) {
                    val protected = rename(finalName, backupName)
                    if (protected.isFailure || !protected.getOrDefault(false)) {
                        throw protected.exceptionOrNull() ?: IllegalStateException("无法保护原远端传输目标")
                    }
                    backupActive = true
                }
                val activated = rename(stagingName, finalName)
                if (activated.isFailure || !activated.getOrDefault(false)) {
                    restoreBackup()
                    throw activated.exceptionOrNull() ?: IllegalStateException("无法发布完整远端传输文件")
                }
                committed = true
                if (backupActive) {
                    delete(backupPath)
                    backupActive = false
                }
                true
            }.onFailure {
                if (!committed) rollback()
            }

            suspend fun rollback() {
                if (!committed) delete(stagingPath)
                if (backupActive) restoreBackup()
            }

            private suspend fun restoreBackup() {
                if (!backupActive) return
                val restored = rename(backupName, finalName)
                if (restored.isSuccess && restored.getOrDefault(false)) backupActive = false
            }

            private suspend fun rename(oldName: String, newName: String): Result<Boolean> {
                return targetDevice.files.rename(listOf(RenameInfo(parentPath, oldName, newName)))
                    .mapCatching { results ->
                        val result = results.singleOrNull()
                            ?: throw IllegalStateException("远端重命名未返回唯一结果")
                        if (result.isFailure || !result.getOrDefault(false)) {
                            throw result.exceptionOrNull() ?: IllegalStateException("远端重命名失败")
                        }
                        true
                    }
            }

            private suspend fun delete(path: String) {
                runCatching { targetDevice.files.delete(listOf(path)) }
            }

            private fun join(name: String): String =
                if (parentPath.endsWith(separator)) parentPath + name else parentPath + separator + name
        }

        private suspend fun copyViaTransportClients(
            task: Task,
            srcFileSimpleInfo: FileSimpleInfo,
            destFileSimpleInfo: FileSimpleInfo,
            sourceDevice: Device?,
            targetDevice: Device?,
        ): Result<Boolean> {
            suspend fun ensureRunning() = ensureTransportCopyActive(task, sourceDevice, targetDevice)

            var successCount = 0
            var failureCount = 0
            var firstFailedPath: String? = null
            var firstError: String? = null
            val progressMutex = Mutex()

            fun recordFailure(targetPath: String, message: String) {
                failureCount++
                if (firstFailedPath == null) firstFailedPath = targetPath
                if (firstError == null) firstError = message.ifBlank { "复制失败" }
                taskState.putResult(task, targetPath, message.ifBlank { "复制失败" })
            }

            suspend fun recordEntryResult(
                success: Boolean,
                targetPath: String,
                message: String = "",
            ) {
                progressMutex.withLock {
                    if (success) {
                        successCount++
                        if (message.isNotEmpty()) {
                            taskState.putResult(task, targetPath, message)
                        } else {
                            taskState.removeResult(task, targetPath)
                        }
                    } else {
                        recordFailure(targetPath, message)
                    }
                    taskState.putValue(task, "progressCur", (successCount + failureCount).toString())
                }
            }

            suspend fun createRootDirectoryIfNeeded(): Result<Boolean> {
                if (!destFileSimpleInfo.isDirectory) return Result.success(true)
                return when {
                    targetDevice != null -> createRemoteDirectory(destFileSimpleInfo.path, targetDevice.resolveTransferFileClient())
                    else -> FileUtils.createFolder(destFileSimpleInfo.path)
                }
            }

            if (!srcFileSimpleInfo.isDirectory) {
                ensureRunning()
                return transferSingleFileViaClients(
                    task = task,
                    sourcePath = srcFileSimpleInfo.path,
                    targetPath = destFileSimpleInfo.path,
                    file = srcFileSimpleInfo,
                    sourceDevice = sourceDevice,
                    targetDevice = targetDevice,
                )
            }

            if (srcFileSimpleInfo.size == 0L) {
                ensureRunning()
                taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                return createRootDirectoryIfNeeded().also { result ->
                    if (result.isSuccess && result.getOrDefault(false)) {
                        taskState.removeResult(task, "")
                    }
                }
            }

            taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
            val rootCreate = createRootDirectoryIfNeeded()
            if (rootCreate.isFailure || !rootCreate.getOrDefault(false)) {
                return rootCreate
            }

            suspend fun collectSourceTraversalEntries(): List<FileSimpleInfo> {
                var discoveredEntries = 0
                val scanProgressPublisher = taskState.buildCopyScanProgressPublisher(task)
                fun updateDiscovered(entries: List<FileSimpleInfo>) {
                    discoveredEntries += entries.size
                    taskState.putCopyScanProgress(task, discoveredEntries)
                }

                return if (sourceDevice == null) {
                    collectDirectoryEntriesAdaptive(
                        root = srcFileSimpleInfo,
                        config = resolveTraversalParallelism(TraversalEndpointKind.Local),
                        pathSeparator = PathUtils.getPathSeparator(),
                        ensureRunning = { ensureRunning() },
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
                } else {
                    val sourcePathClient = sourceDevice.resolveTransferPathClient()
                    fun currentTransferStatus() = sourcePathClient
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
                        pathSeparator = sourceDevice.pathSeparator.ifBlank { PathUtils.getPathSeparator() },
                        ensureRunning = { ensureRunning() },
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
                        sourcePathClient
                            .listPath(
                                request = ListRequest(directory.path),
                                batchId = "device-copy-scan:${task.key}",
                            )
                            .map { entries ->
                                entries.map { entry ->
                                    entry.withCopy(
                                        protocol = FileProtocol.Device,
                                        protocolId = srcFileSimpleInfo.protocolId,
                                    )
                                }
                            }
                    }
                }
            }

            taskState.putCopyScanProgress(task)
            val traversalEntries = collectSourceTraversalEntries()
            val plannedEntries = traversalEntries.size
            val resolvedProgressMax = plannedEntries.coerceAtLeast(1)
            taskState.putValue(task, "progressMax", resolvedProgressMax.toString())
            taskState.putValue(task, "progressCur", "0")

            suspend fun processDirectoryEntry(entry: FileSimpleInfo) {
                ensureRunning()
                val targetPath = destFileSimpleInfo.path + entry.path
                taskState.putCreatingFolderProgress(task, targetPath)
                val result = when {
                    targetDevice != null -> createRemoteDirectory(targetPath, targetDevice.resolveTransferFileClient())
                    else -> FileUtils.createFolder(targetPath)
                }
                val success = result.isSuccess && result.getOrDefault(false)
                if (success) {
                    recordEntryResult(true, targetPath)
                } else {
                    recordEntryResult(
                        false,
                        targetPath,
                        taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = targetPath,
                            error = result.exceptionOrNull(),
                            fallback = "文件夹创建失败",
                        )
                    )
                }
            }

            suspend fun copyFileEntry(entry: FileSimpleInfo) {
                ensureRunning()
                val targetPath = destFileSimpleInfo.path + entry.path
                val sourcePath = srcFileSimpleInfo.path + entry.path
                taskState.removeResult(task, "")
                val result = transferSingleFileViaClients(
                    task = task,
                    sourcePath = sourcePath,
                    targetPath = targetPath,
                    file = entry,
                    sourceDevice = sourceDevice,
                    targetDevice = targetDevice,
                    reportTaskChunkProgress = false,
                )
                val success = result.isSuccess && result.getOrDefault(false)
                if (success) {
                    recordEntryResult(true, targetPath)
                } else {
                    recordEntryResult(
                        false,
                        targetPath,
                        taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = targetPath,
                            error = result.exceptionOrNull(),
                            fallback = "复制失败",
                        )
                    )
                }
            }

            fun currentOperationTransferStatuses() = listOfNotNull(
                sourceDevice
                    ?.peekTransferFileClient()
                    ?.takeUnless { client -> client is WebRtcDeviceFileClient }
                    ?.transferStatus()
                    ?.clamped()
                    ?.takeIf { status -> status.sampledAtMillis > 0L },
                targetDevice
                    ?.peekTransferFileClient()
                    ?.takeUnless { client -> client is WebRtcDeviceFileClient }
                    ?.transferStatus()
                    ?.clamped()
                    ?.takeIf { status -> status.sampledAtMillis > 0L },
            )

            fun currentOperationRemoteRecommended() =
                currentOperationTransferStatuses().minOfOrNull { status -> status.recommendedParallelRequests }

            fun currentOperationRemoteBusy() = currentOperationTransferStatuses().any { status ->
                status.busy || (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
            }

            suspend fun enqueueTraversalBatch(
                entries: List<FileSimpleInfo>,
            ) {
                if (entries.isEmpty()) return
                val normalizedEntries = entries
                    .map { item ->
                        item.withCopy(path = item.path.replaceFirst(srcFileSimpleInfo.path, ""))
                    }
                    .sortedWith(compareBy<FileSimpleInfo> { !it.isDirectory }.thenBy { it.path.length })
                normalizedEntries.filter { it.isDirectory }.forEach { entry ->
                    processDirectoryEntry(entry)
                }
                val files = normalizedEntries.filterNot { it.isDirectory }
                processItemsAdaptive(
                    items = files,
                    config = resolveOperationParallelism(
                        endpointKind = TraversalEndpointKind.Device,
                        remoteRecommendedParallelism = currentOperationRemoteRecommended(),
                        remoteBusy = currentOperationRemoteBusy(),
                    ),
                    ensureRunning = { ensureRunning() },
                    dynamicMaxParallelismProvider = {
                        resolveOperationRuntimeMaxParallelism(
                            endpointKind = TraversalEndpointKind.Device,
                            remoteRecommendedParallelism = currentOperationRemoteRecommended(),
                            remoteBusy = currentOperationRemoteBusy(),
                        )
                    },
                ) { entry ->
                    copyFileEntry(entry)
                }
            }

            if (plannedEntries == 0) {
                taskState.removeResult(task, "")
                taskState.putValue(task, "progressCur", resolvedProgressMax.toString())
                return Result.success(true)
            }

            enqueueTraversalBatch(traversalEntries)
            taskState.removeResult(task, "")

            if (failureCount > 0) {
                val summary = buildBatchTaskFailureMessage(
                    operation = "复制",
                    failureCount = failureCount,
                    firstFailedPath = firstFailedPath,
                    firstError = firstError,
                )
                taskState.putResult(task, destFileSimpleInfo.path, summary)
                return Result.failure(Exception(summary))
            }

            return Result.success(successCount == plannedEntries)
        }

        suspend fun rename(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>> {
            return try {
                getFileClient().renames(renameInfos)
            } catch (e: Exception) {
                LogKit.e("设备重命名失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getFileClient().createFolders(paths)
            } catch (e: Exception) {
                LogKit.e("设备创建文件夹失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getFileClient().createFiles(paths)
            } catch (e: Exception) {
                LogKit.e("设备创建文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun delete(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getFileClient().deletes(paths)
            } catch (e: Exception) {
                LogKit.e("设备删除文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun copyTo(
            task: Task,
            srcFileSimpleInfo: FileSimpleInfo,
            destFileSimpleInfo: FileSimpleInfo
        ): Result<Boolean> {
            return try {
                val sourceDevice = when (srcFileSimpleInfo.protocol) {
                    FileProtocol.Device -> resolveTransferDevice(srcFileSimpleInfo.protocolId)
                    else -> null
                }
                val targetDevice = when (destFileSimpleInfo.protocol) {
                    FileProtocol.Device -> resolveTransferDevice(destFileSimpleInfo.protocolId)
                    else -> null
                }
                val requiresTransportAgnosticCopy = listOfNotNull(sourceDevice, targetDevice)
                    .any { device -> device.requiresTransportAgnosticCopy() }

                if (
                    srcFileSimpleInfo.protocol == FileProtocol.Device &&
                    destFileSimpleInfo.protocol == FileProtocol.Device &&
                    srcFileSimpleInfo.protocolId.isNotBlank() &&
                    srcFileSimpleInfo.protocolId == destFileSimpleInfo.protocolId
                ) {
                    val copyRequestId = "device-copy:${task.key}"
                    val activeFileClient = getFileClient()
                    val cancelMonitor = launchDeviceControlMonitor {
                        var lastPaused: Boolean? = null
                        while (isActive) {
                            if (taskState.isTaskCancelled(task.key)) {
                                runCatching {
                                    activeFileClient.controlCopy(copyRequestId, CopyPathControlAction.Cancel)
                                }
                                break
                            }
                            val paused = taskState.isTaskPaused(task.key)
                            if (lastPaused != paused) {
                                if (paused) {
                                    taskState.putResult(task, destFileSimpleInfo.path, "正在请求远端暂停")
                                    val result = runCatching {
                                        activeFileClient.controlCopy(copyRequestId, CopyPathControlAction.Pause)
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
                                        activeFileClient.controlCopy(copyRequestId, CopyPathControlAction.Resume)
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
                        activeFileClient.copyPath(
                            srcPath = srcFileSimpleInfo.path,
                            destPath = destFileSimpleInfo.path,
                            requestId = copyRequestId,
                            onProgress = { progress: CopyPathProgress ->
                                taskState.putValue(task, "path", progress.path.ifBlank { destFileSimpleInfo.path })
                                taskState.putValue(task, "progressCur", progress.progressCur.toString())
                                taskState.putValue(task, "progressMax", progress.progressMax.toString())
                                if (progress.message.isNotBlank()) {
                                    taskState.putResult(task, destFileSimpleInfo.path, progress.message)
                                }
                            }
                        )
                    } finally {
                        cancelMonitor.cancel()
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
                if (requiresTransportAgnosticCopy) {
                    return copyViaTransportClients(
                        task = task,
                        srcFileSimpleInfo = srcFileSimpleInfo,
                        destFileSimpleInfo = destFileSimpleInfo,
                        sourceDevice = sourceDevice,
                        targetDevice = targetDevice,
                    )
                }
                getConnect().pathRouteClient.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
            } catch (e: Exception) {
                LogKit.e("设备复制文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun get(path: String): Result<FileSimpleInfo> {
            return try {
                getFileClient().getFileByPath(path)
            } catch (e: Exception) {
                LogKit.e("设备查询文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun getInfo(path: String): Result<FileInfo> {
            return try {
                getFileClient().getFileInfoByPath(path)
            } catch (e: Exception) {
                LogKit.e("设备查询文件信息失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun readLines(path: String): Result<List<String>> {
            return try {
                getFileClient().readFileLines(path)
            } catch (e: Exception) {
                LogKit.e("设备读取文件行失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun readBytes(
            path: String,
            startOffset: Long,
            endOffset: Long,
        ): Result<ByteArray> {
            return try {
                getFileClient().readBytes(path, startOffset, endOffset)
            } catch (e: Exception) {
                LogKit.e("设备读取文件范围失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun writeBytes(
            path: String,
            fileSize: Long,
            data: ByteArray,
            offset: Long,
            blockIndex: Long = 0L,
        ): Result<Boolean> {
            return try {
                getFileClient().writeBytes(
                    fileSize = fileSize,
                    blockIndex = blockIndex,
                    blockLength = data.size.toLong(),
                    path = path,
                    byteArray = data,
                    startOffset = offset,
                )
            } catch (e: Exception) {
                LogKit.e("设备写入文件范围失败: ${e.message}", e)
                Result.failure(e)
            }
        }

    }
}
