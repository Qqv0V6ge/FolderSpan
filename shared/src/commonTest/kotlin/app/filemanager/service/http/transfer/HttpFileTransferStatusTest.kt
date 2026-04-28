package app.filemanager.service.http.transfer

import app.filemanager.service.http.client.HttpRouteClientManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpFileTransferStatusTest {
    @Test
    fun encodeAndParseRoundTripTransferStatus() {
        val status = HttpFileTransferStatus(
            recommendedChunkBytes = 512 * 1024,
            recommendedParallelRequests = 6,
            maxChunkBytes = HttpRouteClientManager.MAX_LENGTH,
            maxParallelRequests = 16,
            activeRequests = 8,
            busy = true,
            retryAfterMillis = 150L,
            sampledAtMillis = 1234L,
        )

        val headers = HttpFileTransferStatusHeaders.encode(status)
        val parsed = HttpFileTransferStatusHeaders.parse(headers::get)

        assertNotNull(parsed)
        assertEquals(512 * 1024, parsed.recommendedChunkBytes)
        assertEquals(6, parsed.recommendedParallelRequests)
        assertEquals(8, parsed.activeRequests)
        assertTrue(parsed.busy)
        assertEquals(150L, parsed.retryAfterMillis)
        assertEquals(1234L, parsed.sampledAtMillis)
    }

    @Test
    fun parseReturnsNullWhenVersionHeaderMissing() {
        val parsed = HttpFileTransferStatusHeaders.parse { null }

        assertNull(parsed)
    }

    @Test
    fun parseUsesAggressiveDefaultsWhenOptionalHeadersAreMissing() {
        val headers = mapOf(
            HttpFileTransferStatusHeaders.VERSION to "1",
        )

        val parsed = HttpFileTransferStatusHeaders.parse(headers::get)

        assertNotNull(parsed)
        assertEquals(HttpRouteClientManager.MAX_LENGTH, parsed.recommendedChunkBytes)
        assertEquals(HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS, parsed.recommendedParallelRequests)
    }

    @Test
    fun parseClampsUnsafeHeaderValuesToSafeDefaults() {
        val headers = mapOf(
            HttpFileTransferStatusHeaders.VERSION to "1",
            HttpFileTransferStatusHeaders.RECOMMENDED_CHUNK_BYTES to "1",
            HttpFileTransferStatusHeaders.RECOMMENDED_PARALLEL_REQUESTS to "-10",
            HttpFileTransferStatusHeaders.MAX_CHUNK_BYTES to (HttpRouteClientManager.MAX_LENGTH * 4).toString(),
            HttpFileTransferStatusHeaders.MAX_PARALLEL_REQUESTS to "999",
            HttpFileTransferStatusHeaders.ACTIVE_REQUESTS to "-1",
            HttpFileTransferStatusHeaders.BUSY to "not-a-boolean",
            HttpFileTransferStatusHeaders.RETRY_AFTER_MILLIS to "999999",
            HttpFileTransferStatusHeaders.SAMPLED_AT_MILLIS to "-50",
        )

        val parsed = HttpFileTransferStatusHeaders.parse(headers::get)

        assertNotNull(parsed)
        assertEquals(64 * 1024, parsed.recommendedChunkBytes)
        assertEquals(1, parsed.recommendedParallelRequests)
        assertEquals(HttpRouteClientManager.MAX_LENGTH, parsed.maxChunkBytes)
        assertEquals(HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS, parsed.maxParallelRequests)
        assertEquals(0, parsed.activeRequests)
        assertFalse(parsed.busy)
        assertEquals(5_000L, parsed.retryAfterMillis)
        assertEquals(0L, parsed.sampledAtMillis)
    }
}
