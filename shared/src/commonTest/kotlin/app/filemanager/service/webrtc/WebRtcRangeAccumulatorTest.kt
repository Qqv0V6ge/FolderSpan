package app.filemanager.service.webrtc

import app.filemanager.service.webrtc.transfer.ReceivedByteRangeTracker
import kotlin.test.Test
import kotlin.test.assertEquals

class WebRtcRangeAccumulatorTest {
    @Test
    fun addsOutOfOrderRangesWithoutDoubleCounting() {
        val tracker = ReceivedByteRangeTracker()

        assertEquals(32L, tracker.add(offset = 32L, size = 32L))
        assertEquals(32L, tracker.totalBytes)
        assertEquals(32L, tracker.add(offset = 0L, size = 32L))
        assertEquals(64L, tracker.totalBytes)
        assertEquals(0L, tracker.add(offset = 16L, size = 16L))
        assertEquals(64L, tracker.totalBytes)
        assertEquals(16L, tracker.add(offset = 64L, size = 16L))
        assertEquals(80L, tracker.totalBytes)
    }

    @Test
    fun clampsPendingRangesAfterMetaArrives() {
        val tracker = ReceivedByteRangeTracker()

        assertEquals(48L, tracker.add(offset = 80L, size = 48L))
        tracker.clampTo(100L)

        assertEquals(20L, tracker.totalBytes)
        assertEquals(0L, tracker.add(offset = 100L, size = 16L))
        assertEquals(0L, tracker.add(offset = 96L, size = 8L))
        assertEquals(20L, tracker.totalBytes)
    }
}
