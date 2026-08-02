package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.controller.core.createPendingFileStreamResultChannel
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlEnvelope
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRtcTransferResultQueueTest {
    @Test
    fun transferResultQueueAcceptsExactCapacityAndRejectsOneOver() {
        val channel = createPendingFileStreamResultChannel(capacity = 1)
        val result = WebRtcFileStreamControlEnvelope(
            type = WebRtcFileStreamControlType.TransferResult,
            transferId = "transfer-a",
            success = true,
        )

        assertTrue(channel.trySend(result).isSuccess)
        assertFalse(channel.trySend(result).isSuccess)
        channel.cancel()
    }
}
