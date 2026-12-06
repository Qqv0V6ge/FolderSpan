package com.folderspan.service.http.server.linkshare

import kotlin.test.Test
import kotlin.test.assertEquals

class LinkShareHttpRangeTest {
    @Test
    fun suffixIsRelativeToFileEndAndClampedToFileSize() {
        assertEquals(LinkShareFileRange(206, 6, 4, "bytes 6-9/10"), resolveLinkShareFileRange("bytes=-4", 10))
        assertEquals(LinkShareFileRange(206, 0, 10, "bytes 0-9/10"), resolveLinkShareFileRange("bytes=-20", 10))
        assertEquals(
            LinkShareFileRange(206, 4_999_995_904, 4096, "bytes 4999995904-4999999999/5000000000"),
            resolveLinkShareFileRange("bytes=-4096", 5_000_000_000),
        )
    }

    @Test
    fun inBoundsStartClampsTheEndWhetherItIsOmittedOrTooLarge() {
        val expected = LinkShareFileRange(206, 6, 4, "bytes 6-9/10")
        for (header in listOf("bytes=6-", "bytes=6-9", "bytes=6-10", "bytes=6-999999999999999999999")) {
            assertEquals(expected, resolveLinkShareFileRange(header, 10), header)
        }
        assertEquals(LinkShareFileRange(206, 2, 3, "bytes 2-4/10"), resolveLinkShareFileRange("ByTeS= 2-4", 10))
    }

    @Test
    fun unsatisfiableRangesDoNotFallBackToTheWholeFile() {
        val expected = LinkShareFileRange(416, 0, 0, "bytes */10")
        for (header in listOf("bytes=10-", "bytes=11-20", "bytes=999999999999999999999-", "bytes=-0")) {
            assertEquals(expected, resolveLinkShareFileRange(header, 10), header)
        }
        assertEquals(LinkShareFileRange(416, 0, 0, "bytes */0"), resolveLinkShareFileRange("bytes=0-", 0))
    }

    @Test
    fun malformedUnsupportedOrUnknownLengthRequestsRetainTheFullResponse() {
        for (header in listOf(null, "items=0-1", "bytes=8-3", "bytes=-", "bytes=6-a", "bytes=-4,-1")) {
            assertEquals(LinkShareFileRange(200, 0, 10), resolveLinkShareFileRange(header, 10), header)
        }
        assertEquals(LinkShareFileRange(200, 0, null), resolveLinkShareFileRange("bytes=10-", -1))
        assertEquals(LinkShareFileRange(200, 0, 0), resolveLinkShareFileRange("bytes=-4", 0))
    }
}
