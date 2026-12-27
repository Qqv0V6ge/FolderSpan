package com.folderspan.service.http.server.mp4

import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBody
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBodyWriter
import com.folderspan.service.http.server.linkshare.resolveLinkShareFilePresentation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Mp4PreviewTest {
    private val preview = resolveLinkShareFilePresentation("test.mp4", LinkShareFileDelivery.Preview)
    private val source = sampleMp4()
    private val size = source.size.toLong()
    private fun get(vararg headers: Pair<String, String>) =
        LinkShareHttpRequest.from("GET", "/test.mp4?preview=1", headers.associate { it.first to listOf(it.second) })

    private fun read(start: Long, end: Long): ByteArray {
        require(end - start in 1..524288L)
        return source.copyOfRange(start.toInt(), end.toInt())
    }

    @Test
    fun rangesMatchFullStreamAcrossHeadersAndReorderedChunks() = runTest {
        val response = assertNotNull(get().mp4Preview(preview, size, "original", read = ::read))
        val etag = assertNotNull(response.header("ETag"))
        assertNotEquals("original", etag)
        assertEquals(200, response.statusCode)
        val full = response.collectBytes()
        assertEquals(source.size, full.size)
        assertEquals("moov", full.decodeToString(28, 32))
        val payload = full.size - 2 * 524288 - 32
        assertEquals("mdat", full.decodeToString(payload - 4, payload))
        val boundary = payload + 524288
        assertContentEquals(source.copyOfRange(32, 32 + 524288), full.copyOfRange(payload, boundary))
        assertContentEquals(ByteArray(16) { 3 }, full.copyOfRange(boundary, boundary + 16))
        assertContentEquals(ByteArray(524288) { 2 }, full.copyOfRange(boundary + 16, full.size - 16))
        assertContentEquals(ByteArray(16) { 4 }, full.takeLast(16).toByteArray())
        for (start in listOf(0, 22, payload - 12, payload, boundary - 5, boundary + 6, full.size - 23)) {
            val end = minOf(start + 51, full.size)
            val range = get("Range" to "bytes=$start-${end - 1}", "If-Range" to etag)
            val part = assertNotNull(range.mp4Preview(preview, size, "original", read = ::read))
            assertEquals(206, part.statusCode)
            assertEquals("bytes $start-${end - 1}/$size", part.header("Content-Range"))
            assertContentEquals(full.copyOfRange(start, end), part.collectBytes())
        }
        assertNull(get().mp4Preview(preview, size) { start, end -> full.copyOfRange(start.toInt(), end.toInt()) })
    }

    @Test
    fun skipsDownloadsAndFallsBackOnMalformedOrNonSeekableInput() = runTest {
        val download = resolveLinkShareFilePresentation("test.mp4", LinkShareFileDelivery.Attachment)
        var accesses = 0
        val probe: suspend (Long, Long) -> ByteArray = { _, _ ->
            accesses++
            byteArrayOf()
        }
        assertNull(get().mp4Preview(download, size, read = probe))
        assertNull(get("X-API-Request" to "1").mp4Preview(preview, size, read = probe))
        assertEquals(0, accesses)
        assertNull(get().mp4Preview(preview, size) { _, _ -> error("Not seekable") })
        assertNull(get().mp4Preview(preview, size) { start, end ->
            read(start, end).also { if (start == 24L) it[0] = 127 }
        })
    }

    @Test
    fun closesOnRejectedRangeAndCancelledStream() = runTest {
        var closed = 0
        val invalid = get("Range" to "bytes=$size-")
        val rejected = assertNotNull(invalid.mp4Preview(preview, size, close = { closed++ }, read = ::read))
        assertEquals(416, rejected.statusCode)
        assertEquals(1, closed)
        val suffix = get("Range" to "bytes=-8")
        val stream = assertNotNull(suffix.mp4Preview(preview, size, close = { closed++ }) { start, end ->
            if (start == 32L + 2 * 524288 + 24) throw CancellationException("Reader cancelled")
            read(start, end)
        })
        assertFailsWith<CancellationException> { stream.collectBytes() }
        assertEquals(2, closed)
    }

    private suspend fun LinkShareHttpResponse.collectBytes(): ByteArray {
        val stream = body as LinkShareHttpResponseBody.Stream
        assertNull(stream.hostFileRange)
        val buffer = Buffer()
        stream.writer(object : LinkShareHttpResponseBodyWriter {
            override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
                buffer.write(bytes, offset, length)
            }

            override suspend fun flush() = Unit
        })
        assertTrue(buffer.size == stream.contentLength)
        return buffer.readByteArray()
    }
}
