package com.folderspan.service.http.server.linkshare

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinkShareHttpRangeTest {
    @Test
    fun ifRangeResumesOnlyTheSameVersionAndFallsBackToTheWholeCurrentFile() {
        val current = linkShareStrongFileETag(123, 10, "mtime", "ctime")
        val previous = linkShareStrongFileETag(123, 10, "mtime", "earlier ctime")
        val full = downloadRequest().resolveLinkShareFileRange(10, current)
        assertEquals(200, full.statusCode)
        assertEquals(listOf(LinkShareHttpHeader("ETag", current)), full.headers)
        val resumed = downloadRequest("Range" to "bytes=6-", "If-Range" to current).resolveLinkShareFileRange(10, current)
        assertEquals(LinkShareFileRange(206, 6, 4, "bytes 6-9/10", current), resumed)
        for (validator in listOf(previous, "W/$current", "Wed, 21 Oct 2015 07:28:00 GMT")) {
            assertEquals(
                full,
                downloadRequest("Range" to "bytes=6-", "If-Range" to validator).resolveLinkShareFileRange(10, current),
            )
        }
        assertEquals(
            LinkShareFileRange(200, 0, 10),
            downloadRequest("Range" to "bytes=6-", "If-Range" to current).resolveLinkShareFileRange(10),
        )
    }

    @Test
    fun ifMatchRejectsAnOldVersionBeforeEvaluatingRange() {
        val etag = "\"current\""
        for (condition in listOf(etag, "\"other\", $etag", "*")) {
            val result = downloadRequest("Range" to "bytes=6-", "If-Match" to condition).resolveLinkShareFileRange(10, etag)
            assertEquals(LinkShareFileRange(206, 6, 4, "bytes 6-9/10", etag), result)
        }
        for (condition in listOf("\"other\"", "W/$etag")) {
            val result = downloadRequest("Range" to "bytes=10-", "If-Match" to condition).resolveLinkShareFileRange(10, etag)
            assertEquals(412, result.statusCode)
            assertEquals(0L, result.contentLength)
            assertNull(result.headers.find { it.name == "Content-Range" })
        }
        val unsatisfiable = downloadRequest("Range" to "bytes=10-", "If-Match" to etag).resolveLinkShareFileRange(10, etag)
        assertEquals(LinkShareFileRange(416, 0, 0, "bytes */10", etag), unsatisfiable)
        assertEquals(412, downloadRequest("If-Match" to etag).resolveLinkShareFileRange(10).statusCode)
    }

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

    private fun downloadRequest(vararg headers: Pair<String, String>) =
        LinkShareHttpRequest.from("GET", "/", headers.associate { (key, value) -> key to listOf(value) })
}
