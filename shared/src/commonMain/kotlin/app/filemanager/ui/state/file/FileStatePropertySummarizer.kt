package app.filemanager.ui.state.file

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.operation.OperationParallelismConfig
import app.filemanager.service.operation.TraversalEndpointKind
import app.filemanager.service.operation.processItemsAdaptive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class FileStatePropertySummarizer(
    private val collectDirectoryEntries: suspend (
        root: FileSimpleInfo,
        ensureRunning: suspend () -> Unit,
        onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit,
    ) -> List<FileSimpleInfo>,
    private val resolveParallelism: (TraversalEndpointKind, String) -> OperationParallelismConfig,
    private val resolveRuntimeMax: (TraversalEndpointKind, String) -> Int,
) {
    suspend fun summarizeFileProperties(
        file: FileSimpleInfo,
        onProgress: suspend (FilePropertySummary) -> Unit = {},
    ): Result<FilePropertySummary> {
        return try {
            if (!file.isDirectory) {
                val summary = file.toSelectedFilePropertySummary()
                onProgress(summary)
                return Result.success(summary)
            }

            var summary = FilePropertySummary()
            collectDirectoryEntries(
                file,
                { currentCoroutineContext().ensureActive() },
            ) { entries ->
                val delta = entries.toFilePropertySummary()
                if (delta.hasContent()) {
                    summary += delta
                    onProgress(summary)
                }
            }
            Result.success(summary)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    suspend fun summarizeFileProperties(
        files: List<FileSimpleInfo>,
        onProgress: suspend (FilePropertySummary) -> Unit = {},
    ): Result<FilePropertySummary> {
        return try {
            if (files.isEmpty()) {
                val summary = FilePropertySummary()
                onProgress(summary)
                return Result.success(summary)
            }

            var summary = files.toSelectedFilePropertySummary()
            var firstError: Throwable? = null
            val summaryMutex = Mutex()
            onProgress(summary)

            val directories = files.filter { item -> item.isDirectory }
            if (directories.isNotEmpty()) {
                val directoriesByEndpoint = directories.groupBy { directory ->
                    directory.protocol to directory.protocolId
                }
                for ((endpoint, endpointDirectories) in directoriesByEndpoint) {
                    val (protocol, protocolId) = endpoint
                    val endpointKind = protocol.toTraversalEndpointKind()
                    processItemsAdaptive(
                        items = endpointDirectories,
                        config = resolveParallelism(endpointKind, protocolId),
                        ensureRunning = { currentCoroutineContext().ensureActive() },
                        dynamicMaxParallelismProvider = {
                            resolveRuntimeMax(endpointKind, protocolId)
                        },
                    ) { directory ->
                        try {
                            collectDirectoryEntries(
                                directory,
                                { currentCoroutineContext().ensureActive() },
                            ) { entries ->
                                val delta = entries.toFilePropertySummary()
                                if (!delta.hasContent()) return@collectDirectoryEntries
                                summaryMutex.withLock {
                                    summary += delta
                                    onProgress(summary)
                                }
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Throwable) {
                            summaryMutex.withLock {
                                if (firstError == null) firstError = error
                            }
                        }
                    }
                }
            }

            firstError?.let { error -> Result.failure<FilePropertySummary>(error) }
                ?: Result.success(summary)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }
}
