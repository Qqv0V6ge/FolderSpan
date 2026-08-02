package com.folderspan.ui.state.main

import com.folderspan.service.file.calculateDeviceTransportChunkCount
import com.folderspan.service.file.calculateDeviceTransportRange
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import com.folderspan.service.operation.OperationParallelismConfig
import com.folderspan.service.operation.processItemsAdaptive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

private const val TASK_FILE_RECOVERY_MIN_CHUNKS = 30

internal fun taskFileRecoveryMinBytes(): Long = MAX_LENGTH.toLong() * TASK_FILE_RECOVERY_MIN_CHUNKS

internal fun shouldUseTaskFileRecovery(fileSize: Long): Boolean {
    return fileSize >= taskFileRecoveryMinBytes()
}

internal fun shouldUseChunkOverallProgressForSingleFileTask(
    taskType: TaskType,
    totalEntries: Int,
    stage: TaskRuntimeStage,
): Boolean {
    return when (taskType) {
        TaskType.Copy -> totalEntries == 1
        TaskType.Move -> totalEntries == 2 && stage == TaskRuntimeStage.COPY
        TaskType.Delete -> false
    }
}

internal data class TaskFileTransferRecoveryProgress(
    val transferredBytes: Long,
    val completedChunks: Int,
    val totalChunks: Int,
    val resumed: Boolean,
)

/**
 * 未完成分片的只读惰性视图；索引在访问时计算，不按远端声明的分片数预先物化列表。
 */
internal fun pendingTransferChunkIndexes(
    completedChunks: Int,
    totalChunks: Int,
): List<Int> {
    require(completedChunks in 0..totalChunks) { "completedChunks is out of range" }
    return object : AbstractList<Int>() {
        override val size: Int = totalChunks - completedChunks

        override fun get(index: Int): Int {
            if (index !in 0 until size) {
                throw IndexOutOfBoundsException("index=$index, size=$size")
            }
            return completedChunks + index
        }
    }
}

/**
 * 带 checkpoint 的文件分片复制。
 *
 * 默认保持串行恢复语义；传入 operationConfig 后使用自适应并发复制未完成分片，
 * checkpoint 仍只提交连续完成的 chunk，保证中断后可以从稳定边界恢复。
 */
internal suspend fun copyFileWithTransferCheckpoint(
    taskKey: Long,
    entryId: String,
    destPath: String,
    fileSize: Long,
    chunkSize: Int,
    loadCheckpoint: () -> TaskRuntimeTransferCheckpoint?,
    saveCheckpoint: (TaskRuntimeTransferCheckpoint) -> Unit,
    deleteCheckpoint: () -> Unit,
    targetSize: suspend () -> Long?,
    sourceIdentity: suspend () -> String? = { null },
    validateCompletedPrefix: suspend (completedBytes: Long) -> Boolean = { false },
    readChunk: suspend (startOffset: Long, endOffset: Long) -> Result<ByteArray>,
    writeChunk: suspend (chunkIndex: Int, startOffset: Long, bytes: ByteArray) -> Result<Boolean>,
    ensureRunning: suspend () -> Unit,
    onProgress: suspend (TaskFileTransferRecoveryProgress) -> Unit = {},
    operationConfig: OperationParallelismConfig? = null,
    dynamicMaxParallelismProvider: (() -> Int)? = null,
    copyChunkDirectly: (suspend (chunkIndex: Int, startOffset: Long, endOffset: Long) -> Result<Boolean>)? = null,
): Result<Boolean> {
    if (fileSize < 0L) {
        return Result.failure(IllegalArgumentException("文件大小无效"))
    }
    if (chunkSize <= 0) {
        return Result.failure(IllegalArgumentException("分片大小无效"))
    }
    if (fileSize == 0L) {
        deleteCheckpoint()
        return Result.success(true)
    }

    val totalChunks = runCatching {
        calculateDeviceTransportChunkCount(fileSize, chunkSize)
    }.getOrElse { error ->
        return Result.failure(error)
    }
    val currentSourceIdentity = sourceIdentity()?.takeIf { identity -> identity.isNotBlank() }
    val loadedCheckpoint = loadCheckpoint()
    val normalizedCheckpoint = normalizeTransferCheckpoint(
        checkpoint = loadedCheckpoint,
        taskKey = taskKey,
        entryId = entryId,
        destPath = destPath,
        fileSize = fileSize,
        chunkSize = chunkSize,
        totalChunks = totalChunks,
        targetSize = targetSize,
        currentSourceIdentity = currentSourceIdentity,
        validateCompletedPrefix = validateCompletedPrefix,
    )
    if (loadedCheckpoint != null && normalizedCheckpoint == null) {
        deleteCheckpoint()
    }

    var completedChunks = normalizedCheckpoint?.completedChunks ?: 0
    val now = Clock.System.now().toEpochMilliseconds()
    val initialCheckpoint = normalizedCheckpoint?.copy(updatedAt = now)
        ?: TaskRuntimeTransferCheckpoint(
            taskKey = taskKey,
            entryId = entryId,
            destPath = destPath,
            fileSize = fileSize,
            chunkSize = chunkSize,
            sourceIdentity = currentSourceIdentity.orEmpty(),
            completedChunks = completedChunks,
            createdAt = now,
            updatedAt = now,
        )
    saveCheckpoint(initialCheckpoint)

    val resumed = completedChunks > 0
    onProgress(
        TaskFileTransferRecoveryProgress(
            transferredBytes = completedChunksToBytes(completedChunks, fileSize, chunkSize),
            completedChunks = completedChunks,
            totalChunks = totalChunks,
            resumed = resumed,
        )
    )

    return try {
        if (operationConfig == null) {
            while (completedChunks < totalChunks) {
                copyTransferChunkDirectly(
                    chunkIndex = completedChunks,
                    fileSize = fileSize,
                    chunkSize = chunkSize,
                    readChunk = readChunk,
                    writeChunk = writeChunk,
                    ensureRunning = ensureRunning,
                    copyChunkDirectly = copyChunkDirectly,
                )
                completedChunks++
                val committedAt = Clock.System.now().toEpochMilliseconds()
                saveCheckpoint(
                    initialCheckpoint.copy(
                        completedChunks = completedChunks,
                        updatedAt = committedAt,
                    )
                )
                onProgress(
                    TaskFileTransferRecoveryProgress(
                        transferredBytes = completedChunksToBytes(completedChunks, fileSize, chunkSize),
                        completedChunks = completedChunks,
                        totalChunks = totalChunks,
                        resumed = resumed,
                    )
                )
            }
        } else {
            var contiguousCompletedChunks = completedChunks
            val checkpointMutex = Mutex()
            val completedOutOfOrder = mutableSetOf<Int>()
            val remainingChunkIndexes = pendingTransferChunkIndexes(completedChunks, totalChunks)
            processItemsAdaptive(
                items = remainingChunkIndexes,
                config = operationConfig,
                ensureRunning = ensureRunning,
                dynamicMaxParallelismProvider = dynamicMaxParallelismProvider,
            ) { chunkIndex ->
                copyTransferChunkDirectly(
                    chunkIndex = chunkIndex,
                    fileSize = fileSize,
                    chunkSize = chunkSize,
                    readChunk = readChunk,
                    writeChunk = writeChunk,
                    ensureRunning = ensureRunning,
                    copyChunkDirectly = copyChunkDirectly,
                )
                checkpointMutex.withLock {
                    completedOutOfOrder.add(chunkIndex)
                    val previousCompletedChunks = contiguousCompletedChunks
                    while (completedOutOfOrder.remove(contiguousCompletedChunks)) {
                        contiguousCompletedChunks++
                    }
                    if (contiguousCompletedChunks != previousCompletedChunks) {
                        val committedAt = Clock.System.now().toEpochMilliseconds()
                        saveCheckpoint(
                            initialCheckpoint.copy(
                                completedChunks = contiguousCompletedChunks,
                                updatedAt = committedAt,
                            )
                        )
                        onProgress(
                            TaskFileTransferRecoveryProgress(
                                transferredBytes = completedChunksToBytes(
                                    contiguousCompletedChunks,
                                    fileSize,
                                    chunkSize,
                                ),
                                completedChunks = contiguousCompletedChunks,
                                totalChunks = totalChunks,
                                resumed = resumed,
                            )
                        )
                    }
                }
            }
        }
        if (currentSourceIdentity != null && sourceIdentity() != currentSourceIdentity) {
            throw IllegalStateException("源文件在恢复传输期间发生变化")
        }
        Result.success(true)
    } catch (cancel: CancellationException) {
        Result.failure(cancel)
    } catch (error: Throwable) {
        Result.failure(error)
    }
}

private suspend fun copyTransferChunkDirectly(
    chunkIndex: Int,
    fileSize: Long,
    chunkSize: Int,
    readChunk: suspend (startOffset: Long, endOffset: Long) -> Result<ByteArray>,
    writeChunk: suspend (chunkIndex: Int, startOffset: Long, bytes: ByteArray) -> Result<Boolean>,
    ensureRunning: suspend () -> Unit,
    copyChunkDirectly: (suspend (chunkIndex: Int, startOffset: Long, endOffset: Long) -> Result<Boolean>)?,
) {
    ensureRunning()
    val (startOffset, endOffset) = calculateDeviceTransportRange(
        chunkIndex = chunkIndex,
        totalBytes = fileSize,
        chunkSize = chunkSize,
    )
    if (copyChunkDirectly != null) {
        val directSuccess = copyChunkDirectly(chunkIndex, startOffset, endOffset).getOrElse { error -> throw error }
        if (!directSuccess) {
            throw IllegalStateException("写入失败")
        }
        return
    }
    val bytes = readChunk(startOffset, endOffset).getOrElse { error -> throw error }
    val expectedBytes = (endOffset - startOffset).coerceAtLeast(0L)
    if (bytes.size.toLong() != expectedBytes) {
        throw IllegalStateException("读取的数据长度与请求范围不匹配")
    }
    val writeSuccess = writeChunk(chunkIndex, startOffset, bytes).getOrElse { error -> throw error }
    if (!writeSuccess) {
        throw IllegalStateException("写入失败")
    }
}

private suspend fun normalizeTransferCheckpoint(
    checkpoint: TaskRuntimeTransferCheckpoint?,
    taskKey: Long,
    entryId: String,
    destPath: String,
    fileSize: Long,
    chunkSize: Int,
    totalChunks: Int,
    targetSize: suspend () -> Long?,
    currentSourceIdentity: String?,
    validateCompletedPrefix: suspend (completedBytes: Long) -> Boolean,
): TaskRuntimeTransferCheckpoint? {
    if (checkpoint == null) return null
    if (checkpoint.taskKey != taskKey ||
        checkpoint.entryId != entryId ||
        checkpoint.destPath != destPath ||
        checkpoint.fileSize != fileSize ||
        checkpoint.chunkSize != chunkSize
    ) {
        return null
    }
    val completedChunks = checkpoint.completedChunks.coerceIn(0, totalChunks)
    if (completedChunks <= 0) {
        return checkpoint.copy(
            sourceIdentity = currentSourceIdentity.orEmpty(),
            completedChunks = 0,
        )
    }
    if (currentSourceIdentity == null ||
        checkpoint.sourceIdentity.isBlank() ||
        checkpoint.sourceIdentity != currentSourceIdentity
    ) {
        return null
    }
    val currentTargetSize = targetSize() ?: return null
    val completedBytes = completedChunksToBytes(completedChunks, fileSize, chunkSize)
    if (currentTargetSize !in completedBytes..fileSize) {
        return null
    }
    if (!validateCompletedPrefix(completedBytes)) {
        return null
    }
    return checkpoint.copy(completedChunks = completedChunks)
}

private fun completedChunksToBytes(
    completedChunks: Int,
    fileSize: Long,
    chunkSize: Int,
): Long {
    if (completedChunks <= 0) return 0L
    return minOf(fileSize, completedChunks.toLong() * chunkSize.toLong())
}
