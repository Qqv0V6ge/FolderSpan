package com.folderspan.security

import korlibs.crypto.AES
import kotlin.math.min

data class AesGcm256Payload(
    val cipherText: ByteArray,
    val tag: ByteArray,
)

/**
 * 跨平台 AES-256-GCM 原语。
 *
 * 调用方必须为每次加密提供新的 96 位随机 nonce，并把协议版本、账号和用途放入 AAD。
 */
object AesGcm256 {
    fun encrypt(
        plainText: ByteArray,
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
    ): AesGcm256Payload {
        require(key.size == KEY_SIZE_BYTES) { "AES-GCM 密钥必须为 256 位" }
        require(nonce.size == NONCE_SIZE_BYTES) { "AES-GCM nonce 必须为 96 位" }
        val cipherText = cryptCtr(plainText, key, nonce)
        return AesGcm256Payload(
            cipherText = cipherText,
            tag = authenticationTag(key, nonce, associatedData, cipherText),
        )
    }

    fun decrypt(
        cipherText: ByteArray,
        tag: ByteArray,
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
    ): ByteArray {
        require(key.size == KEY_SIZE_BYTES) { "AES-GCM 密钥必须为 256 位" }
        require(nonce.size == NONCE_SIZE_BYTES) { "AES-GCM nonce 必须为 96 位" }
        require(tag.size == TAG_SIZE_BYTES) { "AES-GCM tag 必须为 128 位" }
        val expectedTag = authenticationTag(key, nonce, associatedData, cipherText)
        if (!constantTimeEquals(expectedTag, tag)) {
            throw IllegalArgumentException("AES-GCM 完整性校验失败")
        }
        return cryptCtr(cipherText, key, nonce)
    }

    private fun cryptCtr(input: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        val output = ByteArray(input.size)
        val counter = initialCounter(nonce)
        var offset = 0
        while (offset < input.size) {
            incrementCounter(counter)
            val stream = encryptBlock(key, counter)
            val count = min(BLOCK_SIZE_BYTES, input.size - offset)
            for (index in 0 until count) {
                output[offset + index] =
                    (input[offset + index].toInt() xor stream[index].toInt()).toByte()
            }
            offset += count
        }
        return output
    }

    private fun authenticationTag(
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
        cipherText: ByteArray,
    ): ByteArray {
        val hashSubkey = encryptBlock(key, ByteArray(BLOCK_SIZE_BYTES))
        val ghash = ghash(hashSubkey, associatedData, cipherText)
        val mask = encryptBlock(key, initialCounter(nonce))
        return ByteArray(BLOCK_SIZE_BYTES) { index ->
            (ghash[index].toInt() xor mask[index].toInt()).toByte()
        }
    }

    private fun ghash(
        hashSubkey: ByteArray,
        associatedData: ByteArray,
        cipherText: ByteArray,
    ): ByteArray {
        var value = ByteArray(BLOCK_SIZE_BYTES)
        associatedData.forEachBlock { block ->
            value = multiply(value.xorBlock(block), hashSubkey)
        }
        cipherText.forEachBlock { block ->
            value = multiply(value.xorBlock(block), hashSubkey)
        }
        return multiply(
            value.xorBlock(associatedData.size.toBitLengthBlock(cipherText.size)),
            hashSubkey,
        )
    }

    private inline fun ByteArray.forEachBlock(block: (ByteArray) -> Unit) {
        var offset = 0
        while (offset < size) {
            val item = ByteArray(BLOCK_SIZE_BYTES)
            val count = min(BLOCK_SIZE_BYTES, size - offset)
            copyInto(item, destinationOffset = 0, startIndex = offset, endIndex = offset + count)
            block(item)
            offset += count
        }
    }

    private fun multiply(left: ByteArray, right: ByteArray): ByteArray {
        val result = ByteArray(BLOCK_SIZE_BYTES)
        val value = right.copyOf()
        for (bitIndex in 0 until BLOCK_SIZE_BITS) {
            if (left.bitAt(bitIndex) == 1) {
                xorInto(result, value)
            }
            val lsbSet = (value[BLOCK_SIZE_BYTES - 1].toInt() and 1) == 1
            shiftRightOne(value)
            if (lsbSet) {
                value[0] = (value[0].toInt() xor REDUCTION_POLYNOMIAL).toByte()
            }
        }
        return result
    }

    private fun ByteArray.bitAt(bitIndex: Int): Int =
        (this[bitIndex / 8].toInt() ushr (7 - bitIndex % 8)) and 1

    private fun shiftRightOne(bytes: ByteArray) {
        var carry = 0
        for (index in bytes.indices) {
            val value = bytes[index].toInt() and 0xff
            bytes[index] = ((value ushr 1) or carry).toByte()
            carry = (value and 1) shl 7
        }
    }

    private fun xorInto(target: ByteArray, source: ByteArray) {
        for (index in target.indices) {
            target[index] = (target[index].toInt() xor source[index].toInt()).toByte()
        }
    }

    private fun ByteArray.xorBlock(other: ByteArray): ByteArray =
        ByteArray(BLOCK_SIZE_BYTES) { index ->
            (this[index].toInt() xor other[index].toInt()).toByte()
        }

    private fun Int.toBitLengthBlock(cipherTextSize: Int): ByteArray {
        val block = ByteArray(BLOCK_SIZE_BYTES)
        putLong(block, offset = 0, value = toLong() * 8L)
        putLong(block, offset = 8, value = cipherTextSize.toLong() * 8L)
        return block
    }

    private fun putLong(target: ByteArray, offset: Int, value: Long) {
        for (index in 0 until 8) {
            target[offset + index] = (value ushr ((7 - index) * 8)).toByte()
        }
    }

    private fun encryptBlock(key: ByteArray, block: ByteArray): ByteArray {
        val output = block.copyOf()
        AES(key).encrypt(output, offset = 0, len = output.size)
        return output
    }

    private fun initialCounter(nonce: ByteArray): ByteArray =
        nonce + byteArrayOf(0, 0, 0, 1)

    private fun incrementCounter(counter: ByteArray) {
        for (index in counter.lastIndex downTo counter.size - 4) {
            counter[index] = (counter[index] + 1).toByte()
            if (counter[index].toInt() != 0) break
        }
    }

    private fun constantTimeEquals(left: ByteArray, right: ByteArray): Boolean {
        var difference = left.size xor right.size
        val count = min(left.size, right.size)
        for (index in 0 until count) {
            difference = difference or (left[index].toInt() xor right[index].toInt())
        }
        return difference == 0
    }

    const val KEY_SIZE_BYTES = 32
    const val NONCE_SIZE_BYTES = 12
    const val TAG_SIZE_BYTES = 16
    private const val BLOCK_SIZE_BYTES = 16
    private const val BLOCK_SIZE_BITS = BLOCK_SIZE_BYTES * 8
    private const val REDUCTION_POLYNOMIAL = 0xe1
}
