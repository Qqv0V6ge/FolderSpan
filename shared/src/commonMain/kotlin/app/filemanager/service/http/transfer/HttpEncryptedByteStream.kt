package app.filemanager.service.http.transfer

import app.filemanager.utils.SymmetricCrypto
import io.ktor.utils.io.*
import kotlinx.io.EOFException

const val HTTP_ENCRYPTED_STREAM_HEADER = "X-FileManager-Encrypted-Stream"
const val HTTP_ENCRYPTED_STREAM_VERSION = "v1"
const val HTTP_ENCRYPTED_STREAM_PLAIN_LENGTH_HEADER = "X-FileManager-Plain-Content-Length"
const val HTTP_ENCRYPTED_STREAM_FRAME_BYTES = 4 * 1024 * 1024

private const val HTTP_ENCRYPTED_STREAM_MAX_ENCRYPTED_FRAME_BYTES =
    HTTP_ENCRYPTED_STREAM_FRAME_BYTES + 64 * 1024
private const val INT_BYTES = 4

suspend fun ByteWriteChannel.writeEncryptedByteFrames(
    data: ByteArray,
    frameBytes: Int = HTTP_ENCRYPTED_STREAM_FRAME_BYTES,
) {
    require(frameBytes > 0) { "加密帧大小必须大于 0" }
    var offset = 0
    while (offset < data.size) {
        val plainLength = minOf(frameBytes, data.size - offset)
        val plainFrame = data.copyOfRange(offset, offset + plainLength)
        writeEncryptedByteFrame(plainFrame)
        offset += plainLength
    }
}

suspend fun ByteWriteChannel.writeEncryptedByteFrame(data: ByteArray) {
    if (data.isEmpty()) return
    val encrypted = SymmetricCrypto.encrypt(data)
    require(encrypted.size in 1..HTTP_ENCRYPTED_STREAM_MAX_ENCRYPTED_FRAME_BYTES) {
        "加密帧大小无效: ${encrypted.size}"
    }
    writeFrameLength(encrypted.size)
    writeFully(encrypted)
}

suspend fun ByteReadChannel.readEncryptedByteFrames(
    expectedPlainLength: Long,
    onFrame: suspend (ByteArray) -> Unit,
): Long {
    require(expectedPlainLength >= 0L) { "声明明文长度不能小于 0" }
    var totalPlainLength = 0L
    while (true) {
        val encryptedLength = readFrameLengthOrNull() ?: break
        if (encryptedLength !in 1..HTTP_ENCRYPTED_STREAM_MAX_ENCRYPTED_FRAME_BYTES) {
            throw IllegalArgumentException("加密帧大小无效: $encryptedLength")
        }
        val encrypted = ByteArray(encryptedLength)
        readFully(encrypted, 0, encryptedLength)
        val plain = SymmetricCrypto.decrypt(encrypted)
        if (plain.isEmpty()) {
            throw IllegalArgumentException("解密帧不能为空")
        }
        if (plain.size > HTTP_ENCRYPTED_STREAM_FRAME_BYTES) {
            throw IllegalArgumentException("解密帧过大: ${plain.size}")
        }
        val nextLength = totalPlainLength + plain.size
        if (nextLength > expectedPlainLength) {
            throw IllegalArgumentException("解密后数据大小超过声明长度")
        }
        onFrame(plain)
        totalPlainLength = nextLength
    }
    if (totalPlainLength != expectedPlainLength) {
        throw IllegalArgumentException(
            "解密后数据大小与声明长度不匹配: expect=$expectedPlainLength, actual=$totalPlainLength"
        )
    }
    return totalPlainLength
}

fun encodeEncryptedByteFrames(
    data: ByteArray,
    frameBytes: Int = HTTP_ENCRYPTED_STREAM_FRAME_BYTES,
): ByteArray {
    require(frameBytes > 0) { "加密帧大小必须大于 0" }
    if (data.isEmpty()) return byteArrayOf()

    val encryptedFrames = mutableListOf<ByteArray>()
    var totalSize = 0
    var offset = 0
    while (offset < data.size) {
        val plainLength = minOf(frameBytes, data.size - offset)
        val encrypted = SymmetricCrypto.encrypt(data.copyOfRange(offset, offset + plainLength))
        require(encrypted.size in 1..HTTP_ENCRYPTED_STREAM_MAX_ENCRYPTED_FRAME_BYTES) {
            "加密帧大小无效: ${encrypted.size}"
        }
        encryptedFrames += encrypted
        totalSize += INT_BYTES + encrypted.size
        offset += plainLength
    }

    val result = ByteArray(totalSize)
    var writeOffset = 0
    encryptedFrames.forEach { encrypted ->
        result.writeIntAt(writeOffset, encrypted.size)
        writeOffset += INT_BYTES
        encrypted.copyInto(result, destinationOffset = writeOffset)
        writeOffset += encrypted.size
    }
    return result
}

private fun ByteArray.writeIntAt(offset: Int, value: Int) {
    this[offset] = (value ushr 24).toByte()
    this[offset + 1] = (value ushr 16).toByte()
    this[offset + 2] = (value ushr 8).toByte()
    this[offset + 3] = value.toByte()
}

private suspend fun ByteWriteChannel.writeFrameLength(value: Int) {
    val bytes = ByteArray(INT_BYTES)
    bytes.writeIntAt(0, value)
    writeFully(bytes)
}

private suspend fun ByteReadChannel.readFrameLengthOrNull(): Int? {
    val bytes = ByteArray(INT_BYTES)
    var readBytes = 0
    while (readBytes < INT_BYTES) {
        val read = readAvailable(bytes, readBytes, INT_BYTES - readBytes)
        if (read < 0) {
            if (readBytes == 0) return null
            throw EOFException("加密帧长度不完整")
        }
        if (read == 0) continue
        readBytes += read
    }
    return bytes.readIntAt(0)
}

private fun ByteArray.readIntAt(offset: Int): Int {
    return ((this[offset].toInt() and 0xFF) shl 24) or
        ((this[offset + 1].toInt() and 0xFF) shl 16) or
        ((this[offset + 2].toInt() and 0xFF) shl 8) or
        (this[offset + 3].toInt() and 0xFF)
}
