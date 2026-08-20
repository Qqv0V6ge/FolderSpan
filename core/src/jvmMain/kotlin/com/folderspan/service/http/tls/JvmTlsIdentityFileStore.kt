package com.folderspan.service.http.tls

import com.folderspan.createSettings
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
        val deviceId = createSettings().getString(SettingsUtils.KEY_DEVICE_ID, "")
        return openJvmTlsIdentityFileStore(directory, deviceId)
    }

    private fun resolveAppDataDirectory(): File {
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
        val home = PathUtils.getHomePath()
        return when {
            osName.contains("mac") -> File(home, "Library/Application Support/FolderSpan")
            osName.contains("win") -> File(System.getenv("APPDATA") ?: home, "FolderSpan")
            else -> File(home, ".local/share/FolderSpan")
        }
    }

}

internal fun openJvmTlsIdentityFileStore(
    directory: File,
    deviceId: String,
    random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom(),
    replaceIdentityFile: ((source: File, destination: File) -> Unit)? = null,
): JvmTlsIdentityFileStore {
    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
        throw IOException("无法创建 Desktop TLS 身份存储目录")
    }
    val saltFile = File(directory, TlsIdentityStorageKeyMaterial.ENTROPY_SALT_FILE)
    val saltHex = if (saltFile.isFile) {
        saltFile.readBytes().toHex()
    } else {
        val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
        writeOwnerOnlyFile(saltFile, salt)
        salt.toHex()
    }
    return createJvmTlsIdentityFileStore(
        directory = directory,
        deviceId = deviceId,
        entropySaltHex = saltHex,
        random = random,
        replaceIdentityFile = replaceIdentityFile,
    )
}

private fun createJvmTlsIdentityFileStore(
    directory: File,
    deviceId: String,
    entropySaltHex: String,
    random: TlsIdentityStorageRandom,
    replaceIdentityFile: ((source: File, destination: File) -> Unit)?,
): JvmTlsIdentityFileStore {
    val keyMaterial = TlsIdentityStorageKeyMaterial.build(
        deviceId = deviceId,
        directoryPath = directory.absolutePath,
        entropySaltHex = entropySaltHex,
    )
    return if (replaceIdentityFile == null) {
        JvmTlsIdentityFileStore(directory = directory, keyMaterial = keyMaterial, random = random)
    } else {
        JvmTlsIdentityFileStore(
            directory = directory,
            keyMaterial = keyMaterial,
            random = random,
            replaceIdentityFile = replaceIdentityFile,
        )
    }
}

private fun writeOwnerOnlyFile(file: File, bytes: ByteArray) {
    file.outputStream().use { output ->
        output.write(bytes)
        output.fd.sync()
    }
    runCatching {
        Files.setPosixFilePermissions(
            file.toPath(),
            setOf(
                java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
            ),
        )
    }
}

internal class JvmTlsIdentityFileStore(
    private val directory: File,
    keyMaterial: String,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom(),
    private val replaceIdentityFile: (source: File, destination: File) -> Unit = ::replaceAtomically
) {
    private val cipher = AesCbcTlsIdentitySegmentCipher(keyMaterial.encodeToByteArray())

    fun readIdentityPayload(): ByteArray? {
        val file = identityFile()
        if (!file.isFile) return null
        return SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(file.readBytes(), cipher)
            ?: throw IOException("Desktop TLS 身份文件无效或已损坏")
    }

    fun writeIdentityPayload(payload: ByteArray) {
        ensureDirectoryExists()
        val file = identityFile()
        val encoded = SegmentedTlsIdentityContainer.encodeIdentityPayload(payload, cipher, random)
        val temporaryFile = File.createTempFile(".${file.name}.", TEMPORARY_FILE_SUFFIX, directory)

        try {
            FileOutputStream(temporaryFile).use { output ->
                output.write(encoded)
                output.fd.sync()
            }
            verifyEncodedPayload(temporaryFile, payload)
            replaceIdentityFile(temporaryFile, file)
        } finally {
            if (temporaryFile.exists()) {
                temporaryFile.delete()
            }
        }
    }

    internal fun identityFileName(): String {
        val encryptedName = cipher.encrypt(FILE_NAME_PLAINTEXT.encodeToByteArray(), ByteArray(cipher.ivSize))
        return encryptedName.toHex() + ".fmi"
    }

    private fun identityFile(): File = File(directory, identityFileName())

    private fun ensureDirectoryExists() {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("无法创建 Desktop TLS 身份存储目录")
        }
        if (!directory.isDirectory) {
            throw IOException("Desktop TLS 身份存储路径不是目录")
        }
    }

    private fun verifyEncodedPayload(file: File, expectedPayload: ByteArray) {
        val actualPayload = SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(file.readBytes(), cipher)
            ?: throw IOException("写入后的 Desktop TLS 身份文件校验失败")
        if (!MessageDigest.isEqual(expectedPayload, actualPayload)) {
            throw IOException("写入后的 Desktop TLS 身份内容不一致")
        }
    }
}

private fun replaceAtomically(source: File, destination: File) {
    Files.move(
        source.toPath(),
        destination.toPath(),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING
    )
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

private const val FILE_NAME_PLAINTEXT = "FolderSpan.DeviceTlsIdentity.ActiveIdentityFile.v1"
private const val TEMPORARY_FILE_SUFFIX = ".tmp"
