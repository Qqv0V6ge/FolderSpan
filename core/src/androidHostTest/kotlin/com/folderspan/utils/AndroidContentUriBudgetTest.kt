package com.folderspan.utils

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.TraversalBudget
import com.folderspan.security.TraversalBudgetTracker
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AndroidContentUriBudgetTest {
    @Test
    fun unknownLengthSourceUsesBoundedStreamingChunks() {
        val payload = ByteArray(10) { index -> index.toByte() }
        val chunks = Buffer()
            .write(payload)
            .readChunksOrEmpty(chunkSize = 4)
            .toList()

        assertEquals(listOf(0L, 1L, 2L), chunks.map { item -> item.first })
        assertEquals(listOf(4, 4, 2), chunks.map { item -> item.second.size })
        assertContentEquals(payload, chunks.flatMap { item -> item.second.asIterable() }.toByteArray())
    }

    @Test
    fun unknownLengthRangeReadNeverAllocatesAboveSingleChunkLimit() {
        assertFailsWith<IllegalArgumentException> {
            Buffer().readRangeBytes(0L, DEVICE_DIRECT_MAX_LENGTH.toLong() + 1L)
        }
    }

    @Test
    fun documentTreeBudgetRejectsCyclesDepthAndItemFloods() {
        val budget = TraversalBudget(
            maxEntries = 2,
            maxDepth = 1,
            maxVisitedIdentities = 2,
            maxAggregatePathBytes = 1024,
            maxDurationMs = 10_000,
        )

        val cycle = TraversalBudgetTracker(budget, 0L, { 0L })
        cycle.visit("root", UntrustedRelativePath.parse("root"), 0)
        assertFailsWith<SecurityBoundaryException> {
            cycle.visit("root", UntrustedRelativePath.parse("root/child"), 1)
        }

        val depth = TraversalBudgetTracker(budget, 0L, { 0L })
        assertFailsWith<SecurityBoundaryException> {
            depth.visit("deep", UntrustedRelativePath.parse("root/child/grandchild"), 2)
        }

        val items = TraversalBudgetTracker(budget, 0L, { 0L })
        items.visit("one", UntrustedRelativePath.parse("root/one"), 1)
        items.visit("two", UntrustedRelativePath.parse("root/two"), 1)
        assertFailsWith<SecurityBoundaryException> {
            items.visit("three", UntrustedRelativePath.parse("root/three"), 1)
        }
    }
}
