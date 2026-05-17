package app.filemanager.service.http.client

import app.filemanager.service.http.transfer.HttpTransferRuntimeMemoryStatus
import app.filemanager.service.http.transfer.HttpTransferRuntimeTuning
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceDirectPathCopyChunkPlanTest {
    private inline fun withStableRuntimeMemory(block: () -> Unit) {
        try {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(
                HttpTransferRuntimeMemoryStatus(
                    availableHeapBytes = 512L * 1024L * 1024L,
                    maxHeapBytes = 1024L * 1024L * 1024L,
                )
            )
            block()
        } finally {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(null)
        }
    }

    @Test
    fun pathCopyUsesSmallerChunksToFillTwelveRequestsWithinMemoryBudget() = withStableRuntimeMemory {
        val chunkBytes = deviceDirectPathCopyChunkBytes(HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH)

        assertEquals(10 * 1024 * 1024, chunkBytes)
        assertTrue(chunkBytes < HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH)
        assertEquals(
            HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS,
            HttpRouteClientManager.DEVICE_DIRECT_MAX_IN_FLIGHT_BYTES / chunkBytes,
        )
    }

    @Test
    fun pathCopyHonorsLowerStatusChunkRecommendations() = withStableRuntimeMemory {
        val lowerRecommendation = 8 * 1024 * 1024

        assertEquals(lowerRecommendation, deviceDirectPathCopyChunkBytes(lowerRecommendation))
    }

    @Test
    fun pathCopyUsesSmallerLocalChunksWhenHeapIsAlmostFull() {
        try {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(
                HttpTransferRuntimeMemoryStatus(
                    availableHeapBytes = 2L * 1024L * 1024L,
                    maxHeapBytes = 256L * 1024L * 1024L,
                )
            )

            assertEquals(64 * 1024, deviceDirectPathCopyChunkBytes(HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH))
        } finally {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(null)
        }
    }

    @Test
    fun streamWorkerCountUsesLocalMemoryPressure() {
        try {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(
                HttpTransferRuntimeMemoryStatus(
                    availableHeapBytes = 2L * 1024L * 1024L,
                    maxHeapBytes = 256L * 1024L * 1024L,
                )
            )

            assertEquals(
                1,
                httpStreamWorkerCount(
                    chunkCount = HttpRouteClientManager.DEVICE_DIRECT_STREAM_PARALLEL_REQUESTS,
                    recommendedParallelRequests = null,
                    maxParallelRequests = HttpRouteClientManager.DEVICE_DIRECT_STREAM_PARALLEL_REQUESTS,
                )
            )
        } finally {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(null)
        }
    }

    @Test
    fun deviceDirectLongStreamKeepsTwelveWideConnectionsWithFewerRequests() = withStableRuntimeMemory {
        assertEquals(64 * 1024 * 1024, HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES)
        assertEquals(32 * 1024 * 1024, HttpRouteClientManager.DEVICE_DIRECT_STREAM_TARGET_RANGE_BYTES)
        assertEquals(HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS, HttpRouteClientManager.DEVICE_DIRECT_STREAM_PARALLEL_REQUESTS)
        assertEquals(4 * 1024 * 1024, HttpRouteClientManager.DEVICE_DIRECT_STREAM_BUFFER_BYTES)
        assertTrue(
            HttpRouteClientManager.DEVICE_DIRECT_STREAM_TARGET_RANGE_BYTES >
                deviceDirectPathCopyChunkBytes(HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH)
        )
        assertTrue(HttpRouteClientManager.DEVICE_DIRECT_STREAM_TARGET_RANGE_BYTES < HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES)
    }
}
