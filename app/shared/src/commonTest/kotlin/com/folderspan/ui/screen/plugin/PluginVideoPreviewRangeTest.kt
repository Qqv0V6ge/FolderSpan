package com.folderspan.ui.screen.plugin

import kotlin.test.Test
import kotlin.test.assertEquals

class PluginVideoPreviewRangeTest {
    @Test
    fun fullAndSingleByteRanges() {
        assertEquals(VideoPreviewRange(200, 0L, 0L), planVideoPreviewRange(null, 0L))
        assertEquals(VideoPreviewRange(200, 0L, 20L), planVideoPreviewRange(null, 20L))
        assertEquals(VideoPreviewRange(206, 2L, 4L, "bytes 2-5/20"), planVideoPreviewRange("bytes=2-5", 20L))
        assertEquals(VideoPreviewRange(206, 17L, 3L, "bytes 17-19/20"), planVideoPreviewRange("Bytes=17-", 20L))
        assertEquals(VideoPreviewRange(206, 17L, 3L, "bytes 17-19/20"), planVideoPreviewRange("bytes=-3", 20L))
        assertEquals(VideoPreviewRange(206, 19L, 1L, "bytes 19-19/20"), planVideoPreviewRange("bytes=19-200", 20L))
    }

    @Test
    fun malformedOrUnsatisfiableRangesNeverFallBackToFullRead() {
        for (header in listOf("", "bytes=-", "bytes=-0", "bytes=20-", "bytes=5-4", "bytes=0-2,3-4", "other=1-2")) {
            assertEquals(VideoPreviewRange(416, 0L, 0L, "bytes */20"), planVideoPreviewRange(header, 20L))
        }
        assertEquals(VideoPreviewRange(416, 0L, 0L, "bytes */0"), planVideoPreviewRange("bytes=-1", 0L))
    }

    @Test
    fun longRangesDoNotOverflow() {
        val huge = "92233720368547758080000000000"
        val size = Long.MAX_VALUE
        val end = size - 1L
        val full = VideoPreviewRange(206, 0L, size, "bytes 0-$end/$size")
        assertEquals(full, planVideoPreviewRange("bytes=0-$huge", size))
        assertEquals(full, planVideoPreviewRange("bytes=-$huge", size))
        assertEquals(VideoPreviewRange(206, end, 1L, "bytes $end-$end/$size"), planVideoPreviewRange("bytes=$end-", size))
        assertEquals(VideoPreviewRange(416, 0L, 0L, "bytes */$size"), planVideoPreviewRange("bytes=$huge-", size))
    }
}
