package app.filemanager.service.webrtc

import app.filemanager.service.file.calculateDeviceTransportChunkCount
import kotlin.math.min
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

data class WebRtcFileTransferProgress(
    val transferredBytes: Long,
    val totalBytes: Long,
    val completedChunks: Int,
    val totalChunks: Int,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class WebRtcFileStreamMissingRange(
    @ProtoNumber(1) val startOffset: Long,
    @ProtoNumber(2) val endOffsetExclusive: Long,
)

internal fun buildWebRtcFileStreamMissingRanges(
    missingRanges: List<Pair<Long, Long>>,
    totalBytes: Long,
): List<WebRtcFileStreamMissingRange> {
    return normalizeWebRtcFileStreamMissingRanges(
        ranges = missingRanges.map { (start, end) ->
            WebRtcFileStreamMissingRange(startOffset = start, endOffsetExclusive = end)
        },
        totalBytes = totalBytes,
    )
}

internal fun normalizeWebRtcFileStreamMissingRanges(
    ranges: List<WebRtcFileStreamMissingRange>,
    totalBytes: Long,
): List<WebRtcFileStreamMissingRange> {
    if (ranges.isEmpty() || totalBytes <= 0L) return emptyList()

    val safeTotalBytes = totalBytes.coerceAtLeast(0L)
    val normalized = ranges.mapNotNull { range ->
        val start = range.startOffset.coerceAtLeast(0L)
        val end = range.endOffsetExclusive.coerceAtMost(safeTotalBytes)
        if (end <= start) {
            null
        } else {
            WebRtcFileStreamMissingRange(startOffset = start, endOffsetExclusive = end)
        }
    }.sortedBy { it.startOffset }

    if (normalized.isEmpty()) return emptyList()

    val merged = mutableListOf<WebRtcFileStreamMissingRange>()
    normalized.forEach { range ->
        val last = merged.lastOrNull()
        if (last == null || range.startOffset > last.endOffsetExclusive) {
            merged += range
        } else {
            merged[merged.lastIndex] = last.copy(
                endOffsetExclusive = maxOf(last.endOffsetExclusive, range.endOffsetExclusive)
            )
        }
    }
    return merged
}

internal fun splitWebRtcFileStreamMissingRanges(
    ranges: List<WebRtcFileStreamMissingRange>,
    maxPayloadBytes: Int,
): List<WebRtcFileStreamMissingRange> {
    if (ranges.isEmpty()) return emptyList()
    val safeMaxPayloadBytes = maxPayloadBytes.coerceAtLeast(1).toLong()
    val result = mutableListOf<WebRtcFileStreamMissingRange>()
    ranges.forEach { range ->
        var start = range.startOffset
        while (start < range.endOffsetExclusive) {
            val end = min(start + safeMaxPayloadBytes, range.endOffsetExclusive)
            result += WebRtcFileStreamMissingRange(
                startOffset = start,
                endOffsetExclusive = end,
            )
            start = end
        }
    }
    return result
}

internal fun calculateWebRtcConfirmedChunkCount(
    totalBytes: Long,
    chunkSize: Int,
    missingRanges: List<WebRtcFileStreamMissingRange>,
): Int {
    if (totalBytes <= 0L) return 1
    if (chunkSize <= 0) return 0

    val totalChunks = calculateDeviceTransportChunkCount(totalBytes, chunkSize)
    if (missingRanges.isEmpty()) return totalChunks

    var missingIndex = 0
    var confirmedChunks = 0
    repeat(totalChunks) { chunkIndex ->
        val start = chunkIndex.toLong() * chunkSize.toLong()
        val end = min(start + chunkSize.toLong(), totalBytes)

        while (missingIndex < missingRanges.size &&
            missingRanges[missingIndex].endOffsetExclusive <= start
        ) {
            missingIndex += 1
        }

        val overlapsMissingRange =
            missingIndex < missingRanges.size &&
                missingRanges[missingIndex].startOffset < end &&
                missingRanges[missingIndex].endOffsetExclusive > start

        if (!overlapsMissingRange) {
            confirmedChunks += 1
        }
    }
    return confirmedChunks
}

internal fun ReceivedByteRangeTracker.confirmedChunkCount(
    totalBytes: Long,
    chunkSize: Int,
): Int {
    return calculateWebRtcConfirmedChunkCount(
        totalBytes = totalBytes,
        chunkSize = chunkSize,
        missingRanges = buildWebRtcFileStreamMissingRanges(
            missingRanges = missingRanges(totalBytes),
            totalBytes = totalBytes,
        ),
    )
}
