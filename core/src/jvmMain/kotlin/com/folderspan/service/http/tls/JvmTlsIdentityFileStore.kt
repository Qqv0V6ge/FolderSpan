package com.folderspan.service.http.tls

import com.folderspan.utils.PathUtils
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileAttribute
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object DeviceTlsIdentityFileStore {
    private val appDataDirectory: File by lazy(::resolveAppDataDirectory)
    private val installationKeyStore: JvmTlsIdentityInstallationKeyStore by lazy {
        JvmTlsIdentityInstallationKeyStore(
            keyFile = File(appDataDirectory, INSTALLATION_KEY_RELATIVE_PATH),
        )
    }

    fun readIdentityPayload(): ByteArray? {
        return defaultStore().readIdentityPayload()
    }

    fun writeIdentityPayload(payload: ByteArray) {
        defaultStore().writeIdentityPayload(payload)
    }

    private fun defaultStore(): JvmTlsIdentityFileStore {
        return JvmTlsIdentityFileStore(
            directory = File(appDataDirectory, IDENTITY_DIRECTORY_NAME),
            wrappingKey = installationKeyStore.getOrCreateKey(),
        )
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

internal class JvmTlsIdentityInstallationKeyStore(
    internal val keyFile: File,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom(),
) {
    fun getOrCreateKey(): ByteArray {
        return JvmTlsIdentityInstallationKeyLock.withLock {
            ensurePrivateDirectory(keyFile.parentFile)
            openKeyChannel().use { channel ->
                hardenPermissions(keyFile.toPath(), PRIVATE_FILE_PERMISSIONS)
                channel.lock().use {
                    readValidKeyOrRotate(channel)
                }
            }
        }
    }

    private fun openKeyChannel(): FileChannel {
        val path = keyFile.toPath()
        return try {
            FileChannel.open(
                path,
                KEY_FILE_CREATE_OPTIONS,
                *privateFileAttributes(path),
            )
        } catch (_: FileAlreadyExistsException) {
            rejectUnsafeExistingKeyPath()
            FileChannel.open(path, KEY_FILE_EXISTING_OPTIONS)
        }
    }

    private fun rejectUnsafeExistingKeyPath() {
        val path = keyFile.toPath()
        if (
            Files.exists(path, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException("Desktop TLS 安装密钥路径不是普通文件")
        }
    }

    private fun readValidKeyOrRotate(channel: FileChannel): ByteArray {
        if (channel.size() == WRAPPING_KEY_SIZE_BYTES.toLong()) {
            val key = ByteArray(WRAPPING_KEY_SIZE_BYTES)
            val buffer = ByteBuffer.wrap(key)
            channel.position(0L)
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) {
                    throw IOException("Desktop TLS 安装密钥读取不完整")
                }
            }
            return key
        }

        val generated = random.nextBytes(WRAPPING_KEY_SIZE_BYTES)
        if (generated.size != WRAPPING_KEY_SIZE_BYTES) {
            throw IOException("Desktop TLS 安装密钥生成长度无效")
        }
        channel.truncate(0L)
        channel.position(0L)
        val buffer = ByteBuffer.wrap(generated)
        while (buffer.hasRemaining()) {
            channel.write(buffer)
        }
        channel.force(true)
        return generated.copyOf()
    }
}

internal class JvmTlsIdentityFileStore(
    private val directory: File,
    wrappingKey: ByteArray,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom(),
    private val replaceIdentityFile: (source: File, destination: File) -> Unit = ::replaceAtomically,
) {
    private val cipher = AesGcmTlsIdentitySegmentCipher(wrappingKey)

    fun readIdentityPayload(): ByteArray? {
        purgeLegacyIdentityFiles()
        val file = identityFile()
        val path = file.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Desktop TLS 身份存储路径不是普通文件")
        }
        hardenPermissions(path, PRIVATE_FILE_PERMISSIONS)
        return SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(file.readBytes(), cipher)
            ?: throw IOException("Desktop TLS 身份文件无效或已损坏")
    }

    fun writeIdentityPayload(payload: ByteArray) {
        ensureDirectoryExists()
        purgeLegacyIdentityFiles()
        val file = identityFile()
        val encoded = SegmentedTlsIdentityContainer.encodeIdentityPayload(payload, cipher, random)
        val temporaryFile = createPrivateTemporaryFile(file)

        try {
            FileOutputStream(temporaryFile).use { output ->
                output.write(encoded)
                output.fd.sync()
            }
            verifyEncodedPayload(temporaryFile, payload)
            replaceIdentityFile(temporaryFile, file)
            hardenPermissions(file.toPath(), PRIVATE_FILE_PERMISSIONS)
        } finally {
            if (temporaryFile.exists() && !temporaryFile.delete()) {
                temporaryFile.deleteOnExit()
            }
        }
    }

    internal fun identityFileName(): String {
        return IDENTITY_KEY_ID.encodeToByteArray().sha256().toHex() + IDENTITY_FILE_SUFFIX
    }

    private fun identityFile(): File = File(directory, identityFileName())

    private fun purgeLegacyIdentityFiles() {
        val activeFileName = identityFileName()
        directory.listFiles().orEmpty()
            .filter { candidate ->
                candidate.name.endsWith(IDENTITY_FILE_SUFFIX, ignoreCase = true) &&
                    candidate.name != activeFileName &&
                    (
                        Files.isRegularFile(candidate.toPath(), LinkOption.NOFOLLOW_LINKS) ||
                            Files.isSymbolicLink(candidate.toPath())
                        )
            }
            .forEach { legacyFile ->
                if (!legacyFile.delete()) {
                    throw IOException("无法删除旧版 Desktop TLS 身份文件")
                }
            }
    }

    private fun ensureDirectoryExists() {
        ensurePrivateDirectory(directory)
    }

    private fun createPrivateTemporaryFile(destination: File): File {
        return Files.createTempFile(
            directory.toPath(),
            ".${destination.name}.",
            TEMPORARY_FILE_SUFFIX,
            *privateFileAttributes(directory.toPath()),
        ).also { path ->
            hardenPermissions(path, PRIVATE_FILE_PERMISSIONS)
        }.toFile()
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

private class AesGcmTlsIdentitySegmentCipher(wrappingKey: ByteArray) : TlsIdentitySegmentCipher {
    override val ivSize: Int = GCM_IV_SIZE_BYTES
    private val key: SecretKeySpec

    init {
        require(wrappingKey.size == WRAPPING_KEY_SIZE_BYTES) {
            "TLS identity wrapping key must be 256 bits"
        }
        key = SecretKeySpec(wrappingKey.copyOf(), "AES")
    }

    override fun encrypt(plain: ByteArray, iv: ByteArray): ByteArray {
        return crypt(Cipher.ENCRYPT_MODE, plain, iv)
    }

    override fun decrypt(encrypted: ByteArray, iv: ByteArray): ByteArray {
        return crypt(Cipher.DECRYPT_MODE, encrypted, iv)
    }

    private fun crypt(mode: Int, data: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == ivSize) { "Invalid TLS identity segment IV size" }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(mode, key, GCMParameterSpec(GCM_TAG_SIZE_BITS, iv))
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

private fun ensurePrivateDirectory(directory: File?) {
    if (directory == null) throw IOException("Desktop TLS 私有存储目录无效")
    val path = directory.toPath()
    if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Desktop TLS 私有存储路径不是目录")
        }
    } else {
        Files.createDirectories(path, *privateDirectoryAttributes(path))
    }
    hardenPermissions(path, PRIVATE_DIRECTORY_PERMISSIONS)
}

private fun privateDirectoryAttributes(path: Path): Array<FileAttribute<*>> {
    return if (supportsPosixPermissions(path)) {
        arrayOf(PosixFilePermissions.asFileAttribute(PRIVATE_DIRECTORY_PERMISSIONS))
    } else {
        emptyArray()
    }
}

private fun privateFileAttributes(path: Path): Array<FileAttribute<*>> {
    return if (supportsPosixPermissions(path)) {
        arrayOf(PosixFilePermissions.asFileAttribute(PRIVATE_FILE_PERMISSIONS))
    } else {
        emptyArray()
    }
}

private fun hardenPermissions(path: Path, permissions: Set<PosixFilePermission>) {
    if (supportsPosixPermissions(path)) {
        Files.setPosixFilePermissions(path, permissions)
        return
    }

    val file = path.toFile()
    file.setReadable(false, false)
    file.setWritable(false, false)
    file.setExecutable(false, false)
    file.setReadable(true, true)
    file.setWritable(true, true)
    if (permissions.contains(PosixFilePermission.OWNER_EXECUTE)) {
        file.setExecutable(true, true)
    }
}

private fun supportsPosixPermissions(path: Path): Boolean {
    return path.fileSystem.supportedFileAttributeViews().contains("posix")
}

private object JvmTlsIdentityInstallationKeyLock {
    private val monitor = Any()

    fun <T> withLock(block: () -> T): T = synchronized(monitor, block)
}

private val KEY_FILE_CREATE_OPTIONS: Set<OpenOption> = setOf(
    StandardOpenOption.CREATE_NEW,
    StandardOpenOption.READ,
    StandardOpenOption.WRITE,
    LinkOption.NOFOLLOW_LINKS,
)
private val KEY_FILE_EXISTING_OPTIONS: Set<OpenOption> = setOf(
    StandardOpenOption.READ,
    StandardOpenOption.WRITE,
    LinkOption.NOFOLLOW_LINKS,
)
private val PRIVATE_DIRECTORY_PERMISSIONS: Set<PosixFilePermission> =
    PosixFilePermissions.fromString("rwx------")
private val PRIVATE_FILE_PERMISSIONS: Set<PosixFilePermission> =
    PosixFilePermissions.fromString("rw-------")
private const val INSTALLATION_KEY_RELATIVE_PATH = "security/device-tls-identity-wrapping-key.v2"
private const val IDENTITY_DIRECTORY_NAME = "tls-identity"
private const val IDENTITY_KEY_ID = "com.folderspan.device-tls-identity.v2"
private const val IDENTITY_FILE_SUFFIX = ".fmi"
private const val TEMPORARY_FILE_SUFFIX = ".tmp"
private const val WRAPPING_KEY_SIZE_BYTES = 32
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_IV_SIZE_BYTES = 12
private const val GCM_TAG_SIZE_BITS = 128
