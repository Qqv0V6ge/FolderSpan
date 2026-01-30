package app.filemanager.service.webrtc

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WebRtcChunkCodecTest {
    @Test
    fun chunkCodecRoundTrip() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val encoded = WebRtcChunkCodec.encode(
            transferId = "transfer123",
            streamIndex = 2,
            offset = 4096L,
            payload = payload
        )
        val decoded = WebRtcChunkCodec.decode(encoded)
        requireNotNull(decoded)
        assertEquals("transfer123", decoded.transferId)
        assertEquals(2, decoded.streamIndex)
        assertEquals(4096L, decoded.offset)
        assertContentEquals(payload, decoded.payload)
    }

    @Test
    fun chunkCodecRejectsInvalid() {
        val invalid = byteArrayOf(2, 0, 1)
        assertNull(WebRtcChunkCodec.decode(invalid))
    }
}
