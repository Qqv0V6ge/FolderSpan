package app.filemanager.service.webrtc.transfer

internal class ReceivedByteRangeTracker {
    private data class ByteRange(
        var start: Long,
        var endExclusive: Long
    )

    private val ranges = mutableListOf<ByteRange>()
    private var limitBytes: Long? = null

    var totalBytes: Long = 0L
        private set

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
        while (removeIndex < ranges.size && ranges[removeIndex].start <= end) {
            val range = ranges[removeIndex]
            start = minOf(start, range.start)
            end = maxOf(end, range.endExclusive)
            totalBytes -= range.endExclusive - range.start
            removeIndex += 1
        }
        if (removeIndex > insertIndex) {
            ranges.subList(insertIndex, removeIndex).clear()
        }
        ranges.add(insertIndex, ByteRange(start = start, endExclusive = end))
        totalBytes += end - start
        return (totalBytes - previousTotal).coerceAtLeast(0L)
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
