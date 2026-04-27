package app.filemanager.ui.state.main

import app.filemanager.service.file.calculateDeviceTransportChunkCount
import app.filemanager.service.file.calculateDeviceTransportRange
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import kotlinx.coroutines.CancellationException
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
        while (completedChunks < totalChunks) {
            ensureRunning()
            val chunkIndex = completedChunks
            val (startOffset, endOffset) = calculateDeviceTransportRange(
                chunkIndex = chunkIndex,
                totalBytes = fileSize,
                chunkSize = chunkSize,
            )
            val bytes = readChunk(startOffset, endOffset).getOrElse { error -> throw error }
            val expectedBytes = (endOffset - startOffset).coerceAtLeast(0L)
            if (bytes.size.toLong() != expectedBytes) {
                throw IllegalStateException("读取的数据长度与请求范围不匹配")
            }
            val writeSuccess = writeChunk(chunkIndex, startOffset, bytes).getOrElse { error -> throw error }
            if (!writeSuccess) {
                throw IllegalStateException("写入失败")
            }
            completedChunks = chunkIndex + 1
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
        Result.success(true)
    } catch (cancel: CancellationException) {
        Result.failure(cancel)
    } catch (error: Throwable) {
        Result.failure(error)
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
