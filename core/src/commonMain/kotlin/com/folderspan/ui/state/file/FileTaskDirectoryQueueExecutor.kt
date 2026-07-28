package com.folderspan.ui.state.file

import strings.AppStrings

import com.folderspan.service.operation.OperationParallelismConfig
import com.folderspan.service.operation.processItemsAdaptive
import com.folderspan.ui.state.main.TaskRuntimeQueueEntry
import com.folderspan.ui.state.main.TaskRuntimeQueuedEntry
import com.folderspan.ui.state.main.isTaskLevelTransferFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal suspend fun executeDirectoryCreateQueueAdaptiveBatch(
    queuedEntries: List<TaskRuntimeQueuedEntry>,
    operationConfig: OperationParallelismConfig,
    ensureRunning: suspend () -> Unit = {},
    dynamicMaxParallelismProvider: () -> Int,
    createDirectory: suspend (TaskRuntimeQueueEntry) -> Result<Boolean>,
    retryableFailureFallback: String = AppStrings.ui_folder_creation_failed,
    onStarted: suspend (TaskRuntimeQueuedEntry, String) -> Unit = { _, _ -> },
    onActiveParallelismChanged: suspend (Int) -> Unit = {},
    onSuccess: suspend (TaskRuntimeQueuedEntry, String) -> Unit,
    onRetryableFailure: suspend (TaskRuntimeQueuedEntry, String, String) -> Unit,
    shouldContinueAfterFailure: (Throwable?) -> Boolean = { failure ->
        !failure.isTaskLevelTransferFailure()
    },
): Result<Boolean> {
    if (queuedEntries.isEmpty()) return Result.success(true)
    val activeMutex = Mutex()
    var activeCreates = 0
    suspend fun updateActiveCreates(delta: Int) {
        val activeCount = activeMutex.withLock {
            activeCreates = (activeCreates + delta).coerceAtLeast(0)
            activeCreates
        }
        onActiveParallelismChanged(activeCount)
    }
    return try {
        val layeredEntries = queuedEntries
            .sortedWith(
                compareBy<TaskRuntimeQueuedEntry> { item -> item.entry.directoryCreateDepth() }
                    .thenBy { item -> item.entry.order }
            )
            .groupBy { item -> item.entry.directoryCreateDepth() }
            .values
        layeredEntries.forEach { layerEntries ->
            processItemsAdaptive(
                items = layerEntries,
                config = operationConfig,
                ensureRunning = ensureRunning,
                dynamicMaxParallelismProvider = dynamicMaxParallelismProvider,
            ) { queuedEntry ->
                val entryPath = queuedEntry.entry.directoryCreateDisplayPath()
                onStarted(queuedEntry, entryPath)
                updateActiveCreates(1)
                try {
                    val result = createDirectory(queuedEntry.entry)
                    val failure = result.exceptionOrNull()
                    if (failure is CancellationException) {
                        throw failure
                    }
                    if (result.getOrNull() == true) {
                        onSuccess(queuedEntry, entryPath)
                        return@processItemsAdaptive
                    }
                    val message = failure?.message ?: retryableFailureFallback
                    if (shouldContinueAfterFailure(failure)) {
                        onRetryableFailure(queuedEntry, entryPath, message)
                        return@processItemsAdaptive
                    }
                    throw failure ?: Exception(message)
                } finally {
                    updateActiveCreates(-1)
                }
            }
        }
        onActiveParallelismChanged(0)
        Result.success(true)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Throwable) {
        onActiveParallelismChanged(0)
        Result.failure(error as? Exception ?: Exception(error))
    }
}

private fun TaskRuntimeQueueEntry.directoryCreateDisplayPath(): String {
    return dest.path.ifBlank { src.path }
}

private fun TaskRuntimeQueueEntry.directoryCreateDepth(): Int {
    val path = directoryCreateDisplayPath().trim().trimEnd('/', '\\')
    if (path.isBlank()) return 0
    return path.split('/', '\\').count { segment -> segment.isNotBlank() }
}
