package app.filemanager.ui.state.main

import app.filemanager.service.file.calculateDeviceTransportChunkCount
import app.filemanager.service.file.calculateDeviceTransportRange
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.operation.OperationParallelismConfig
import app.filemanager.service.operation.processItemsAdaptive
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

    val totalChunks = calculateDeviceTransportChunkCount(fileSize, chunkSize)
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
            val completedByIndex = BooleanArray(totalChunks)
            for (index in 0 until completedChunks) {
                completedByIndex[index] = true
            }
            var contiguousCompletedChunks = completedChunks
            val checkpointMutex = Mutex()
            val remainingChunkIndexes = (completedChunks until totalChunks).toList()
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
                    completedByIndex[chunkIndex] = true
                    val previousCompletedChunks = contiguousCompletedChunks
                    while (contiguousCompletedChunks < totalChunks &&
                        completedByIndex[contiguousCompletedChunks]
                    ) {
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
        return checkpoint.copy(completedChunks = 0)
    }
    val currentTargetSize = targetSize() ?: return null
    val completedBytes = completedChunksToBytes(completedChunks, fileSize, chunkSize)
    if (currentTargetSize < completedBytes || currentTargetSize > fileSize) {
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
