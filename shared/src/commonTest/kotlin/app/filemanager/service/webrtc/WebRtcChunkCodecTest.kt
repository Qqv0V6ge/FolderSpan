package app.filemanager.service.webrtc

import app.filemanager.service.webrtc.transfer.WebRtcChunkCodec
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
    fun chunkCodecViewCanDecodeFramedBufferWithoutCopyingPayload() {
        val payload = byteArrayOf(9, 8, 7, 6)
        val encoded = WebRtcChunkCodec.encodeFramed(
            frameType = 2,
            transferId = "transfer456",
            streamIndex = 3,
            offset = 8192L,
            payload = payload
        )

        val decoded = WebRtcChunkCodec.decodeView(encoded, startIndex = 1)
        requireNotNull(decoded)
        assertEquals("transfer456", decoded.transferId)
        assertEquals(3, decoded.streamIndex)
        assertEquals(8192L, decoded.offset)
        assertEquals(payload.size, decoded.payloadSize)
        assertContentEquals(
            payload,
            encoded.copyOfRange(decoded.payloadOffset, decoded.payloadOffset + decoded.payloadSize)
        )
    }

    @Test
    fun chunkCodecSupportsHigherStreamIndexes() {
        val payload = byteArrayOf(4, 3, 2, 1)
        val encoded = WebRtcChunkCodec.encodeFramed(
            frameType = 2,
            transferId = "transfer789",
            streamIndex = 7,
            offset = 16384L,
            payload = payload
        )

        val decoded = WebRtcChunkCodec.decodeView(encoded, startIndex = 1)
        requireNotNull(decoded)
        assertEquals("transfer789", decoded.transferId)
        assertEquals(7, decoded.streamIndex)
        assertEquals(16384L, decoded.offset)
        assertEquals(payload.size, decoded.payloadSize)
        assertContentEquals(
            payload,
            encoded.copyOfRange(decoded.payloadOffset, decoded.payloadOffset + decoded.payloadSize)
        )
    }


    @Test
    fun preparedFrameSupportsDirectPayloadFill() {
        val prepared = WebRtcChunkCodec.prepareFramedBuffer(
            frameType = 2,
            transferIdBytes = "transferDirect".encodeToByteArray(),
            streamIndex = 5,
            offset = 12288L,
            payloadSize = 4
        )
        prepared.buffer[prepared.payloadOffset] = 6
        prepared.buffer[prepared.payloadOffset + 1] = 7
        prepared.buffer[prepared.payloadOffset + 2] = 8
        prepared.buffer[prepared.payloadOffset + 3] = 9

        val decoded = WebRtcChunkCodec.decodeView(prepared.buffer, startIndex = 1)
        requireNotNull(decoded)
        assertEquals("transferDirect", decoded.transferId)
        assertEquals(5, decoded.streamIndex)
        assertEquals(12288L, decoded.offset)
        assertEquals(4, decoded.payloadSize)
        assertContentEquals(
            byteArrayOf(6, 7, 8, 9),
            prepared.buffer.copyOfRange(decoded.payloadOffset, decoded.payloadOffset + decoded.payloadSize)
        )
    }

    @Test
    fun reusablePreparedFrameSupportsOffsetUpdatesAndTailMaterialization() {
        val prepared = WebRtcChunkCodec.prepareReusableFramedBuffer(
            frameType = 2,
            transferIdBytes = "transferReuse".encodeToByteArray(),
            streamIndex = 6,
            payloadCapacity = 6
        )

        prepared.buffer[prepared.payloadOffset] = 1
        prepared.buffer[prepared.payloadOffset + 1] = 2
        prepared.buffer[prepared.payloadOffset + 2] = 3
        prepared.buffer[prepared.payloadOffset + 3] = 4
        prepared.buffer[prepared.payloadOffset + 4] = 5
        prepared.buffer[prepared.payloadOffset + 5] = 6

        WebRtcChunkCodec.updateReusableFrameOffset(prepared, 2048L)
        val full = WebRtcChunkCodec.materializeReusableFrame(prepared, 6)
        val decodedFull = WebRtcChunkCodec.decodeView(full, startIndex = 1)
        requireNotNull(decodedFull)
        assertEquals("transferReuse", decodedFull.transferId)
        assertEquals(6, decodedFull.streamIndex)
        assertEquals(2048L, decodedFull.offset)
        assertEquals(6, decodedFull.payloadSize)
        assertContentEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6),
            full.copyOfRange(decodedFull.payloadOffset, decodedFull.payloadOffset + decodedFull.payloadSize)
        )

        prepared.buffer[prepared.payloadOffset] = 9
        prepared.buffer[prepared.payloadOffset + 1] = 8
        prepared.buffer[prepared.payloadOffset + 2] = 7
        WebRtcChunkCodec.updateReusableFrameOffset(prepared, 4096L)
        val tail = WebRtcChunkCodec.materializeReusableFrame(prepared, 3)
        val decodedTail = WebRtcChunkCodec.decodeView(tail, startIndex = 1)
        requireNotNull(decodedTail)
        assertEquals("transferReuse", decodedTail.transferId)
        assertEquals(6, decodedTail.streamIndex)
        assertEquals(4096L, decodedTail.offset)
        assertEquals(3, decodedTail.payloadSize)
        assertContentEquals(
            byteArrayOf(9, 8, 7),
            tail.copyOfRange(decodedTail.payloadOffset, decodedTail.payloadOffset + decodedTail.payloadSize)
        )
        assertContentEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6),
            full.copyOfRange(decodedFull.payloadOffset, decodedFull.payloadOffset + decodedFull.payloadSize)
        )
    }

    @Test
    fun chunkCodecRejectsInvalid() {
        val invalid = byteArrayOf(2, 0, 1)
        assertNull(WebRtcChunkCodec.decode(invalid))
    }
}
