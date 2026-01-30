package app.filemanager.service.webrtc

internal object WebRtcChunkCodec {
    private const val VERSION: Byte = 1

    data class DecodedChunk(
        val transferId: String,
        val streamIndex: Int,
        val offset: Long,
        val payload: ByteArray
    )

    fun encode(
        transferId: String,
        streamIndex: Int,
        offset: Long,
        payload: ByteArray
    ): ByteArray {
        val idBytes = transferId.encodeToByteArray()
        require(idBytes.size in 1..255) { "transferId length out of range" }
        require(streamIndex in 0..255) { "streamIndex out of range" }
        val headerSize = 1 + 1 + idBytes.size + 1 + 8
        val buffer = ByteArray(headerSize + payload.size)
        var index = 0
        buffer[index++] = VERSION
        buffer[index++] = idBytes.size.toByte()
        idBytes.copyInto(buffer, destinationOffset = index)
        index += idBytes.size
        buffer[index++] = streamIndex.toByte()
        writeLong(buffer, index, offset)
        index += 8
        payload.copyInto(buffer, destinationOffset = index)
        return buffer
    }

    fun decode(buffer: ByteArray): DecodedChunk? {
        if (buffer.size < 11) return null
        var index = 0
        val version = buffer[index++]
        if (version != VERSION) return null
        val idLength = buffer[index++].toInt() and 0xFF
        if (idLength <= 0) return null
        val minSize = 1 + 1 + idLength + 1 + 8
        if (buffer.size < minSize) return null
        val idBytes = buffer.copyOfRange(index, index + idLength)
        val transferId = runCatching { idBytes.decodeToString() }.getOrNull() ?: return null
        index += idLength
        val streamIndex = buffer[index++].toInt() and 0xFF
        val offset = readLong(buffer, index)
        index += 8
        val payload = buffer.copyOfRange(index, buffer.size)
        return DecodedChunk(
            transferId = transferId,
            streamIndex = streamIndex,
            offset = offset,
            payload = payload
        )
    }

    private fun writeLong(buffer: ByteArray, start: Int, value: Long) {
        var shift = 56
        var index = start
        while (shift >= 0) {
            buffer[index++] = ((value shr shift) and 0xFF).toByte()
            shift -= 8
        }
    }

    private fun readLong(buffer: ByteArray, start: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = (result shl 8) or (buffer[start + i].toLong() and 0xFF)
        }
        return result
    }
}
