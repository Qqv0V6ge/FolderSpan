package com.folderspan.service.session

internal interface DeviceSessionByteChannel {
    suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int
    suspend fun write(buffer: ByteArray, offset: Int, length: Int)
    suspend fun flush()

    suspend fun writeAndFlush(buffer: ByteArray, offset: Int, length: Int) {
        write(buffer, offset, length)
        flush()
    }

    fun close()
}

internal class DeviceSessionIoException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

internal object DeviceSessionIo {
    suspend fun readExact(channel: DeviceSessionByteChannel, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = channel.read(buffer, offset, length - offset)
            if (read <= 0) throw DeviceSessionIoException("session stream closed")
            offset += read
        }
        return buffer
    }

    suspend fun writeFully(channel: DeviceSessionByteChannel, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        channel.writeAndFlush(bytes, 0, bytes.size)
    }

    suspend fun readFrame(channel: DeviceSessionByteChannel): DeviceSessionFrame {
        val header = readExact(channel, DEVICE_SESSION_HEADER_SIZE)
        return when (val decoded = DeviceSessionFrames.decode(header)) {
            is DeviceSessionDecodeResult.Invalid -> {
                if (decoded.error == DeviceSessionProtocolError.Truncated) {
                    val payloadLength = DeviceSessionFrames.readIntLe(header, 5)
                    if (payloadLength < 0 || payloadLength > DEVICE_SESSION_MAX_PAYLOAD_BYTES) {
                        throw DeviceSessionFrameException(DeviceSessionProtocolError.OversizedPayload)
                    }
                    val payload = if (payloadLength == 0) {
                        ByteArray(0)
                    } else {
                        readExact(channel, payloadLength)
                    }
                    val complete = ByteArray(header.size + payload.size)
                    header.copyInto(complete)
                    payload.copyInto(complete, destinationOffset = header.size)
                    when (val full = DeviceSessionFrames.decode(complete)) {
                        is DeviceSessionDecodeResult.Frame -> full.frame
                        is DeviceSessionDecodeResult.Invalid -> throw DeviceSessionFrameException(full.error)
                    }
                } else {
                    throw DeviceSessionFrameException(decoded.error)
                }
            }
            is DeviceSessionDecodeResult.Frame -> decoded.frame
        }
    }

    suspend fun writeFrame(channel: DeviceSessionByteChannel, frame: DeviceSessionFrame) {
        writeFully(channel, DeviceSessionFrames.encode(frame))
    }

    suspend fun writeFrames(channel: DeviceSessionByteChannel, frames: List<DeviceSessionFrame>) {
        if (frames.size == 1) {
            writeFrame(channel, frames.single())
            return
        }
        writeFully(channel, DeviceSessionFrames.encodeAll(frames))
    }
}
