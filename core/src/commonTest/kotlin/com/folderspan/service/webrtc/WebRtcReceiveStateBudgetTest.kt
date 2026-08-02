package com.folderspan.service.webrtc

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.service.webrtc.transfer.ReceivedByteRangeBudgetExceededException
import com.folderspan.service.webrtc.transfer.ReceivedByteRangeTracker
import com.folderspan.service.webrtc.transfer.WebRtcReceiveDeadlineRegistry
import com.folderspan.service.webrtc.transfer.WebRtcReceiveStatePolicy
import com.folderspan.service.webrtc.transfer.WebRtcReceiveStateRecheckResult
import com.folderspan.service.webrtc.transfer.WebRtcReceiveTransferBudget
import com.folderspan.service.webrtc.transfer.isKnownWebRtcPreMetadataTransfer
import com.folderspan.service.webrtc.transfer.withWebRtcReceiveStateRecheck
import com.folderspan.service.webrtc.controller.core.isWebRtcChunkWithinDeclaredTransferSize
import com.folderspan.test.runSuspendTest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebRtcReceiveStateBudgetTest {
    @Test
    fun chunkRangeMustFitDeclaredTransferBeforeWrite() {
        assertTrue(isWebRtcChunkWithinDeclaredTransferSize(0L, 4L, 4L))
        assertTrue(isWebRtcChunkWithinDeclaredTransferSize(3L, 1L, 4L))
        assertFalse(isWebRtcChunkWithinDeclaredTransferSize(-1L, 1L, 4L))
        assertFalse(isWebRtcChunkWithinDeclaredTransferSize(0L, 0L, 4L))
        assertFalse(isWebRtcChunkWithinDeclaredTransferSize(4L, 1L, 4L))
        assertFalse(isWebRtcChunkWithinDeclaredTransferSize(Long.MAX_VALUE, 2L, Long.MAX_VALUE))
    }

    @Test
    fun unknownPreMetadataTransferIsRejectedWithoutAdmission() {
        assertFalse(
            isKnownWebRtcPreMetadataTransfer(
                isAdmitted = false,
                hasPendingTarget = false,
                hasInboundStream = false,
            )
        )
        assertTrue(
            isKnownWebRtcPreMetadataTransfer(
                isAdmitted = false,
                hasPendingTarget = true,
                hasInboundStream = false,
            )
        )
        assertTrue(
            isKnownWebRtcPreMetadataTransfer(
                isAdmitted = false,
                hasPendingTarget = false,
                hasInboundStream = true,
            )
        )
    }

    @Test
    fun perPeerTransferBudgetRejectsUniqueIdFloodAndReleasesCapacity() {
        val budget = WebRtcReceiveTransferBudget(maxTransfers = 2)

        assertTrue(budget.tryAdmit("transfer-a"))
        assertTrue(budget.tryAdmit("transfer-b"))
        assertEquals(2, budget.size)
        repeat(32) { index ->
            assertFalse(budget.tryAdmit("flood-$index"))
        }
        assertEquals(2, budget.size)
        assertTrue(budget.tryAdmit("transfer-a"))

        assertTrue(budget.release("transfer-a"))
        assertTrue(budget.tryAdmit("transfer-c"))
        assertEquals(2, budget.size)

        budget.clear()
        assertEquals(0, budget.size)
    }

    @Test
    fun activeTransferCreatedBetweenLocksWinsRecheckWithoutAllocatingPendingState() = runSuspendTest {
        val mutex = Mutex()
        var activeState: String? = null
        var pendingAllocations = 0

        assertNull(mutex.withLock { activeState })
        mutex.withLock {
            activeState = "active-transfer"
        }

        val result = withWebRtcReceiveStateRecheck(
            mutex = mutex,
            activeState = { activeState },
            onPending = {
                pendingAllocations += 1
                "pending"
            },
        )

        assertIs<WebRtcReceiveStateRecheckResult.Active<String>>(result)
        assertEquals("active-transfer", result.state)
        assertEquals(0, pendingAllocations)
    }

    @Test
    fun preMetadataDeadlineExpiresAtBoundaryAndReclaimsPeerCapacity() {
        val deadlines = WebRtcReceiveDeadlineRegistry(deadlineMs = 10L)
        val budget = WebRtcReceiveTransferBudget(maxTransfers = 1)

        assertTrue(budget.tryAdmit("transfer-a"))
        assertTrue(deadlines.track("transfer-a", createdAtMs = 100L))
        assertFalse(deadlines.track("transfer-a", createdAtMs = 105L))
        assertEquals(emptyList(), deadlines.reclaimExpired(nowMs = 109L))
        assertFalse(budget.tryAdmit("transfer-b"))

        val expiredAtExactBoundary = deadlines.reclaimExpired(nowMs = 110L)
        assertEquals(listOf("transfer-a"), expiredAtExactBoundary)
        expiredAtExactBoundary.forEach(budget::release)
        assertTrue(budget.tryAdmit("transfer-b"))

        assertTrue(deadlines.track("transfer-b", createdAtMs = 200L))
        assertEquals(listOf("transfer-b"), deadlines.reclaimExpired(nowMs = 211L))
        assertEquals(0, deadlines.size)
    }

    @Test
    fun activeTransferCanReplacePreMetadataDeadlineWithABoundedLifetime() {
        val deadlines = WebRtcReceiveDeadlineRegistry(deadlineMs = 10L)

        assertTrue(deadlines.track("transfer-active", createdAtMs = 100L))
        assertTrue(deadlines.remove("transfer-active"))
        assertTrue(deadlines.track("transfer-active", createdAtMs = 105L, timeoutMs = 50L))
        assertEquals(emptyList(), deadlines.reclaimExpired(nowMs = 154L))
        assertEquals(listOf("transfer-active"), deadlines.reclaimExpired(nowMs = 155L))
    }

    @Test
    fun sparseRangeBudgetAcceptsExactLimitAndRejectsOneOverWithoutMutation() {
        val tracker = ReceivedByteRangeTracker(maxRanges = 3)

        tracker.add(offset = 0L, size = 1L)
        tracker.add(offset = 2L, size = 1L)
        tracker.add(offset = 4L, size = 1L)
        assertEquals(3, tracker.rangeCount)
        assertEquals(3L, tracker.totalBytes)

        assertFailsWith<ReceivedByteRangeBudgetExceededException> {
            tracker.add(offset = 6L, size = 1L)
        }
        assertEquals(3, tracker.rangeCount)
        assertEquals(3L, tracker.totalBytes)
    }

    @Test
    fun preMetadataByteBudgetAcceptsExactLimitAndRejectsOneOverWithoutMutation() {
        val tracker = ReceivedByteRangeTracker(
            maxRanges = 4,
            maxTrackedBytes = 4L,
        )

        assertEquals(4L, tracker.add(offset = 0L, size = 4L))
        assertFailsWith<ReceivedByteRangeBudgetExceededException> {
            tracker.add(offset = 8L, size = 1L)
        }
        assertEquals(1, tracker.rangeCount)
        assertEquals(4L, tracker.totalBytes)

        tracker.removeTrackedBytesLimit()
        assertEquals(1L, tracker.add(offset = 8L, size = 1L))
        assertEquals(5L, tracker.totalBytes)
    }

    @Test
    fun metadataPolicyRejectsOversizedIdentifiersAndStreamCounts() {
        val maxLengthId = "a".repeat(WebRtcReceiveStatePolicy.MAX_TRANSFER_ID_BYTES)

        assertTrue(
            WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = maxLengthId,
                totalBytes = 0L,
                streams = WebRtcReceiveStatePolicy.MAX_STREAMS_PER_TRANSFER,
                chunkSize = 1,
            )
        )
        assertFalse(
            WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = "${maxLengthId}a",
                totalBytes = 0L,
                streams = 1,
                chunkSize = 1,
            )
        )
        assertFalse(
            WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = "transfer-a",
                totalBytes = 1L,
                streams = WebRtcReceiveStatePolicy.MAX_STREAMS_PER_TRANSFER + 1,
                chunkSize = 1,
            )
        )
        assertTrue(
            WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = "transfer-at-limit",
                totalBytes = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
                streams = 1,
                chunkSize = 1,
            )
        )
        assertFalse(
            WebRtcReceiveStatePolicy.isValidMetadata(
                transferId = "transfer-over-limit",
                totalBytes = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES + 1L,
                streams = 1,
                chunkSize = 1,
            )
        )
    }
}
