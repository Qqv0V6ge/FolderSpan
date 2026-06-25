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

internal val DEVICE_COPY_CHUNK_BYTES = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH
internal const val DEVICE_COPY_MIN_CHUNK_BYTES = 64 * 1024
internal const val DEVICE_COPY_CHUNK_ALIGNMENT_BYTES = 1024 * 1024
internal val DEVICE_COPY_MAX_CHUNK_BYTES = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH
internal const val DEVICE_COPY_DOWNLOAD_READ_BYTES_MAX = 4 * 1024 * 1024
internal val DEVICE_COPY_STREAM_CHUNK_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_TARGET_RANGE_BYTES
internal const val DEVICE_COPY_MAX_CONCURRENT_REQUESTS = HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS
internal const val DEVICE_COPY_STREAM_MAX_CONCURRENT_REQUESTS = HttpRouteClientManager.DEVICE_DIRECT_STREAM_PARALLEL_REQUESTS
internal const val DEVICE_COPY_MAX_IN_FLIGHT_BYTES = HttpRouteClientManager.DEVICE_DIRECT_MAX_IN_FLIGHT_BYTES
internal const val DEVICE_COPY_PROGRESS_BYTES = 1024 * 1024

internal fun archiveRelativePath(path: String): String = path.trimStart('/', '\\')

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

internal fun launchPathCopyControlMonitor(block: suspend CoroutineScope.() -> Unit): Job {
    return CoroutineScope(SupervisorJob() + Dispatchers.Main).launch(block = block)
}

internal fun Throwable?.isMissingSourceFileFailure(): Boolean {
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

