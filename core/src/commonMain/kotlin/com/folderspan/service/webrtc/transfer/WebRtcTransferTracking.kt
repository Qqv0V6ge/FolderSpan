package com.folderspan.service.webrtc.transfer

import com.folderspan.security.NetworkSecurityDefaults
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object WebRtcReceiveStatePolicy {
    val MAX_TRANSFERS_PER_PEER: Int = NetworkSecurityDefaults.networkWork.maxPendingActions
    val MAX_RANGES_PER_TRANSFER: Int = NetworkSecurityDefaults.networkWork.maxQueueFrames
    val MAX_PRE_METADATA_TRACKED_BYTES_PER_TRANSFER: Long =
        NetworkSecurityDefaults.networkWork.maxResponseBytes
    val PRE_METADATA_DEADLINE_MS: Long = minOf(
        NetworkSecurityDefaults.networkWork.handshakeDeadlineMs,
        NetworkSecurityDefaults.networkWork.totalRequestDeadlineMs,
    )
    val ACTIVE_TRANSFER_DEADLINE_MS: Long = NetworkSecurityDefaults.networkWork.maxDurationMs
    const val MAX_STREAMS_PER_TRANSFER: Int = WEB_RTC_MAX_PARALLEL_STREAMS
    const val MAX_TRANSFER_ID_BYTES: Int = 255

    fun isValidTransferId(transferId: String): Boolean {
        if (
            transferId.isBlank() ||
            transferId.length > MAX_TRANSFER_ID_BYTES
        ) {
            return false
        }
        return transferId.encodeToByteArray().size <= MAX_TRANSFER_ID_BYTES
    }

    fun isValidMetadata(
        transferId: String,
        totalBytes: Long,
        streams: Int?,
        chunkSize: Int?,
    ): Boolean {
        if (
            !isValidTransferId(transferId) ||
            totalBytes !in 0L..NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES
        ) {
            return false
        }
        if (streams != null && streams !in 1..MAX_STREAMS_PER_TRANSFER) return false
        if (chunkSize != null && chunkSize !in 1..WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES) return false
        return true
    }
}

internal sealed interface WebRtcReceiveStateRecheckResult<out T, out P> {
    data class Active<T>(val state: T) : WebRtcReceiveStateRecheckResult<T, Nothing>
    data class Pending<P>(val result: P) : WebRtcReceiveStateRecheckResult<Nothing, P>
}

internal suspend fun <T, P> withWebRtcReceiveStateRecheck(
    mutex: Mutex,
    activeState: () -> T?,
    onPending: () -> P,
): WebRtcReceiveStateRecheckResult<T, P> {
    return mutex.withLock {
        activeState()?.let { state ->
            WebRtcReceiveStateRecheckResult.Active(state)
        } ?: WebRtcReceiveStateRecheckResult.Pending(onPending())
    }
}

internal fun isKnownWebRtcPreMetadataTransfer(
    isAdmitted: Boolean,
    hasPendingTarget: Boolean,
    hasInboundStream: Boolean,
): Boolean {
    return isAdmitted || hasPendingTarget || hasInboundStream
}

internal class WebRtcReceiveDeadlineRegistry(
    private val deadlineMs: Long = WebRtcReceiveStatePolicy.PRE_METADATA_DEADLINE_MS,
) {
    private val deadlinesByTransferId = mutableMapOf<String, Long>()

    init {
        require(deadlineMs > 0L)
    }

    val size: Int
        get() = deadlinesByTransferId.size

    fun track(
        transferId: String,
        createdAtMs: Long,
        timeoutMs: Long = deadlineMs,
    ): Boolean {
        require(timeoutMs > 0L)
        if (transferId in deadlinesByTransferId) return false
        deadlinesByTransferId[transferId] = safeDeadline(createdAtMs, timeoutMs)
        return true
    }

    fun remove(transferId: String): Boolean = deadlinesByTransferId.remove(transferId) != null

    fun millisUntilNextExpiry(nowMs: Long): Long? {
        val nextDeadline = deadlinesByTransferId.values.minOrNull() ?: return null
        return (nextDeadline - nowMs).coerceAtLeast(0L)
    }

    fun reclaimExpired(nowMs: Long): List<String> {
        val expiredTransferIds = deadlinesByTransferId
            .filterValues { deadline -> deadline <= nowMs }
            .keys
            .toList()
        expiredTransferIds.forEach(deadlinesByTransferId::remove)
        return expiredTransferIds
    }

    fun clear() {
        deadlinesByTransferId.clear()
    }

    private fun safeDeadline(createdAtMs: Long, timeoutMs: Long): Long {
        if (createdAtMs > Long.MAX_VALUE - timeoutMs) return Long.MAX_VALUE
        return createdAtMs + timeoutMs
    }
}

internal class WebRtcReceiveTransferBudget(
    private val maxTransfers: Int = WebRtcReceiveStatePolicy.MAX_TRANSFERS_PER_PEER,
) {
    private val admittedTransferIds = mutableSetOf<String>()

    init {
        require(maxTransfers > 0)
    }

    val size: Int
        get() = admittedTransferIds.size

    fun isAdmitted(transferId: String): Boolean = transferId in admittedTransferIds

    fun tryAdmit(transferId: String): Boolean {
        if (!WebRtcReceiveStatePolicy.isValidTransferId(transferId)) return false
        if (transferId in admittedTransferIds) return true
        if (admittedTransferIds.size >= maxTransfers) return false
        admittedTransferIds += transferId
        return true
    }

    fun release(transferId: String): Boolean = admittedTransferIds.remove(transferId)

    fun clear() {
        admittedTransferIds.clear()
    }
}

internal class ReceivedByteRangeBudgetExceededException(message: String) :
    IllegalStateException(message)

internal class ReceivedByteRangeTracker(
    private val maxRanges: Int = WebRtcReceiveStatePolicy.MAX_RANGES_PER_TRANSFER,
    private var maxTrackedBytes: Long? = null,
) {
    private data class ByteRange(
        var start: Long,
        var endExclusive: Long
    )

    private val ranges = mutableListOf<ByteRange>()
    private var limitBytes: Long? = null

    init {
        require(maxRanges > 0)
        require(maxTrackedBytes == null || maxTrackedBytes!! >= 0L)
    }

    var totalBytes: Long = 0L
        private set

    val rangeCount: Int
        get() = ranges.size

    fun add(offset: Long, size: Int): Long = add(offset, size.toLong())

    fun add(offset: Long, size: Long): Long {
        if (size <= 0L) return 0L
        var start = offset.coerceAtLeast(0L)
        var end = safeAdd(start, size)
        val limit = limitBytes
        if (limit != null) {
            if (start >= limit) return 0L
            end = minOf(end, limit)
        }
        if (end <= start) return 0L

        val previousTotal = totalBytes
        var insertIndex = 0
        while (insertIndex < ranges.size && ranges[insertIndex].endExclusive < start) {
            insertIndex += 1
        }
        var removeIndex = insertIndex
        var removedBytes = 0L
        while (removeIndex < ranges.size && ranges[removeIndex].start <= end) {
            val range = ranges[removeIndex]
            start = minOf(start, range.start)
            end = maxOf(end, range.endExclusive)
            removedBytes += range.endExclusive - range.start
            removeIndex += 1
        }
        val projectedRangeCount = ranges.size - (removeIndex - insertIndex) + 1
        if (projectedRangeCount > maxRanges) {
            throw ReceivedByteRangeBudgetExceededException(
                "接收分段数量超过安全上限: $projectedRangeCount/$maxRanges"
            )
        }
        val retainedBytes = (totalBytes - removedBytes).coerceAtLeast(0L)
        val mergedBytes = end - start
        val projectedTotal = if (mergedBytes > Long.MAX_VALUE - retainedBytes) {
            Long.MAX_VALUE
        } else {
            retainedBytes + mergedBytes
        }
        val trackedBytesLimit = maxTrackedBytes
        if (trackedBytesLimit != null && projectedTotal > trackedBytesLimit) {
            throw ReceivedByteRangeBudgetExceededException(
                "元信息前接收字节跨度超过安全上限: $projectedTotal/$trackedBytesLimit"
            )
        }
        if (removeIndex > insertIndex) {
            ranges.subList(insertIndex, removeIndex).clear()
        }
        ranges.add(insertIndex, ByteRange(start = start, endExclusive = end))
        totalBytes = projectedTotal
        return (totalBytes - previousTotal).coerceAtLeast(0L)
    }

    fun removeTrackedBytesLimit() {
        maxTrackedBytes = null
    }

    fun clampTo(totalBytes: Long) {
        val safeLimit = totalBytes.coerceAtLeast(0L)
        limitBytes = safeLimit
        if (ranges.isEmpty()) {
            this.totalBytes = 0L
            return
        }

        var mergedTotal = 0L
        val iterator = ranges.listIterator()
        while (iterator.hasNext()) {
            val range = iterator.next()
            when {
                range.start >= safeLimit -> iterator.remove()
                range.endExclusive > safeLimit -> {
                    range.endExclusive = safeLimit
                    mergedTotal += range.endExclusive - range.start
                }
                else -> mergedTotal += range.endExclusive - range.start
            }
        }
        this.totalBytes = mergedTotal.coerceAtLeast(0L)
    }

    fun missingRanges(totalBytes: Long): List<Pair<Long, Long>> {
        val safeTotal = totalBytes.coerceAtLeast(0L)
        if (safeTotal == 0L) return emptyList()
        if (ranges.isEmpty()) return listOf(0L to safeTotal)

        val missing = mutableListOf<Pair<Long, Long>>()
        var cursor = 0L
        ranges.forEach { range ->
            val start = range.start.coerceAtLeast(0L)
            val end = range.endExclusive.coerceAtMost(safeTotal)
            if (cursor < start) {
                missing += cursor to start
            }
            cursor = maxOf(cursor, end)
        }
        if (cursor < safeTotal) {
            missing += cursor to safeTotal
        }
        return missing
    }

    private fun safeAdd(start: Long, size: Long): Long {
        val end = start + size
        return if (end < start) Long.MAX_VALUE else end
    }
}

internal data class SpeedSnapshot(
    val instantBytesPerSec: Long,
    val averageBytesPerSec: Long,
    val elapsedMs: Long
)

internal class TransferIdleTimeoutTracker(
    timeoutMs: Long,
    initialProgress: Long = 0L,
) {
    private val timeoutWindowMs = timeoutMs.coerceAtLeast(1L)
    private var remainingMs: Long = timeoutWindowMs
    private var lastProgress: Long = initialProgress.coerceAtLeast(0L)

    fun onSlice(
        progress: Long,
        elapsedMs: Long,
        paused: Boolean,
    ): Boolean {
        val safeProgress = progress.coerceAtLeast(0L)
        if (safeProgress > lastProgress) {
            lastProgress = safeProgress
            remainingMs = timeoutWindowMs
            return true
        }
        if (!paused) {
            remainingMs -= elapsedMs.coerceAtLeast(0L)
        }
        return remainingMs > 0L
    }

    fun reset(progress: Long = lastProgress) {
        lastProgress = progress.coerceAtLeast(0L)
        remainingMs = timeoutWindowMs
    }

    fun remainingMs(): Long = remainingMs.coerceAtLeast(0L)
}

internal class SpeedTracker(private val nowMs: () -> Long) {
    private var startedAt: Long? = null
    private var baseBytes: Long = 0L
    private var lastBytes: Long = 0L
    private var lastTime: Long = 0L

    fun start(initialBytes: Long = 0L) {
        val now = nowMs()
        val safeInitialBytes = initialBytes.coerceAtLeast(0L)
        startedAt = now
        baseBytes = safeInitialBytes
        lastTime = now
        lastBytes = safeInitialBytes
    }

    fun update(totalBytes: Long): SpeedSnapshot {
        val baseline = startedAt
        if (baseline == null) {
            start(totalBytes)
            return snapshot(totalBytes)
        }
        val now = nowMs()
        val elapsedSinceLast = (now - lastTime).coerceAtLeast(1L)
        val safeTotalBytes = totalBytes.coerceAtLeast(baseBytes)
        val delta = (safeTotalBytes - lastBytes).coerceAtLeast(0L)
        val instant = delta * 1000L / elapsedSinceLast
        lastTime = now
        lastBytes = safeTotalBytes
        return snapshot(safeTotalBytes, now, instant)
    }

    fun snapshot(totalBytes: Long = lastBytes): SpeedSnapshot {
        val safeTotalBytes = totalBytes.coerceAtLeast(baseBytes)
        val baseline = startedAt ?: return SpeedSnapshot(0L, 0L, 0L)
        return snapshot(safeTotalBytes, nowMs(), 0L, baseline)
    }

    private fun snapshot(
        totalBytes: Long,
        now: Long = nowMs(),
        instantBytesPerSec: Long = 0L,
        baseline: Long = startedAt ?: now
    ): SpeedSnapshot {
        val elapsed = (now - baseline).coerceAtLeast(0L)
        val averageBytes = (totalBytes - baseBytes).coerceAtLeast(0L)
        val average = if (elapsed > 0L) {
            averageBytes * 1000L / elapsed
        } else {
            0L
        }
        return SpeedSnapshot(
            instantBytesPerSec = instantBytesPerSec.coerceAtLeast(0L),
            averageBytesPerSec = average.coerceAtLeast(0L),
            elapsedMs = elapsed
        )
    }
}
