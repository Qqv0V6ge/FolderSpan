package app.filemanager.service.http.tls

import app.filemanager.createSettings
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object DeviceTlsIdentityFileStore {
    fun readIdentityPayload(): ByteArray? {
        return defaultStore().readIdentityPayload()
    }

    fun writeIdentityPayload(payload: ByteArray) {
        defaultStore().writeIdentityPayload(payload)
    }

    private fun defaultStore(): JvmTlsIdentityFileStore {
        val directory = File(resolveAppDataDirectory(), "tls-identity")
        return JvmTlsIdentityFileStore(
            directory = directory,
            keyMaterial = buildStorageKeyMaterial(directory)
        )
    }

    private fun resolveAppDataDirectory(): File {
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
        val home = PathUtils.getHomePath()
        return when {
            osName.contains("mac") -> File(home, "Library/Application Support/FileManager")
            osName.contains("win") -> File(System.getenv("APPDATA") ?: home, "FileManager")
            else -> File(home, ".local/share/FileManager")
        }
    }

    private fun buildStorageKeyMaterial(directory: File): String {
        val deviceId = createSettings().getString(SettingsUtils.KEY_DEVICE_ID, "")
        return listOf(
            STORAGE_SALT,
            deviceId,
            directory.absolutePath
        ).joinToString("|")
    }
}

internal class JvmTlsIdentityFileStore(
    private val directory: File,
    private val keyMaterial: String,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom()
) {
    private val cipher = AesCbcTlsIdentitySegmentCipher(keyMaterial.encodeToByteArray())

    fun readIdentityPayload(): ByteArray? {
        val file = identityFile()
        if (!file.isFile) return null
        return runCatching {
            SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(file.readBytes(), cipher)
        }.getOrNull()
    }

    fun writeIdentityPayload(payload: ByteArray) {
        directory.mkdirs()
        val file = identityFile()
        val encoded = SegmentedTlsIdentityContainer.encodeIdentityPayload(payload, cipher, random)
        file.writeBytes(encoded)
    }

    internal fun identityFileName(): String {
        val encryptedName = cipher.encrypt(FILE_NAME_PLAINTEXT.encodeToByteArray(), ByteArray(cipher.ivSize))
        return encryptedName.toHex() + ".fmi"
    }

    private fun identityFile(): File = File(directory, identityFileName())
}

private class AesCbcTlsIdentitySegmentCipher(keyMaterial: ByteArray) : TlsIdentitySegmentCipher {
    override val ivSize: Int = 16
    private val key = SecretKeySpec(keyMaterial.sha256(), "AES")

    override fun encrypt(plain: ByteArray, iv: ByteArray): ByteArray {
        return crypt(Cipher.ENCRYPT_MODE, plain, iv)
    }

    override fun decrypt(encrypted: ByteArray, iv: ByteArray): ByteArray {
        return crypt(Cipher.DECRYPT_MODE, encrypted, iv)
    }

    private fun crypt(mode: Int, data: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == ivSize) { "Invalid TLS identity segment IV size" }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(mode, key, IvParameterSpec(iv))
        return cipher.doFinal(data)
    }
}

private class SecureTlsIdentityStorageRandom : TlsIdentityStorageRandom {
    private val delegate = SecureRandom()

    override fun nextInt(until: Int): Int {
        require(until > 0) { "Upper bound must be positive" }
        return delegate.nextInt(until)
    }

    override fun nextBytes(size: Int): ByteArray {
        require(size >= 0) { "Size must be non-negative" }
        return ByteArray(size).also(delegate::nextBytes)
    }
}

private fun ByteArray.sha256(): ByteArray {
    return MessageDigest.getInstance("SHA-256").digest(this)
}

private fun ByteArray.toHex(): String {
    return joinToString("") { byte -> "%02X".format(byte) }
}

private const val STORAGE_SALT = "FileManager.DeviceTlsIdentity.FileStore.v1"
private const val FILE_NAME_PLAINTEXT = "FileManager.DeviceTlsIdentity.ActiveIdentityFile.v1"
