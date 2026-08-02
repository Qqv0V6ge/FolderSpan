package com.folderspan.service.http.client

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.*
import com.folderspan.service.data.*
import com.folderspan.service.file.DeviceTransportPipelineConfig
import com.folderspan.service.file.runDeviceTransportPipeline
import com.folderspan.service.file.sameTargetFileWriteParallelism
import com.folderspan.service.operation.*
import com.folderspan.security.DestinationOperation
import com.folderspan.security.LocalFileStagingTransaction
import com.folderspan.security.requireDeclaredTransferBytes
import com.folderspan.security.joinValidatedTransferPath
import com.folderspan.security.parseTransferRelativePath
import com.folderspan.security.resolveContainedTransferPath
import com.folderspan.ui.state.main.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import io.ktor.util.date.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Duration.Companion.milliseconds

internal class PathRouteWriteTransferClient(
    private val manager: HttpRouteClientManager,
    private val deviceState: DeviceState,
    private val taskState: TaskState,
    private val ensureCopyActiveBlock: suspend (Task, FileSimpleInfo?, FileSimpleInfo?) -> Unit,
) {
    private suspend fun ensureCopyActive(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo? = null,
        destFileSimpleInfo: FileSimpleInfo? = null,
    ) {
        ensureCopyActiveBlock(task, srcFileSimpleInfo, destFileSimpleInfo)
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
        deviceTransferStatusSamples(*clients).minOfOrNull { status -> status.recommendedParallelRequests }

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
                        force = totalBytes in 1..doneBytes,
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
        runCatching {
            requireDeclaredTransferBytes(fileSimpleInfo.size.coerceAtLeast(0L))
        }.getOrElse { error -> return Result.failure(error) }
        val relativePath = runCatching {
            parseTransferRelativePath(fileSimpleInfo.path)
        }.getOrElse { error ->
            return Result.failure(error)
        }
        val srcFileSimpleInfoPath = if (srcFileSimpleInfo.protocol == FileProtocol.Local) {
            resolveContainedTransferPath(
                authorizedRoot = srcFileSimpleInfo.path,
                relativePath = relativePath,
                operation = DestinationOperation.Read,
            ).getOrElse { error -> return Result.failure(error) }
        } else {
            joinValidatedTransferPath(srcFileSimpleInfo.path, relativePath, "/")
        }
        val destFileSimpleInfoPath = if (destFileSimpleInfo.protocol == FileProtocol.Local) {
            resolveContainedTransferPath(
                authorizedRoot = destFileSimpleInfo.path,
                relativePath = relativePath,
                operation = DestinationOperation.Write,
            ).getOrElse { error -> return Result.failure(error) }
        } else {
            joinValidatedTransferPath(destFileSimpleInfo.path, relativePath, "/")
        }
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
            val sourceFileService = manager.fileRouteClient
            val transaction = runCatching {
                LocalFileStagingTransaction(
                    finalPath = destFileSimpleInfoPath,
                    expectedBytes = fileSimpleInfo.size,
                )
            }.getOrElse { error -> return Result.failure(error) }
            transaction.prepare().getOrElse { error -> return Result.failure(error) }
            val localWritePath = transaction.stagingPath
            if (fileSimpleInfo.size == 0L) {
                ensureActive()
                val verified = sourceFileService.readBytes(srcFileSimpleInfoPath, 0L, 0L)
                if (verified.isFailure || verified.getOrNull()?.isNotEmpty() == true) {
                    transaction.rollback()
                    return Result.failure(verified.exceptionOrNull() ?: IllegalStateException("空文件响应无效"))
                }
                return transaction.commit()
            }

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
                    localPath = localWritePath,
                    fileSize = totalBytes,
                    localOffset = 0L,
                ) { _, bytesWritten ->
                    ensureActive()
                    progressTracker.updateProgress(bytesWritten.toLong(), "下载进度")
                }
                if (download.isFailure || !download.getOrDefault(false)) {
                    transaction.rollback()
                    taskState.putResult(
                        task,
                        destFileSimpleInfoPath,
                        download.exceptionOrNull().toTaskFailureMessage("读取失败")
                    )
                    return Result.failure(download.exceptionOrNull() ?: Exception("读取失败"))
                }

                ensureActive()
                taskState.removeResult(task, destFileSimpleInfoPath)
                return transaction.commit()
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
                            localPath = localWritePath,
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
                transaction.rollback()
                throw error
            } catch (error: Exception) {
                transaction.rollback()
                taskState.putResult(task, destFileSimpleInfoPath, error.toTaskFailureMessage("读取失败"))
                return Result.failure(error)
            }

            if (streamOk) {
                if (writeDownloadInfoLog) {
                    LogKit.i("长流下载完成: ${fileSimpleInfo.name} 结果=true")
                }
                taskState.removeResult(task, destFileSimpleInfoPath)
                return transaction.commit()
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
                return transaction.commit()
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
                        localPath = localWritePath,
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
                return transaction.commit()
            }
            transaction.rollback()
            return Result.success(false)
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

}
