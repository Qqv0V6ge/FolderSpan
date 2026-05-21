@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.filemanager.service.http.tls

import app.filemanager.createSettings
import app.filemanager.utils.PathUtils
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.CoreCrypto.CCOperation
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCBlockSizeAES128
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.posix.arc4random_buf
import platform.posix.size_tVar

internal object DeviceTlsIdentityFileStore {
    private val fileSystem = FileSystem.SYSTEM
    private val fileManager = NSFileManager.defaultManager

    fun readIdentityPayload(): ByteArray? {
        return defaultStore().readIdentityPayload()
    }

    fun writeIdentityPayload(payload: ByteArray) {
        defaultStore().writeIdentityPayload(payload)
    }

    private fun defaultStore(): IosTlsIdentityFileStore {
        val directory = PathUtils.getAppPath().trimEnd('/') + "/Library/Application Support/FileManager/tls-identity"
        return IosTlsIdentityFileStore(
            directory = directory,
            keyMaterial = buildStorageKeyMaterial(directory)
        )
    }

    private fun buildStorageKeyMaterial(directory: String): String {
        val deviceId = createSettings().getString("deviceId", "")
        return listOf(
            STORAGE_SALT,
            deviceId,
            directory
        ).joinToString("|")
    }

    internal fun ensureDirectory(path: String) {
        if (fileManager.fileExistsAtPath(path)) return
        memScoped {
            val error = alloc<kotlinx.cinterop.ObjCObjectVar<NSError?>>()
            val created = fileManager.createDirectoryAtPath(
                path,
                true,
                attributes = null,
                error = error.ptr
            )
            if (!created) {
                error("创建 TLS 身份目录失败: ${error.value?.localizedDescription}")
            }
        }
    }

    internal fun readFile(path: String): ByteArray {
        return fileSystem.source(path.toPath()).buffer().use { source ->
            source.readByteArray()
        }
    }

    internal fun writeFile(path: String, bytes: ByteArray) {
        fileSystem.sink(path.toPath()).buffer().use { sink ->
            sink.write(bytes)
        }
    }
}

internal class IosTlsIdentityFileStore(
    private val directory: String,
    private val keyMaterial: String,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom()
) {
    private val cipher = AesCbcTlsIdentitySegmentCipher(keyMaterial.encodeToByteArray())

    fun readIdentityPayload(): ByteArray? {
        val path = identityFilePath()
        if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return null
        return runCatching {
            SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(
                DeviceTlsIdentityFileStore.readFile(path),
                cipher
            )
        }.getOrNull()
    }

    fun writeIdentityPayload(payload: ByteArray) {
        DeviceTlsIdentityFileStore.ensureDirectory(directory)
        val encoded = SegmentedTlsIdentityContainer.encodeIdentityPayload(payload, cipher, random)
        DeviceTlsIdentityFileStore.writeFile(identityFilePath(), encoded)
    }

    internal fun identityFileName(): String {
        val encryptedName = cipher.encrypt(FILE_NAME_PLAINTEXT.encodeToByteArray(), ByteArray(cipher.ivSize))
        return encryptedName.toHex() + ".fmi"
    }

    private fun identityFilePath(): String {
        return directory.trimEnd('/') + "/" + identityFileName()
    }
}

private class AesCbcTlsIdentitySegmentCipher(keyMaterial: ByteArray) : TlsIdentitySegmentCipher {
    override val ivSize: Int = 16
    private val key = keyMaterial.sha256()

    override fun encrypt(plain: ByteArray, iv: ByteArray): ByteArray {
        return crypt(plain, iv, kCCEncrypt)
    }

    override fun decrypt(encrypted: ByteArray, iv: ByteArray): ByteArray {
        return crypt(encrypted, iv, kCCDecrypt)
    }

    private fun crypt(data: ByteArray, iv: ByteArray, operation: CCOperation): ByteArray = memScoped {
        require(iv.size == ivSize) { "Invalid TLS identity segment IV size" }
        val output = ByteArray(data.size + kCCBlockSizeAES128.toInt())
        val outputLength = alloc<size_tVar>()
        val input = if (data.isEmpty()) ByteArray(1) else data
        val status = input.usePinned { dataPinned ->
            key.usePinned { keyPinned ->
                iv.usePinned { ivPinned ->
                    output.usePinned { outPinned ->
                        CCCrypt(
                            operation,
                            kCCAlgorithmAES,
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
            throw IllegalStateException("TLS identity segment crypto failed: $status")
        }
        output.copyOf(outputLength.value.toInt())
    }
}

private class SecureTlsIdentityStorageRandom : TlsIdentityStorageRandom {
    override fun nextInt(until: Int): Int {
        require(until > 0) { "Upper bound must be positive" }
        return (arc4randomUInt() % until.toUInt()).toInt()
    }

    override fun nextBytes(size: Int): ByteArray {
        require(size >= 0) { "Size must be non-negative" }
        return ByteArray(size).also { bytes ->
            if (bytes.isNotEmpty()) {
                bytes.usePinned { pinned ->
                    arc4random_buf(pinned.addressOf(0), bytes.size.convert())
                }
            }
        }
    }

    private fun arc4randomUInt(): UInt {
        val bytes = nextBytes(4)
        return ((bytes[0].toUInt() and 0xFFu) shl 24) or
            ((bytes[1].toUInt() and 0xFFu) shl 16) or
            ((bytes[2].toUInt() and 0xFFu) shl 8) or
            (bytes[3].toUInt() and 0xFFu)
    }
}

private fun ByteArray.sha256(): ByteArray {
    val digest = ByteArray(32)
    if (isEmpty()) return digest
    usePinned { inputPinned ->
        digest.usePinned { digestPinned ->
            CC_SHA256(
                inputPinned.addressOf(0),
                size.convert(),
                digestPinned.addressOf(0).reinterpret<UByteVar>()
            )
        }
    }
    return digest
}

private fun ByteArray.toHex(): String {
    return joinToString("") { byte ->
        (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
    }
}

private const val STORAGE_SALT = "FileManager.DeviceTlsIdentity.FileStore.v1"
private const val FILE_NAME_PLAINTEXT = "FileManager.DeviceTlsIdentity.ActiveIdentityFile.v1"
