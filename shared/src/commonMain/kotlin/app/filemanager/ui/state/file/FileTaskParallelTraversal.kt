package app.filemanager.ui.state.file

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.http.transfer.HttpTransferRuntimeTuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock

private const val LOCAL_TRAVERSAL_INITIAL_PARALLELISM = 8
private const val DEVICE_TRAVERSAL_INITIAL_PARALLELISM = 4
private const val REMOTE_TRAVERSAL_INITIAL_PARALLELISM = 4
private const val LOCAL_TRAVERSAL_MAX_PARALLELISM = 32
private const val DEVICE_TRAVERSAL_MAX_PARALLELISM = 12
private const val SHARE_TRAVERSAL_MAX_PARALLELISM = 12
private const val NETWORK_TRAVERSAL_MAX_PARALLELISM = 8
private const val TRAVERSAL_BUSY_MAX_PARALLELISM = 2
private const val TRAVERSAL_MIN_QUEUE_CAPACITY = 4
private const val TRAVERSAL_QUEUE_CAPACITY_FACTOR = 4
private const val TRAVERSAL_FAST_LISTING_MILLIS = 250L
private const val TRAVERSAL_SLOW_LISTING_MILLIS = 1_500L
private const val TRAVERSAL_CANCEL_POLL_INTERVAL_MS = 250L

internal enum class TraversalEndpointKind {
    Local,
    Device,
    Share,
    Network,
}

internal data class TraversalParallelismConfig(
    val initialParallelism: Int,
    val maxParallelism: Int,
    val queueCapacity: Int,
    val hardMaxParallelism: Int = maxParallelism,
) {
    fun normalized(): TraversalParallelismConfig {
        val safeHardMaxParallelism = hardMaxParallelism.coerceAtLeast(1)
        val safeMaxParallelism = maxParallelism.coerceIn(1, safeHardMaxParallelism)
        val safeInitialParallelism = initialParallelism.coerceIn(1, safeMaxParallelism)
        return copy(
            initialParallelism = safeInitialParallelism,
            maxParallelism = safeMaxParallelism,
            queueCapacity = queueCapacity.coerceAtLeast(TRAVERSAL_MIN_QUEUE_CAPACITY),
            hardMaxParallelism = safeHardMaxParallelism,
        )
    }
}

internal data class TraversalScanProgress(
    val discoveredEntries: Int,
    val currentParallelism: Int,
    val maxParallelism: Int,
    val activeRequests: Int,
    val scannedDirectories: Int,
)

private data class TraversalWorkerResult(
    val entries: Result<List<FileSimpleInfo>>,
    val durationMillis: Long,
)

internal fun resolveTraversalParallelism(
    endpointKind: TraversalEndpointKind,
    remoteRecommendedParallelism: Int? = null,
    remoteBusy: Boolean = false,
): TraversalParallelismConfig {
    val runtimePlan = currentTraversalRuntimePlan(endpointKind)
    return resolveTraversalParallelism(
        endpointKind = endpointKind,
        remoteRecommendedParallelism = remoteRecommendedParallelism,
        runtimeRecommendedParallelism = runtimePlan.recommendedParallelRequests,
        runtimeBusy = runtimePlan.busy || remoteBusy,
    )
}

internal fun resolveTraversalParallelism(
    endpointKind: TraversalEndpointKind,
    remoteRecommendedParallelism: Int?,
    runtimeRecommendedParallelism: Int,
    runtimeBusy: Boolean,
): TraversalParallelismConfig {
    val endpointMax = endpointKind.maxParallelism()
    val endpointInitial = endpointKind.initialParallelism()
    val remoteInitial = remoteRecommendedParallelism
        ?.coerceIn(1, endpointMax)
        ?: endpointInitial
    val maxParallelism = resolveTraversalRuntimeMaxParallelism(
        endpointKind = endpointKind,
        remoteRecommendedParallelism = remoteRecommendedParallelism,
        runtimeRecommendedParallelism = runtimeRecommendedParallelism,
        runtimeBusy = runtimeBusy,
    )
    val initialParallelism = minOf(endpointInitial, remoteInitial, maxParallelism).coerceAtLeast(1)
    return TraversalParallelismConfig(
        initialParallelism = initialParallelism,
        maxParallelism = maxParallelism,
        queueCapacity = maxOf(TRAVERSAL_MIN_QUEUE_CAPACITY, maxParallelism * TRAVERSAL_QUEUE_CAPACITY_FACTOR),
        hardMaxParallelism = endpointMax,
    )
}

internal fun resolveTraversalRuntimeMaxParallelism(
    endpointKind: TraversalEndpointKind,
    remoteRecommendedParallelism: Int? = null,
    remoteBusy: Boolean = false,
): Int {
    val runtimePlan = currentTraversalRuntimePlan(endpointKind)
    return resolveTraversalRuntimeMaxParallelism(
        endpointKind = endpointKind,
        remoteRecommendedParallelism = remoteRecommendedParallelism,
        runtimeRecommendedParallelism = runtimePlan.recommendedParallelRequests,
        runtimeBusy = runtimePlan.busy || remoteBusy,
    )
}

internal fun resolveTraversalRuntimeMaxParallelism(
    endpointKind: TraversalEndpointKind,
    remoteRecommendedParallelism: Int?,
    runtimeRecommendedParallelism: Int,
    runtimeBusy: Boolean,
): Int {
    val endpointMax = endpointKind.maxParallelism()
    val runtimeBound = runtimeRecommendedParallelism.coerceIn(1, endpointMax)
    val remoteBound = remoteRecommendedParallelism
        ?.coerceIn(1, endpointMax)
        ?: endpointMax
    val busyBound = if (runtimeBusy) TRAVERSAL_BUSY_MAX_PARALLELISM else endpointMax
    return minOf(endpointMax, runtimeBound, remoteBound, busyBound).coerceAtLeast(1)
}

internal suspend fun collectDirectoryEntriesParallel(
    root: FileSimpleInfo,
    config: TraversalParallelismConfig,
    pathSeparator: String,
    ensureRunning: suspend () -> Unit = {},
    onCancel: suspend () -> Unit = {},
    onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
    onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
    dynamicMaxParallelismProvider: (() -> Int)? = null,
    listChildren: suspend (FileSimpleInfo) -> Result<List<FileSimpleInfo>>,
): List<FileSimpleInfo> {
    if (!root.isDirectory) return emptyList()
    val safeConfig = config.normalized()
    val normalizedSeparator = pathSeparator.ifBlank { "/" }
    val rootKey = normalizeTraversalPath(root.path, normalizedSeparator)

    return coroutineScope {
        val workQueue = Channel<FileSimpleInfo>(safeConfig.queueCapacity)
        val resultQueue = Channel<TraversalWorkerResult>(safeConfig.queueCapacity)
        val parallelismController = TraversalParallelismController(
            config = safeConfig,
            dynamicMaxParallelismProvider = dynamicMaxParallelismProvider ?: { safeConfig.maxParallelism },
        )
        val workers = List(safeConfig.hardMaxParallelism) {
            launch(Dispatchers.Default) {
                for (directory in workQueue) {
                    val startMillis = Clock.System.now().toEpochMilliseconds()
                    val entries = runCatching {
                        ensureRunning()
                        listChildren(directory).getOrElse { failure -> throw failure }
                    }
                    val durationMillis = Clock.System.now().toEpochMilliseconds() - startMillis
                    resultQueue.send(TraversalWorkerResult(entries, durationMillis))
                }
            }
        }

        val pendingDirectories = ArrayDeque<FileSimpleInfo>()
        val visitedDirectories = mutableSetOf(rootKey)
        val emittedEntries = mutableSetOf(rootKey)
        val collectedEntries = mutableListOf<FileSimpleInfo>()
        var activeRequests = 0
        var scannedDirectories = 0

        try {
            pendingDirectories.add(root)
            while (pendingDirectories.isNotEmpty() || activeRequests > 0) {
                currentCoroutineContext().ensureActive()
                ensureRunning()

                while (pendingDirectories.isNotEmpty() && parallelismController.canDispatch(activeRequests)) {
                    workQueue.send(pendingDirectories.removeFirst())
                    activeRequests++
                }

                if (activeRequests == 0) continue

                val workerResult = receiveWorkerResult(
                    resultQueue = resultQueue,
                    ensureRunning = ensureRunning,
                )
                activeRequests--
                parallelismController.recordResult(
                    durationMillis = workerResult.durationMillis,
                    success = workerResult.entries.isSuccess,
                )
                val listedEntries = workerResult.entries.getOrElse { failure -> throw failure }
                scannedDirectories++
                val uniqueEntries = listedEntries.filter { entry ->
                    emittedEntries.add(normalizeTraversalPath(entry.path, normalizedSeparator))
                }
                if (uniqueEntries.isNotEmpty()) {
                    collectedEntries += uniqueEntries
                    onEntriesDiscovered(uniqueEntries)
                }
                onScanProgress(
                    TraversalScanProgress(
                        discoveredEntries = collectedEntries.size,
                        currentParallelism = parallelismController.currentParallelism,
                        maxParallelism = parallelismController.currentMaxParallelism,
                        activeRequests = activeRequests,
                        scannedDirectories = scannedDirectories,
                    )
                )
                if (uniqueEntries.isEmpty()) continue

                uniqueEntries
                    .asSequence()
                    .filter { entry -> entry.isDirectory }
                    .forEach { entry ->
                        val key = normalizeTraversalPath(entry.path, normalizedSeparator)
                        if (visitedDirectories.add(key)) {
                            pendingDirectories.add(entry)
                        }
                    }
            }
            workQueue.close()
            workers.joinAll()
            collectedEntries.toList()
        } catch (failure: Throwable) {
            runCatching { onCancel() }
            workQueue.close(failure)
            resultQueue.close(failure)
            workers.forEach { worker -> worker.cancelAndJoin() }
            throw failure
        } finally {
            workQueue.close()
            resultQueue.close()
        }
    }
}

private suspend fun receiveWorkerResult(
    resultQueue: Channel<TraversalWorkerResult>,
    ensureRunning: suspend () -> Unit,
): TraversalWorkerResult {
    while (true) {
        currentCoroutineContext().ensureActive()
        ensureRunning()
        withTimeoutOrNull(TRAVERSAL_CANCEL_POLL_INTERVAL_MS) {
            resultQueue.receive()
        }?.let { result -> return result }
    }
}

private class TraversalParallelismController(
    config: TraversalParallelismConfig,
    private val dynamicMaxParallelismProvider: () -> Int,
) {
    var currentParallelism: Int = config.initialParallelism
        private set

    var currentMaxParallelism: Int = config.maxParallelism
        private set

    private val hardMaxParallelism = config.hardMaxParallelism
    private var fastSuccesses = 0

    fun canDispatch(activeRequests: Int): Boolean {
        refreshMaxParallelism()
        return activeRequests < currentParallelism
    }

    fun recordResult(durationMillis: Long, success: Boolean) {
        val maxParallelism = refreshMaxParallelism()
        if (!success) {
            fastSuccesses = 0
            currentParallelism = maxOf(1, currentParallelism / 2)
            return
        }

        when {
            durationMillis <= TRAVERSAL_FAST_LISTING_MILLIS -> {
                fastSuccesses++
                if (fastSuccesses >= currentParallelism && currentParallelism < maxParallelism) {
                    currentParallelism++
                    fastSuccesses = 0
                }
            }

            durationMillis >= TRAVERSAL_SLOW_LISTING_MILLIS -> {
                fastSuccesses = 0
                currentParallelism = maxOf(1, currentParallelism - 1)
            }

            else -> fastSuccesses = 0
        }
    }

    private fun refreshMaxParallelism(): Int {
        currentMaxParallelism = dynamicMaxParallelismProvider()
            .coerceIn(1, hardMaxParallelism)
        currentParallelism = currentParallelism.coerceIn(1, currentMaxParallelism)
        return currentMaxParallelism
    }
}

private fun currentTraversalRuntimePlan(endpointKind: TraversalEndpointKind) = HttpTransferRuntimeTuning.plan(
    maxChunkBytes = DEVICE_DIRECT_MAX_LENGTH,
    maxParallelRequests = endpointKind.maxParallelism(),
)

private fun TraversalEndpointKind.initialParallelism(): Int {
    return when (this) {
        TraversalEndpointKind.Local -> LOCAL_TRAVERSAL_INITIAL_PARALLELISM
        TraversalEndpointKind.Device -> DEVICE_TRAVERSAL_INITIAL_PARALLELISM
        TraversalEndpointKind.Share,
        TraversalEndpointKind.Network -> REMOTE_TRAVERSAL_INITIAL_PARALLELISM
    }
}

private fun TraversalEndpointKind.maxParallelism(): Int {
    return when (this) {
        TraversalEndpointKind.Local -> LOCAL_TRAVERSAL_MAX_PARALLELISM
        TraversalEndpointKind.Device -> DEVICE_TRAVERSAL_MAX_PARALLELISM
        TraversalEndpointKind.Share -> SHARE_TRAVERSAL_MAX_PARALLELISM
        TraversalEndpointKind.Network -> NETWORK_TRAVERSAL_MAX_PARALLELISM
    }
}

private fun normalizeTraversalPath(path: String, separator: String): String {
    val normalizedSeparator = separator.ifBlank { "/" }
    var normalized = path.trim()
    if (normalizedSeparator == "/") {
        normalized = normalized.replace('\\', '/')
    } else {
        normalized = normalized.replace("/", normalizedSeparator)
    }
    while (normalized.length > normalizedSeparator.length && normalized.endsWith(normalizedSeparator)) {
        normalized = normalized.dropLast(normalizedSeparator.length)
    }
    return normalized.ifBlank { normalizedSeparator }
}
