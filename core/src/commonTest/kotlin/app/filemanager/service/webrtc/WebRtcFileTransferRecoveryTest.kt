package app.filemanager.service.webrtc

import app.filemanager.service.webrtc.transfer.*
import kotlin.test.Test
import kotlin.test.assertEquals

class WebRtcFileTransferRecoveryTest {
    @Test
    fun normalizeMissingRangesMergesAndClamps() {
        val normalized = normalizeWebRtcFileStreamMissingRanges(
            ranges = listOf(
                WebRtcFileStreamMissingRange(startOffset = -10L, endOffsetExclusive = 8L),
                WebRtcFileStreamMissingRange(startOffset = 8L, endOffsetExclusive = 12L),
                WebRtcFileStreamMissingRange(startOffset = 20L, endOffsetExclusive = 40L),
                WebRtcFileStreamMissingRange(startOffset = 30L, endOffsetExclusive = 80L),
            ),
            totalBytes = 48L,
        )

        assertEquals(
            listOf(
                WebRtcFileStreamMissingRange(startOffset = 0L, endOffsetExclusive = 12L),
                WebRtcFileStreamMissingRange(startOffset = 20L, endOffsetExclusive = 48L),
            ),
            normalized,
        )
    }

    @Test
    fun splitMissingRangesHonorsPayloadLimit() {
        val segments = splitWebRtcFileStreamMissingRanges(
            ranges = listOf(
                WebRtcFileStreamMissingRange(startOffset = 0L, endOffsetExclusive = 25L),
            ),
            maxPayloadBytes = 10,
        )

        assertEquals(
            listOf(
                WebRtcFileStreamMissingRange(startOffset = 0L, endOffsetExclusive = 10L),
                WebRtcFileStreamMissingRange(startOffset = 10L, endOffsetExclusive = 20L),
                WebRtcFileStreamMissingRange(startOffset = 20L, endOffsetExclusive = 25L),
            ),
            segments,
        )
    }

    @Test
    fun confirmedChunkCountOnlyCountsFullyCoveredChunks() {
        val confirmed = calculateWebRtcConfirmedChunkCount(
            totalBytes = 40L,
            chunkSize = 10,
            missingRanges = listOf(
                WebRtcFileStreamMissingRange(startOffset = 5L, endOffsetExclusive = 10L),
                WebRtcFileStreamMissingRange(startOffset = 25L, endOffsetExclusive = 28L),
            ),
        )

        assertEquals(2, confirmed)
    }

    @Test
    fun trackerConfirmedChunkCountUsesMissingRanges() {
        val tracker = ReceivedByteRangeTracker()
        tracker.add(offset = 0L, size = 10L)
        tracker.add(offset = 20L, size = 10L)
        tracker.add(offset = 30L, size = 10L)

        assertEquals(3, tracker.confirmedChunkCount(totalBytes = 40L, chunkSize = 10))
    }
}
