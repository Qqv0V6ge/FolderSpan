package com.folderspan.service.webrtc.transfer

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.data.CopyPathProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteCopyProgressPolicyTest {
    @Test
    fun duplicateIntermediateProgressIsCoalescedButTerminalStatusIsAlwaysEmitted() {
        val intermediate = CopyPathProgress(progressCur = 1, progressMax = 2, path = "file")
        assertFalse(RemoteCopyProgressPolicy.shouldEmit(intermediate, intermediate))
        assertTrue(
            RemoteCopyProgressPolicy.shouldEmit(
                intermediate,
                intermediate.copy(done = true, success = true),
            )
        )
    }

    @Test
    fun oversizedOrNegativeRemoteProgressIsRejected() {
        assertFailsWith<SecurityBoundaryException> {
            RemoteCopyProgressPolicy.validate(
                RemoteCopyProgressPolicy.MAX_FRAME_BYTES + 1,
                CopyPathProgress(),
            )
        }
        assertFailsWith<SecurityBoundaryException> {
            RemoteCopyProgressPolicy.validate(
                32,
                CopyPathProgress(progressCur = -1),
            )
        }
    }

    @Test
    fun outgoingTerminalProgressIsBoundedWithoutLosingTerminalFields() {
        val bounded = RemoteCopyProgressPolicy.sanitizeOutgoing(
            CopyPathProgress(
                progressCur = 1,
                progressMax = 1,
                path = "路".repeat(20_000),
                message = "错".repeat(20_000),
                done = true,
                success = false,
            )
        )

        RemoteCopyProgressPolicy.validate(1024, bounded)
        assertEquals(true, bounded.done)
        assertEquals(false, bounded.success)
    }
}
