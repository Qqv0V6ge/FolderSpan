@file:OptIn(ExperimentalEncodingApi::class)

package app.filemanager.utils

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random

actual object SymmetricCrypto : SymmetricCryptoInterface {
    private fun keyBytes(): ByteArray {
        val key = CryptoParameters.key
        return if (key.isNotEmpty()) key.encodeToByteArray() else byteArrayOf(0)
    }

    private fun generateIv(): ByteArray {
        val size = CryptoParameters.ivSize.coerceAtLeast(1)
        return ByteArray(size).also { item ->  Random.nextBytes(item) }
    }

    private fun xor(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val out = ByteArray(data.size)
        val keySize = key.size.coerceAtLeast(1)
        val ivSize = iv.size.coerceAtLeast(1)
        for (i in data.indices) {
            val keyByte = key[i % keySize]
            val ivByte = iv[i % ivSize]
            out[i] = (data[i].toInt() xor keyByte.toInt() xor ivByte.toInt()).toByte()
        }
        return out
    }

    actual override fun encrypt(text: String): String {
        return Base64.encode(encrypt(text.encodeToByteArray()))
    }

    actual override fun decrypt(text: String): String {
        val data = Base64.decode(text)
        return decrypt(data).decodeToString()
    }

    actual override fun encrypt(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val key = keyBytes()
        val iv = generateIv()
        val cipher = xor(data, key, iv)
        return iv + cipher
    }

    actual override fun decrypt(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val ivSize = CryptoParameters.ivSize.coerceAtLeast(1)
        if (data.size <= ivSize) return data
        val iv = data.copyOfRange(0, ivSize)
        val payload = data.copyOfRange(ivSize, data.size)
        val key = keyBytes()
        return xor(payload, key, iv)
    }
}
