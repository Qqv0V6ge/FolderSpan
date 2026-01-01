@file:OptIn(ExperimentalEncodingApi::class)

package app.filemanager.utils

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.size_tVar
import kotlinx.cinterop.usePinned
import platform.CommonCrypto.CCAlgorithm
import platform.CommonCrypto.CCOperation
import platform.CommonCrypto.CC_SHA256
import platform.CommonCrypto.CCCrypt
import platform.CommonCrypto.kCCAlgorithmAES
import platform.CommonCrypto.kCCBlockSizeAES128
import platform.CommonCrypto.kCCDecrypt
import platform.CommonCrypto.kCCEncrypt
import platform.CommonCrypto.kCCOptionPKCS7Padding
import platform.CommonCrypto.kCCSuccess
import platform.posix.arc4random_buf

actual object SymmetricCrypto : SymmetricCryptoInterface {

    private fun deriveKeyBytes(): ByteArray {
        val input = CryptoParameters.key.encodeToByteArray()
        val digest = ByteArray(32)
        input.usePinned { inputPinned ->
            digest.usePinned { digestPinned ->
                CC_SHA256(
                    inputPinned.addressOf(0),
                    input.size.convert(),
                    digestPinned.addressOf(0)
                )
            }
        }
        return digest.copyOf(CryptoParameters.ivSize)
    }

    private fun generateIv(): ByteArray {
        val iv = ByteArray(CryptoParameters.ivSize)
        iv.usePinned { pinned ->
            arc4random_buf(pinned.addressOf(0), iv.size.convert())
        }
        return iv
    }

    private fun crypt(data: ByteArray, iv: ByteArray, operation: CCOperation): ByteArray = memScoped {
        val key = deriveKeyBytes()
        val output = ByteArray(data.size + kCCBlockSizeAES128)
        val outputLength = alloc<size_tVar>()
        val status = data.usePinned { dataPinned ->
            key.usePinned { keyPinned ->
                iv.usePinned { ivPinned ->
                    output.usePinned { outPinned ->
                        CCCrypt(
                            operation,
                            kCCAlgorithmAES as CCAlgorithm,
                            kCCOptionPKCS7Padding,
                            keyPinned.addressOf(0),
                            key.size.convert(),
                            ivPinned.addressOf(0),
                            dataPinned.addressOf(0),
                            data.size.convert(),
                            outPinned.addressOf(0),
                            output.size.convert(),
                            outputLength.ptr
                        )
                    }
                }
            }
        }
        if (status != kCCSuccess) {
            throw IllegalStateException("Crypto operation failed: $status")
        }
        output.copyOf(outputLength.value.toInt())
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
        val iv = generateIv()
        val cipher = crypt(data, iv, kCCEncrypt)
        return iv + cipher
    }

    actual override fun decrypt(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        require(data.size > CryptoParameters.ivSize) { "Encrypted payload too short" }
        val iv = data.copyOfRange(0, CryptoParameters.ivSize)
        val payload = data.copyOfRange(CryptoParameters.ivSize, data.size)
        return crypt(payload, iv, kCCDecrypt)
    }
}
