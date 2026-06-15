package app.filemanager.service.file

import app.filemanager.service.webrtc.transfer.WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebRtcRpcCopyTuningTest {
    @Test
    fun webRtcRpcCopyConfigReservesControlFrameHeadroom() {
        val config = resolveWebRtcRpcCopyPipelineConfig()

        assertEquals(1, config.pipelineDepth)
        assertEquals(192 * 1024, config.chunkSize)
        assertTrue(config.chunkSize < WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES)
        assertEquals(
            WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES - WEB_RTC_RPC_COPY_FRAME_HEADROOM_BYTES,
            config.chunkSize
        )
    }
}
