package com.folderspan.service.http.tls

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.folderspan.androidContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object DeviceTlsIdentityFileStore {
    fun readIdentityPayload(): ByteArray? {
        return defaultStore().readIdentityPayload()
    }

    fun writeIdentityPayload(payload: ByteArray) {
        defaultStore().writeIdentityPayload(payload)
    }

    private fun defaultStore(): AndroidTlsIdentityFileStore {
        val directory = File(androidContext().filesDir, "tls-identity")
        return AndroidTlsIdentityFileStore(
            directory = directory,
            cipher = AndroidKeystoreTlsIdentitySegmentCipher(ANDROID_KEYSTORE_ALIAS),
        )
    }
}

internal class AndroidTlsIdentityFileStore(
    private val directory: File,
    private val cipher: TlsIdentitySegmentCipher,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom(),
) {
    fun readIdentityPayload(): ByteArray? {
        purgeLegacyIdentityFiles()
        val file = identityFile()
        if (!file.isFile) return null
        return SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(file.readBytes(), cipher)
            ?: throw IOException("Android TLS 身份文件无效或已损坏")
    }

    fun writeIdentityPayload(payload: ByteArray) {
        ensureDirectoryExists()
        purgeLegacyIdentityFiles()
        val file = identityFile()
        val encoded = SegmentedTlsIdentityContainer.encodeIdentityPayload(payload, cipher, random)
        val temporaryFile = File.createTempFile(".${file.name}.", TEMPORARY_FILE_SUFFIX, directory)

        try {
            FileOutputStream(temporaryFile).use { output ->
                output.write(encoded)
                output.fd.sync()
            }
            verifyEncodedPayload(temporaryFile, payload)
            replaceAtomically(temporaryFile, file)
        } finally {
            if (temporaryFile.exists() && !temporaryFile.delete()) {
                temporaryFile.deleteOnExit()
            }
        }
    }

    internal fun identityFileName(): String {
        return ANDROID_KEYSTORE_ALIAS.encodeToByteArray().sha256().toHex() + IDENTITY_FILE_SUFFIX
    }

    private fun identityFile(): File = File(directory, identityFileName())

    private fun purgeLegacyIdentityFiles() {
        val activeFileName = identityFileName()
        directory.listFiles().orEmpty()
            .filter { file ->
                file.isFile &&
                    file.name.endsWith(IDENTITY_FILE_SUFFIX, ignoreCase = true) &&
                    file.name != activeFileName
            }
            .forEach { legacyFile ->
                if (!legacyFile.delete()) {
                    throw IOException("无法删除旧版 Android TLS 身份文件")
                }
            }
    }

    private fun ensureDirectoryExists() {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("无法创建 Android TLS 身份存储目录")
        }
        if (!directory.isDirectory) {
            throw IOException("Android TLS 身份存储路径不是目录")
        }
    }

    private fun verifyEncodedPayload(file: File, expectedPayload: ByteArray) {
        val actualPayload = SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(file.readBytes(), cipher)
            ?: throw IOException("写入后的 Android TLS 身份文件校验失败")
        if (!MessageDigest.isEqual(expectedPayload, actualPayload)) {
            throw IOException("写入后的 Android TLS 身份内容不一致")
        }
    }

    private fun replaceAtomically(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}

private class AndroidKeystoreTlsIdentitySegmentCipher(
    private val alias: String,
) : TlsIdentitySegmentCipher {
    override val ivSize: Int = GCM_IV_SIZE_BYTES

    override fun encrypt(plain: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == ivSize) { "Invalid TLS identity segment IV size" }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, AndroidTlsIdentityKeyProvider.getOrCreate(alias))
        val generatedIv = cipher.iv
        check(generatedIv.size == ivSize) { "Unexpected Android Keystore GCM IV size" }
        generatedIv.copyInto(iv)
        return cipher.doFinal(plain)
    }

    override fun decrypt(encrypted: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == ivSize) { "Invalid TLS identity segment IV size" }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            AndroidTlsIdentityKeyProvider.getOrCreate(alias),
            GCMParameterSpec(GCM_TAG_SIZE_BITS, iv),
        )
        return cipher.doFinal(encrypted)
    }
}

private object AndroidTlsIdentityKeyProvider {
    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
    }

    @Synchronized
    fun getOrCreate(alias: String): SecretKey {
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE_PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setKeySize(AES_KEY_SIZE_BITS)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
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

private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val ANDROID_KEYSTORE_ALIAS = "com.folderspan.device-tls-identity.v2"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val AES_KEY_SIZE_BITS = 256
private const val GCM_IV_SIZE_BYTES = 12
private const val GCM_TAG_SIZE_BITS = 128
private const val IDENTITY_FILE_SUFFIX = ".fmi"
private const val TEMPORARY_FILE_SUFFIX = ".tmp"
