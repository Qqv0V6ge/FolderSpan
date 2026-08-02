package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.models.BoundedDataChannelReceiveQueue
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoundedDataChannelReceiveQueueTest {
    @Test
    fun sustainedRemoteFloodIsRejectedAtFiniteCapacity() {
        val queue = BoundedDataChannelReceiveQueue(capacity = 4, maxFrameBytes = 8)

        repeat(4) { index ->
            assertTrue(queue.offer(byteArrayOf(index.toByte())))
        }
        assertFalse(queue.offer(byteArrayOf(9)))
        queue.close()
    }

    @Test
    fun oversizedRemoteFrameIsRejectedBeforeQueueing() {
        val queue = BoundedDataChannelReceiveQueue(capacity = 4, maxFrameBytes = 8)

        assertFalse(queue.offer(ByteArray(9)))
        assertTrue(queue.offer(ByteArray(8)))
        queue.close()
    }
}
