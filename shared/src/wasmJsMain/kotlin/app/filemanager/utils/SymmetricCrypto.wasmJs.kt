@file:OptIn(ExperimentalEncodingApi::class)

package app.filemanager.utils

import org.khronos.webgl.Uint8Array
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.min
import kotlin.random.Random

@JsModule("crypto-js")
@JsNonModule
private external val CryptoJS: dynamic

actual object SymmetricCrypto : SymmetricCryptoInterface {

    private fun deriveKeyWordArray(): dynamic {
        val utf8Key = CryptoJS.enc.Utf8.parse(CryptoParameters.key)
        val hashed = CryptoJS.SHA256(utf8Key)
        val wordCount = (CryptoParameters.ivSize + 3) / 4
        val truncatedWords = hashed.words.slice(0, wordCount)
        return CryptoJS.lib.WordArray.create(truncatedWords, CryptoParameters.ivSize)
    }

    private fun ByteArray.toWordArray(): dynamic {
        val words = js("[]")
        var index = 0
        while (index < size) {
            var word = 0
            val bytesInWord = min(4, size - index)
            for (offset in 0 until bytesInWord) {
                val byteValue = this[index + offset].toInt() and 0xFF
                word = word or (byteValue shl (24 - offset * 8))
            }
            words.push(word)
            index += 4
        }
        return CryptoJS.lib.WordArray.create(words, size)
    }

    private fun wordArrayToByteArray(wordArray: dynamic): ByteArray {
        val sigBytes = (wordArray.sigBytes as Number).toInt()
        val words = wordArray.words
        val result = ByteArray(sigBytes)
        var byteIndex = 0
        var wordIndex = 0
        while (byteIndex < sigBytes) {
            val word = (words[wordIndex] as Number).toInt()
            for (offset in 0 until 4) {
                if (byteIndex >= sigBytes) break
                val shift = 24 - offset * 8
                result[byteIndex++] = ((word ushr shift) and 0xFF).toByte()
            }
            wordIndex++
        }
        return result
    }

    private fun generateIv(): ByteArray {
        val iv = ByteArray(CryptoParameters.ivSize)
        fillWithSecureRandom(iv)
        return iv
    }

    private fun fillWithSecureRandom(target: ByteArray) {
        val hasGlobal = js("typeof globalThis !== 'undefined'") as Boolean
        val crypto: dynamic = if (hasGlobal) {
            js("globalThis.crypto")
        } else {
            null
        }

        if (crypto != null && crypto.getRandomValues != null) {
            val uintArray = Uint8Array(target.size)
            crypto.getRandomValues(uintArray)
            val uintArrayDynamic = uintArray.asDynamic()
            for (i in target.indices) {
                target[i] = (uintArrayDynamic[i] as Number).toInt().toByte()
            }
            return
        }

        val requireFunc = js("typeof require === 'function' ? require : null")
        if (requireFunc != null) {
            val nodeCrypto = try {
                requireFunc("crypto")
            } catch (_: dynamic) {
                null
            }
            if (nodeCrypto != null && nodeCrypto.randomBytes != null) {
                val buffer = nodeCrypto.randomBytes(target.size)
                for (i in target.indices) {
                    target[i] = (buffer[i] as Number).toInt().toByte()
                }
                return
            }
        }

        Random.nextBytes(target)
    }

    actual override fun encrypt(text: String): String {
        val encrypted = encrypt(text.encodeToByteArray())
        return Base64.encode(encrypted)
    }

    actual override fun decrypt(text: String): String {
        val data = Base64.decode(text)
        return decrypt(data).decodeToString()
    }

    actual override fun encrypt(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data

        val key = deriveKeyWordArray()
        val ivBytes = generateIv()
        val ivWordArray = ivBytes.toWordArray()
        val dataWordArray = data.toWordArray()

        val options = js("{}")
        options.iv = ivWordArray
        options.mode = CryptoJS.mode.CBC
        options.padding = CryptoJS.pad.Pkcs7

        val encrypted = CryptoJS.AES.encrypt(dataWordArray, key, options)
        val cipherBytes = wordArrayToByteArray(encrypted.ciphertext)
        return ivBytes + cipherBytes
    }

    actual override fun decrypt(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        require(data.size > CryptoParameters.ivSize) { "Encrypted payload too short" }

        val ivBytes = data.copyOfRange(0, CryptoParameters.ivSize)
        val payload = data.copyOfRange(CryptoParameters.ivSize, data.size)

        val key = deriveKeyWordArray()
        val ivWordArray = ivBytes.toWordArray()
        val cipherWordArray = payload.toWordArray()

        val options = js("{}")
        options.iv = ivWordArray
        options.mode = CryptoJS.mode.CBC
        options.padding = CryptoJS.pad.Pkcs7

        val cipherParams = js("{}")
        cipherParams.ciphertext = cipherWordArray

        val decrypted = CryptoJS.AES.decrypt(cipherParams, key, options)
        return wordArrayToByteArray(decrypted)
    }
}
