package app.filemanager.service.webrtc.transfer

internal object WebRtcChunkCodec {
    private const val VERSION: Byte = 1
    private const val MIN_HEADER_SIZE = 1 + 1 + 1 + 8

    data class DecodedChunk(
        val transferId: String,
        val streamIndex: Int,
        val offset: Long,
        val payload: ByteArray
    )

    data class DecodedChunkView(
        val transferId: String,
        val streamIndex: Int,
        val offset: Long,
        val payloadOffset: Int,
        val payloadSize: Int
    )

    data class PreparedFrame(
        val buffer: ByteArray,
        val payloadOffset: Int
    )

    data class ReusablePreparedFrame internal constructor(
        val buffer: ByteArray,
        val payloadOffset: Int,
        val payloadCapacity: Int,
        internal val offsetOffset: Int
    )

    fun encode(
        transferId: String,
        streamIndex: Int,
        offset: Long,
        payload: ByteArray
    ): ByteArray {
        val idBytes = validateTransferIdBytes(transferId.encodeToByteArray())
        validateStreamIndex(streamIndex)
        val headerSize = headerSize(idBytes.size)
        val buffer = ByteArray(headerSize + payload.size)
        var index = 0
        index = writeHeader(buffer, index, idBytes, streamIndex, offset)
        payload.copyInto(buffer, destinationOffset = index)
        return buffer
    }

    fun encodeFramed(
        frameType: Byte,
        transferId: String,
        streamIndex: Int,
        offset: Long,
        payload: ByteArray
    ): ByteArray {
        val idBytes = validateTransferIdBytes(transferId.encodeToByteArray())
        return encodeFramed(
            frameType = frameType,
            transferIdBytes = idBytes,
            streamIndex = streamIndex,
            offset = offset,
            payload = payload
        )
    }

    fun encodeFramed(
        frameType: Byte,
        transferIdBytes: ByteArray,
        streamIndex: Int,
        offset: Long,
        payload: ByteArray
    ): ByteArray {
        val prepared = prepareFramedBuffer(
            frameType = frameType,
            transferIdBytes = transferIdBytes,
            streamIndex = streamIndex,
            offset = offset,
            payloadSize = payload.size
        )
        payload.copyInto(prepared.buffer, destinationOffset = prepared.payloadOffset)
        return prepared.buffer
    }

    fun prepareFramedBuffer(
        frameType: Byte,
        transferIdBytes: ByteArray,
        streamIndex: Int,
        offset: Long,
        payloadSize: Int
    ): PreparedFrame {
        require(payloadSize >= 0) { "payloadSize out of range" }
        val safeTransferIdBytes = validateTransferIdBytes(transferIdBytes)
        validateStreamIndex(streamIndex)
        val headerSize = headerSize(safeTransferIdBytes.size)
        val buffer = ByteArray(1 + headerSize + payloadSize)
        var index = 0
        buffer[index++] = frameType
        index = writeHeader(buffer, index, safeTransferIdBytes, streamIndex, offset)
        return PreparedFrame(buffer = buffer, payloadOffset = index)
    }

    fun prepareReusableFramedBuffer(
        frameType: Byte,
        transferIdBytes: ByteArray,
        streamIndex: Int,
        payloadCapacity: Int
    ): ReusablePreparedFrame {
        require(payloadCapacity >= 0) { "payloadCapacity out of range" }
        val safeTransferIdBytes = validateTransferIdBytes(transferIdBytes)
        validateStreamIndex(streamIndex)
        val headerSize = headerSize(safeTransferIdBytes.size)
        val buffer = ByteArray(1 + headerSize + payloadCapacity)
        var index = 0
        buffer[index++] = frameType
        buffer[index++] = VERSION
        buffer[index++] = safeTransferIdBytes.size.toByte()
        safeTransferIdBytes.copyInto(buffer, destinationOffset = index)
        index += safeTransferIdBytes.size
        buffer[index++] = streamIndex.toByte()
        val offsetOffset = index
        writeLong(buffer, index, 0L)
        index += 8
        return ReusablePreparedFrame(
            buffer = buffer,
            payloadOffset = index,
            payloadCapacity = payloadCapacity,
            offsetOffset = offsetOffset
        )
    }

    fun updateReusableFrameOffset(frame: ReusablePreparedFrame, offset: Long) {
        writeLong(frame.buffer, frame.offsetOffset, offset)
    }

    fun materializeReusableFrame(frame: ReusablePreparedFrame, payloadSize: Int): ByteArray {
        require(payloadSize in 0..frame.payloadCapacity) { "payloadSize out of range" }
        // DataChannel implementations may retain the passed byte array until native send completes.
        // Always copy here so later reuse of the prepared buffer cannot mutate an in-flight frame.
        return frame.buffer.copyOf(frame.payloadOffset + payloadSize)
    }

    fun decode(buffer: ByteArray): DecodedChunk? {
        val view = decodeView(buffer) ?: return null
        return DecodedChunk(
            transferId = view.transferId,
            streamIndex = view.streamIndex,
            offset = view.offset,
            payload = buffer.copyOfRange(view.payloadOffset, view.payloadOffset + view.payloadSize)
        )
    }

    fun decodeView(
        buffer: ByteArray,
        startIndex: Int = 0,
        endIndexExclusive: Int = buffer.size
    ): DecodedChunkView? {
        if (startIndex < 0 || endIndexExclusive > buffer.size || startIndex >= endIndexExclusive) {
            return null
        }
        if (endIndexExclusive - startIndex < MIN_HEADER_SIZE) {
            return null
        }
        var index = startIndex
        val version = buffer[index++]
        if (version != VERSION) return null
        val idLength = buffer[index++].toInt() and 0xFF
        if (idLength <= 0) return null
        val requiredSize = 1 + 1 + idLength + 1 + 8
        if (endIndexExclusive - startIndex < requiredSize) return null
        val idStart = index
        val idEnd = idStart + idLength
        val transferId = runCatching {
            buffer.decodeToString(startIndex = idStart, endIndex = idEnd)
        }.getOrNull() ?: return null
        index = idEnd
        val streamIndex = buffer[index++].toInt() and 0xFF
        val offset = readLong(buffer, index)
        index += 8
        return DecodedChunkView(
            transferId = transferId,
            streamIndex = streamIndex,
            offset = offset,
            payloadOffset = index,
            payloadSize = endIndexExclusive - index
        )
    }

    fun decodeViewForKnownStream(
        buffer: ByteArray,
        transferId: String,
        transferIdBytes: ByteArray,
        streamIndex: Int,
        startIndex: Int = 0,
        endIndexExclusive: Int = buffer.size
    ): DecodedChunkView? {
        if (startIndex < 0 || endIndexExclusive > buffer.size || startIndex >= endIndexExclusive) {
            return null
        }
        val safeTransferIdBytes = validateTransferIdBytes(transferIdBytes)
        validateStreamIndex(streamIndex)
        if (endIndexExclusive - startIndex < MIN_HEADER_SIZE) {
            return null
        }
        var index = startIndex
        val version = buffer[index++]
        if (version != VERSION) return null
        val idLength = buffer[index++].toInt() and 0xFF
        if (idLength != safeTransferIdBytes.size) return null
        val requiredSize = 1 + 1 + idLength + 1 + 8
        if (endIndexExclusive - startIndex < requiredSize) return null
        if (!matchesBytes(buffer, index, safeTransferIdBytes)) return null
        index += idLength
        val actualStreamIndex = buffer[index++].toInt() and 0xFF
        if (actualStreamIndex != streamIndex) return null
        val offset = readLong(buffer, index)
        index += 8
        return DecodedChunkView(
            transferId = transferId,
            streamIndex = streamIndex,
            offset = offset,
            payloadOffset = index,
            payloadSize = endIndexExclusive - index
        )
    }

    private fun validateTransferIdBytes(transferIdBytes: ByteArray): ByteArray {
        require(transferIdBytes.size in 1..255) { "transferId length out of range" }
        return transferIdBytes
    }

    private fun validateStreamIndex(streamIndex: Int) {
        require(streamIndex in 0..255) { "streamIndex out of range" }
    }

    private fun headerSize(idSize: Int): Int = 1 + 1 + idSize + 1 + 8

    private fun writeHeader(
        buffer: ByteArray,
        startIndex: Int,
        idBytes: ByteArray,
        streamIndex: Int,
        offset: Long
    ): Int {
        var index = startIndex
        buffer[index++] = VERSION
        buffer[index++] = idBytes.size.toByte()
        idBytes.copyInto(buffer, destinationOffset = index)
        index += idBytes.size
        buffer[index++] = streamIndex.toByte()
        writeLong(buffer, index, offset)
        index += 8
        return index
    }

    private fun matchesBytes(buffer: ByteArray, startIndex: Int, expected: ByteArray): Boolean {
        if (startIndex < 0 || startIndex + expected.size > buffer.size) return false
        for (index in expected.indices) {
            if (buffer[startIndex + index] != expected[index]) return false
        }
        return true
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
