package app.filemanager.service.http.transfer

import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.test.runSuspendTest
import kotlin.test.*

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
            HttpFileTransferStatusHeaders.MAX_CHUNK_BYTES to
                (HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH * 4).toString(),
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
        assertEquals(HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH, parsed.maxChunkBytes)
        assertEquals(HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS, parsed.maxParallelRequests)
        assertEquals(0, parsed.activeRequests)
        assertFalse(parsed.busy)
        assertEquals(5_000L, parsed.retryAfterMillis)
        assertEquals(0L, parsed.sampledAtMillis)
    }

    @Test
    fun snapshotRecommendsMaxConcurrencyWhenPressureIsLow() = runSuspendTest {
        HttpFileTransferStatusProvider.resetForTests()
        try {
            repeat(8) {
                HttpFileTransferStatusProvider.requestStarted()
            }

            val status = HttpFileTransferStatusProvider.snapshot(sampledAtMillis = 42L)

            assertFalse(status.busy)
            assertEquals(HttpRouteClientManager.MAX_LENGTH, status.recommendedChunkBytes)
            assertEquals(
                HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS,
                status.recommendedParallelRequests,
            )
            assertEquals(0L, status.retryAfterMillis)
            assertEquals(42L, status.sampledAtMillis)
        } finally {
            HttpFileTransferStatusProvider.resetForTests()
        }
    }

    @Test
    fun snapshotDefaultsToGenericChunkLimitForSharedRoutes() = runSuspendTest {
        HttpFileTransferStatusProvider.resetForTests()
        try {
            val status = HttpFileTransferStatusProvider.snapshot(sampledAtMillis = 42L)

            assertEquals(HttpRouteClientManager.MAX_LENGTH, status.recommendedChunkBytes)
            assertEquals(HttpRouteClientManager.MAX_LENGTH, status.maxChunkBytes)
        } finally {
            HttpFileTransferStatusProvider.resetForTests()
        }
    }

    @Test
    fun snapshotCanAdvertiseDeviceDirectChunkLimit() = runSuspendTest {
        HttpFileTransferStatusProvider.resetForTests()
        try {
            val status = HttpFileTransferStatusProvider.snapshot(
                sampledAtMillis = 42L,
                maxChunkBytes = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
            )

            assertEquals(HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH, status.recommendedChunkBytes)
            assertEquals(HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH, status.maxChunkBytes)
            assertEquals(HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS, status.recommendedParallelRequests)
        } finally {
            HttpFileTransferStatusProvider.resetForTests()
        }
    }

    @Test
    fun snapshotShrinksDeviceDirectRecommendationsWhenHeapIsAlmostFull() = runSuspendTest {
        HttpFileTransferStatusProvider.resetForTests()
        try {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(
                HttpTransferRuntimeMemoryStatus(
                    availableHeapBytes = 2L * 1024L * 1024L,
                    maxHeapBytes = 256L * 1024L * 1024L,
                )
            )

            val status = HttpFileTransferStatusProvider.snapshot(
                sampledAtMillis = 42L,
                maxChunkBytes = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
            )

            assertEquals(64 * 1024, status.recommendedChunkBytes)
            assertEquals(64 * 1024, status.maxChunkBytes)
            assertEquals(1, status.recommendedParallelRequests)
            assertEquals(1, status.maxParallelRequests)
            assertTrue(status.busy)
            assertTrue(status.retryAfterMillis > 0L)
        } finally {
            HttpFileTransferStatusProvider.resetForTests()
        }
    }

    @Test
    fun snapshotDegradesNearSaturationWithoutBusyRetry() = runSuspendTest {
        HttpFileTransferStatusProvider.resetForTests()
        try {
            val nearSaturation = (HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS * 7) / 8
            repeat(nearSaturation) {
                HttpFileTransferStatusProvider.requestStarted()
            }

            val status = HttpFileTransferStatusProvider.snapshot()

            assertFalse(status.busy)
            assertEquals(nearSaturation, status.recommendedParallelRequests)
            assertEquals(0L, status.retryAfterMillis)
        } finally {
            HttpFileTransferStatusProvider.resetForTests()
        }
    }

    @Test
    fun snapshotDoesNotThrottleNextFileBecausePreviousRequestWasLong() = runSuspendTest {
        HttpFileTransferStatusProvider.resetForTests()
        try {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(
                HttpTransferRuntimeMemoryStatus(
                    availableHeapBytes = 512L * 1024L * 1024L,
                    maxHeapBytes = 1024L * 1024L * 1024L,
                )
            )
            HttpFileTransferStatusProvider.requestStarted()
            HttpFileTransferStatusProvider.requestFinished(120_000L)

            val status = HttpFileTransferStatusProvider.snapshot(
                sampledAtMillis = 42L,
                maxChunkBytes = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
            )

            assertFalse(status.busy)
            assertEquals(HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH, status.recommendedChunkBytes)
            assertEquals(HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS, status.recommendedParallelRequests)
            assertEquals(0L, status.retryAfterMillis)
        } finally {
            HttpFileTransferStatusProvider.resetForTests()
        }
    }

    @Test
    fun statusCacheExpiresStaleRemoteLowMemoryRecommendation() {
        var now = 1_000L
        val cache = HttpFileTransferStatusCache(nowMillis = { now })
        cache.update(
            HttpFileTransferStatus(
                recommendedChunkBytes = 256 * 1024,
                recommendedParallelRequests = 1,
                maxChunkBytes = 256 * 1024,
                maxParallelRequests = 1,
                busy = true,
                retryAfterMillis = 50L,
                sampledAtMillis = 42L,
            )
        )

        assertEquals(256 * 1024, cache.current().recommendedChunkBytes)
        assertEquals(1, cache.current().recommendedParallelRequests)

        now += HTTP_TRANSFER_STATUS_FRESH_MILLIS + 1L

        val expired = cache.current()
        assertEquals(HttpRouteClientManager.MAX_LENGTH, expired.recommendedChunkBytes)
        assertEquals(HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS, expired.recommendedParallelRequests)
        assertFalse(expired.busy)
    }

    @Test
    fun snapshotKeepsBusyRetryWhenSaturated() = runSuspendTest {
        HttpFileTransferStatusProvider.resetForTests()
        try {
            repeat(HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS) {
                HttpFileTransferStatusProvider.requestStarted()
            }

            val status = HttpFileTransferStatusProvider.snapshot()

            assertTrue(status.busy)
            assertEquals(
                (HttpRouteClientManager.MAX_CONCURRENT_FILE_CHUNKS * 3) / 4,
                status.recommendedParallelRequests,
            )
            assertTrue(status.retryAfterMillis > 0L)
        } finally {
            HttpFileTransferStatusProvider.resetForTests()
        }
    }
}
