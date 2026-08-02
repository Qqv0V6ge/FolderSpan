package com.folderspan.pro.core.datastore

import com.folderspan.utils.PathUtils
import com.russhwolf.settings.Settings
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

actual fun createPlatformAuthSessionStore(settings: Settings): AuthSessionStore =
    createJvmAuthSessionStore(
        rememberedEmailSettings = settings,
        storageDirectory = defaultJvmAuthSessionDirectory(),
    )

internal fun createJvmAuthSessionStore(
    rememberedEmailSettings: Settings,
    storageDirectory: Path,
): AuthSessionStore {
    purgeInsecurePersistedAuthSettings(rememberedEmailSettings)
    return JvmEncryptedAuthSessionStore(
        rememberedEmailSettings = rememberedEmailSettings,
        storageDirectory = storageDirectory,
    )
}

internal class JvmEncryptedAuthSessionStore(
    private val rememberedEmailSettings: Settings,
    private val storageDirectory: Path,
    private val secureRandom: SecureRandom = SecureRandom(),
) : AuthSessionStore {
    private val keyPath = storageDirectory.resolve(AUTH_SESSION_KEY_FILE)
    private val sessionPath = storageDirectory.resolve(AUTH_SESSION_FILE)

    @Synchronized
    override fun load(): AuthSession? {
        if (!Files.exists(sessionPath, LinkOption.NOFOLLOW_LINKS)) return null
        validateRegularFile(sessionPath, MAX_ENCRYPTED_SESSION_BYTES)
        applyOwnerOnlyPermissions(sessionPath, directory = false)
        val encrypted = Files.readAllBytes(sessionPath)
        return runCatching {
            decodeAuthSession(decrypt(encrypted, loadExistingKey()))
        }.getOrNull()
    }

    @Synchronized
    override fun save(session: AuthSession) {
        ensureStorageDirectory()
        val encrypted = encrypt(encodeAuthSession(session), loadOrCreateKey())
        require(encrypted.size <= MAX_ENCRYPTED_SESSION_BYTES) { "encrypted auth session is too large" }
        if (Files.exists(sessionPath, LinkOption.NOFOLLOW_LINKS)) {
            validateRegularFile(sessionPath, MAX_ENCRYPTED_SESSION_BYTES)
        }
        val temporary = Files.createTempFile(storageDirectory, ".auth-session-", ".tmp")
        try {
            Files.write(
                temporary,
                encrypted,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
            applyOwnerOnlyPermissions(temporary, directory = false)
            moveAtomically(temporary, sessionPath)
            applyOwnerOnlyPermissions(sessionPath, directory = false)
        } finally {
            Files.deleteIfExists(temporary)
        }
        session.userEmail
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { rememberedEmailSettings.putString(KEY_REMEMBERED_EMAIL, it) }
    }

    @Synchronized
    override fun clear() {
        if (Files.exists(sessionPath, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(sessionPath) ||
                !Files.isRegularFile(sessionPath, LinkOption.NOFOLLOW_LINKS)
            ) {
                throw SecurityException("auth session storage must be a regular file")
            }
            Files.delete(sessionPath)
        }
        purgeInsecurePersistedAuthSettings(rememberedEmailSettings)
    }

    override fun loadRememberedEmail(): String? =
        rememberedEmailSettings.getStringOrNull(KEY_REMEMBERED_EMAIL)?.takeIf { it.isNotBlank() }

    private fun loadOrCreateKey(): ByteArray {
        ensureStorageDirectory()
        if (Files.exists(keyPath, LinkOption.NOFOLLOW_LINKS)) {
            return loadExistingKey()
        }
        val candidate = ByteArray(AUTH_SESSION_KEY_BYTES).also(secureRandom::nextBytes)
        val temporary = Files.createTempFile(storageDirectory, ".auth-session-key-", ".tmp")
        try {
            Files.write(
                temporary,
                candidate,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
            applyOwnerOnlyPermissions(temporary, directory = false)
            return try {
                Files.move(temporary, keyPath)
                applyOwnerOnlyPermissions(keyPath, directory = false)
                candidate
            } catch (_: FileAlreadyExistsException) {
                loadExistingKey()
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun loadExistingKey(): ByteArray {
        validateRegularFile(keyPath, AUTH_SESSION_KEY_BYTES.toLong())
        applyOwnerOnlyPermissions(keyPath, directory = false)
        return Files.readAllBytes(keyPath).also { key ->
            require(key.size == AUTH_SESSION_KEY_BYTES) { "invalid auth session key" }
        }
    }

    private fun ensureStorageDirectory() {
        Files.createDirectories(storageDirectory)
        if (Files.isSymbolicLink(storageDirectory) ||
            !Files.isDirectory(storageDirectory, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw SecurityException("auth session directory is not a regular directory")
        }
        applyOwnerOnlyPermissions(storageDirectory, directory = true)
    }

    private fun validateRegularFile(path: Path, maxBytes: Long) {
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw SecurityException("auth session storage must be a regular file")
        }
        val size = Files.size(path)
        require(size in 1..maxBytes) { "invalid auth session storage size" }
    }

    private fun encrypt(plainText: ByteArray, key: ByteArray): ByteArray {
        val nonce = ByteArray(GCM_NONCE_BYTES).also(secureRandom::nextBytes)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, AES_ALGORITHM),
            GCMParameterSpec(GCM_TAG_BITS, nonce),
        )
        cipher.updateAAD(AUTH_SESSION_AAD)
        return AUTH_SESSION_MAGIC + nonce + cipher.doFinal(plainText)
    }

    private fun decrypt(payload: ByteArray, key: ByteArray): ByteArray {
        require(payload.size >= AUTH_SESSION_MAGIC.size + GCM_NONCE_BYTES + GCM_TAG_BYTES) {
            "encrypted auth session is truncated"
        }
        require(payload.copyOfRange(0, AUTH_SESSION_MAGIC.size).contentEquals(AUTH_SESSION_MAGIC)) {
            "invalid encrypted auth session header"
        }
        val nonceStart = AUTH_SESSION_MAGIC.size
        val nonceEnd = nonceStart + GCM_NONCE_BYTES
        val nonce = payload.copyOfRange(nonceStart, nonceEnd)
        val cipherText = payload.copyOfRange(nonceEnd, payload.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, AES_ALGORITHM),
            GCMParameterSpec(GCM_TAG_BITS, nonce),
        )
        cipher.updateAAD(AUTH_SESSION_AAD)
        return cipher.doFinal(cipherText)
    }
}

private fun defaultJvmAuthSessionDirectory(): Path {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    val home = PathUtils.getHomePath()
    val appDataRoot = when {
        osName.contains("mac") -> Paths.get(home, "Library", "Application Support", "FolderSpan")
        osName.contains("win") -> Paths.get(
            System.getenv("LOCALAPPDATA") ?: System.getenv("APPDATA") ?: home,
            "FolderSpan",
        )
        else -> Paths.get(home, ".local", "share", "FolderSpan")
    }
    return appDataRoot.resolve("auth-session")
}

private fun applyOwnerOnlyPermissions(path: Path, directory: Boolean) {
    val posixPermissions = if (directory) {
        setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
    } else {
        setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )
    }
    try {
        Files.setPosixFilePermissions(path, posixPermissions)
        return
    } catch (_: UnsupportedOperationException) {
        // Fall through to the owner-only java.io.File API on non-POSIX filesystems.
    }

    val file = path.toFile()
    file.setReadable(false, false)
    file.setWritable(false, false)
    file.setExecutable(false, false)
    check(file.setReadable(true, true)) { "failed to restrict auth storage read permissions" }
    check(file.setWritable(true, true)) { "failed to restrict auth storage write permissions" }
    if (directory) {
        check(file.setExecutable(true, true)) { "failed to restrict auth storage directory permissions" }
    }
}

private fun moveAtomically(source: Path, target: Path) {
    try {
        Files.move(
            source,
            target,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
    }
}

private const val AUTH_SESSION_KEY_FILE = "auth-session.key"
private const val AUTH_SESSION_FILE = "auth-session.v1"
private const val AUTH_SESSION_KEY_BYTES = 32
private const val GCM_NONCE_BYTES = 12
private const val GCM_TAG_BYTES = 16
private const val GCM_TAG_BITS = GCM_TAG_BYTES * 8
private const val AES_ALGORITHM = "AES"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val MAX_ENCRYPTED_SESSION_BYTES = 1_048_640L

private val AUTH_SESSION_MAGIC = byteArrayOf(0x46, 0x53, 0x41, 0x31)
private val AUTH_SESSION_AAD = "FolderSpan/AuthSession/v1".encodeToByteArray()
