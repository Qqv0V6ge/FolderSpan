@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.folderspan.service.http.tls

import strings.AppStrings

import com.folderspan.utils.PathUtils
import kotlinx.cinterop.*
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.CoreCrypto.*
import platform.CoreFoundation.*
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Security.*
import platform.posix.O_RDONLY
import platform.posix.arc4random_buf
import platform.posix.close
import platform.posix.errno
import platform.posix.fsync
import platform.posix.open
import platform.posix.size_tVar
import platform.posix.strerror

internal object DeviceTlsIdentityFileStore {
    private val fileSystem = FileSystem.SYSTEM
    private val fileManager = NSFileManager.defaultManager
    private val wrappingKeyStore = IosTlsIdentityWrappingKeyStore()

    fun readIdentityPayload(): ByteArray? {
        return defaultStore().readIdentityPayload()
    }

    fun writeIdentityPayload(payload: ByteArray) {
        defaultStore().writeIdentityPayload(payload)
    }

    private fun defaultStore(): IosTlsIdentityFileStore {
        val directory = PathUtils.getAppPath().trimEnd('/') + "/Library/Application Support/FolderSpan/tls-identity"
        return IosTlsIdentityFileStore(
            directory = directory,
            wrappingKey = wrappingKeyStore.getOrCreateKey(),
        )
    }

    internal fun ensureDirectory(path: String) {
        if (fileManager.fileExistsAtPath(path)) {
            if (!fileSystem.metadata(path.toPath()).isDirectory) {
                error("iOS TLS 身份存储路径不是目录: $path")
            }
            return
        }
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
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
        if (fileSystem.metadataOrNull(path.toPath())?.isDirectory != true) {
            error("创建 iOS TLS 身份存储目录后校验失败: $path")
        }
    }

    internal fun fileExists(path: String): Boolean {
        return fileManager.fileExistsAtPath(path)
    }

    internal fun readFile(path: String): ByteArray {
        return fileSystem.source(path.toPath()).buffer().use { source ->
            source.readByteArray()
        }
    }

    internal fun listFileNames(path: String): List<String> {
        val directory = path.toPath()
        if (fileSystem.metadataOrNull(directory)?.isDirectory != true) return emptyList()
        return fileSystem.list(directory).map { child -> child.name }
    }

    internal fun writeNewFile(path: String, bytes: ByteArray) {
        fileSystem.openReadWrite(
            file = path.toPath(),
            mustCreate = true,
            mustExist = false,
        ).use { handle ->
            handle.write(
                fileOffset = 0L,
                array = bytes,
                arrayOffset = 0,
                byteCount = bytes.size,
            )
            handle.flush()
        }
    }

    internal fun replaceFileAtomically(source: String, destination: String) {
        fileSystem.atomicMove(source.toPath(), destination.toPath())
    }

    internal fun syncFile(path: String) {
        val descriptor = open(path, O_RDONLY)
        if (descriptor < 0) {
            val errorCode = errno
            error("打开 iOS TLS 身份临时文件以同步失败: ${posixErrorMessage(errorCode)}")
        }
        val syncResult = fsync(descriptor)
        val syncErrorCode = if (syncResult == 0) 0 else errno
        val closeResult = close(descriptor)
        val closeErrorCode = if (closeResult == 0) 0 else errno
        if (syncResult != 0) {
            val closeFailure = if (closeResult == 0) {
                ""
            } else {
                AppStrings.ui_close_file_descriptor_also_failed_arg0.format(arg0 = (posixErrorMessage(closeErrorCode)).toString())
            }
            error("同步 iOS TLS 身份临时文件失败: ${posixErrorMessage(syncErrorCode)}$closeFailure")
        }
        if (closeResult != 0) {
            error("关闭 iOS TLS 身份临时文件描述符失败: ${posixErrorMessage(closeErrorCode)}")
        }
    }

    internal fun deleteFileIfExists(path: String) {
        fileSystem.delete(path.toPath(), mustExist = false)
    }

    private fun posixErrorMessage(errorCode: Int): String {
        return strerror(errorCode)?.toKString() ?: "errno=$errorCode"
    }
}

internal interface IosTlsIdentityKeychainOperations {
    fun read(service: String, account: String): ByteArray?
    fun addIfAbsent(service: String, account: String, value: ByteArray): Boolean
    fun delete(service: String, account: String)
}

internal class IosTlsIdentityWrappingKeyStore(
    private val keychainOperations: IosTlsIdentityKeychainOperations =
        SystemIosTlsIdentityKeychainOperations,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom(),
    private val service: String = DEFAULT_KEYCHAIN_SERVICE,
    private val account: String = DEFAULT_KEYCHAIN_ACCOUNT,
) {
    fun getOrCreateKey(): ByteArray {
        repeat(KEYCHAIN_CREATE_ATTEMPTS) {
            val existing = keychainOperations.read(service, account)
            if (existing != null) {
                if (existing.size == WRAPPING_KEY_SIZE_BYTES) return existing.copyOf()
                keychainOperations.delete(service, account)
            }

            val generated = random.nextBytes(WRAPPING_KEY_SIZE_BYTES)
            check(generated.size == WRAPPING_KEY_SIZE_BYTES) {
                "iOS TLS wrapping key generator returned an invalid length"
            }
            if (
                keychainOperations.addIfAbsent(
                    service = service,
                    account = account,
                    value = generated,
                )
            ) {
                return generated.copyOf()
            }
        }

        val winner = keychainOperations.read(service, account)
        check(winner?.size == WRAPPING_KEY_SIZE_BYTES) {
            "无法读取或创建 iOS TLS Keychain 安装密钥"
        }
        return winner.copyOf()
    }
}

private object SystemIosTlsIdentityKeychainOperations : IosTlsIdentityKeychainOperations {
    override fun read(service: String, account: String): ByteArray? {
        return withKeychainQuery(service, account) { query ->
            CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionarySetValue(query, kSecMatchLimit, kSecMatchLimitOne)
            memScoped {
                val result = alloc<CFTypeRefVar>()
                result.value = null
                when (val status = SecItemCopyMatching(query, result.ptr)) {
                    errSecSuccess -> {
                        val value = result.value
                            ?: error("iOS TLS Keychain 返回了空密钥")
                        try {
                            check(CFGetTypeID(value) == CFDataGetTypeID()) {
                                "iOS TLS Keychain 返回了非数据密钥"
                            }
                            val data: CFDataRef = value.reinterpret()
                            val length = CFDataGetLength(data).toInt()
                            val bytes = CFDataGetBytePtr(data)
                            check(length == 0 || bytes != null) {
                                "iOS TLS Keychain 密钥数据不可读"
                            }
                            ByteArray(length) { index -> bytes!![index].toByte() }
                        } finally {
                            CFRelease(value)
                        }
                    }

                    errSecItemNotFound -> null
                    else -> keychainError("读取", status)
                }
            }
        }
    }

    override fun addIfAbsent(
        service: String,
        account: String,
        value: ByteArray,
    ): Boolean {
        return value.usePinned { pinned ->
            val data = CFDataCreate(
                allocator = null,
                bytes = if (value.isEmpty()) null else pinned.addressOf(0).reinterpret(),
                length = value.size.toLong(),
            ) ?: error("无法创建 iOS TLS Keychain 密钥数据")
            try {
                withKeychainQuery(service, account) { query ->
                    CFDictionarySetValue(query, kSecValueData, data)
                    CFDictionarySetValue(
                        query,
                        kSecAttrAccessible,
                        kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                    )
                    when (val status = SecItemAdd(query, null)) {
                        errSecSuccess -> true
                        errSecDuplicateItem -> false
                        else -> keychainError("创建", status)
                    }
                }
            } finally {
                CFRelease(data)
            }
        }
    }

    override fun delete(service: String, account: String) {
        withKeychainQuery(service, account) { query ->
            when (val status = SecItemDelete(query)) {
                errSecSuccess, errSecItemNotFound -> Unit
                else -> keychainError("删除损坏的", status)
            }
        }
    }

    private inline fun <T> withKeychainQuery(
        service: String,
        account: String,
        block: (CFMutableDictionaryRef) -> T,
    ): T {
        val query = CFDictionaryCreateMutable(
            allocator = null,
            capacity = 0L,
            keyCallBacks = kCFTypeDictionaryKeyCallBacks.ptr,
            valueCallBacks = kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: error("无法创建 iOS TLS Keychain 查询")
        try {
            val serviceValue = CFStringCreateWithCString(
                alloc = null,
                cStr = service,
                encoding = kCFStringEncodingUTF8,
            ) ?: error("无法创建 iOS TLS Keychain service")
            try {
                val accountValue = CFStringCreateWithCString(
                    alloc = null,
                    cStr = account,
                    encoding = kCFStringEncodingUTF8,
                ) ?: error("无法创建 iOS TLS Keychain account")
                try {
                    CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
                    CFDictionarySetValue(query, kSecAttrService, serviceValue)
                    CFDictionarySetValue(query, kSecAttrAccount, accountValue)
                    return block(query)
                } finally {
                    CFRelease(accountValue)
                }
            } finally {
                CFRelease(serviceValue)
            }
        } finally {
            CFRelease(query)
        }
    }

    private fun keychainError(action: String, status: Int): Nothing {
        error("$action iOS TLS Keychain 安装密钥失败: OSStatus=$status")
    }
}

internal interface IosTlsIdentityFileOperations {
    fun ensureDirectory(path: String)
    fun fileExists(path: String): Boolean
    fun readFile(path: String): ByteArray
    fun listFileNames(path: String): List<String>
    fun writeNewFile(path: String, bytes: ByteArray)
    fun syncFile(path: String)
    fun replaceFileAtomically(source: String, destination: String)
    fun deleteFileIfExists(path: String)
}

private object SystemIosTlsIdentityFileOperations : IosTlsIdentityFileOperations {
    override fun ensureDirectory(path: String) = DeviceTlsIdentityFileStore.ensureDirectory(path)

    override fun fileExists(path: String): Boolean = DeviceTlsIdentityFileStore.fileExists(path)

    override fun readFile(path: String): ByteArray = DeviceTlsIdentityFileStore.readFile(path)

    override fun listFileNames(path: String): List<String> {
        return DeviceTlsIdentityFileStore.listFileNames(path)
    }

    override fun writeNewFile(path: String, bytes: ByteArray) {
        DeviceTlsIdentityFileStore.writeNewFile(path, bytes)
    }

    override fun syncFile(path: String) {
        DeviceTlsIdentityFileStore.syncFile(path)
    }

    override fun replaceFileAtomically(source: String, destination: String) {
        DeviceTlsIdentityFileStore.replaceFileAtomically(source, destination)
    }

    override fun deleteFileIfExists(path: String) {
        DeviceTlsIdentityFileStore.deleteFileIfExists(path)
    }
}

internal class IosTlsIdentityFileStore(
    private val directory: String,
    wrappingKey: ByteArray,
    private val random: TlsIdentityStorageRandom = SecureTlsIdentityStorageRandom(),
    private val fileOperations: IosTlsIdentityFileOperations = SystemIosTlsIdentityFileOperations,
) {
    private val cipher = AesCbcTlsIdentitySegmentCipher(wrappingKey)

    fun readIdentityPayload(): ByteArray? {
        purgeLegacyIdentityFiles()
        val path = identityFilePath()
        if (!fileOperations.fileExists(path)) return null
        return SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(
            fileOperations.readFile(path),
            cipher
        ) ?: throw IllegalStateException("iOS TLS 身份文件无效或已损坏")
    }

    fun writeIdentityPayload(payload: ByteArray) {
        fileOperations.ensureDirectory(directory)
        purgeLegacyIdentityFiles()
        val encoded = SegmentedTlsIdentityContainer.encodeIdentityPayload(payload, cipher, random)
        val destinationPath = identityFilePath()
        val temporaryPath = temporaryIdentityFilePath()
        try {
            fileOperations.writeNewFile(temporaryPath, encoded)
            fileOperations.syncFile(temporaryPath)
            verifyTemporaryPayload(temporaryPath, payload)
            fileOperations.replaceFileAtomically(temporaryPath, destinationPath)
        } catch (error: Throwable) {
            rethrowAfterTemporaryFileCleanup(temporaryPath, error)
        }
    }

    internal fun identityFileName(): String {
        return IDENTITY_KEY_ID.encodeToByteArray().sha256().toHex() + IDENTITY_FILE_SUFFIX
    }

    private fun identityFilePath(): String {
        return directory.trimEnd('/') + "/" + identityFileName()
    }

    private fun temporaryIdentityFilePath(): String {
        val randomSuffix = random.nextBytes(TEMPORARY_FILE_RANDOM_BYTES).toHex()
        return directory.trimEnd('/') + "/." + identityFileName() + ".$randomSuffix.tmp"
    }

    private fun purgeLegacyIdentityFiles() {
        val activeFileName = identityFileName()
        fileOperations.listFileNames(directory)
            .filter { fileName ->
                fileName.endsWith(IDENTITY_FILE_SUFFIX, ignoreCase = true) &&
                    fileName != activeFileName
            }
            .forEach { legacyFileName ->
                fileOperations.deleteFileIfExists(
                    directory.trimEnd('/') + "/" + legacyFileName,
                )
            }
    }

    private fun verifyTemporaryPayload(path: String, expectedPayload: ByteArray) {
        val actualPayload = SegmentedTlsIdentityContainer.decodeIdentityPayloadOrNull(
            fileOperations.readFile(path),
            cipher,
        ) ?: throw IllegalStateException("写入后的 iOS TLS 身份文件校验失败")
        if (!expectedPayload.contentEquals(actualPayload)) {
            throw IllegalStateException("写入后的 iOS TLS 身份内容不一致")
        }
    }

    private fun rethrowAfterTemporaryFileCleanup(path: String, writeError: Throwable): Nothing {
        try {
            fileOperations.deleteFileIfExists(path)
        } catch (cleanupError: Throwable) {
            throw IllegalStateException(
                "iOS TLS 身份写入失败，且无法清理临时文件: ${cleanupError.message}",
                writeError,
            )
        }
        throw writeError
    }
}

private class AesCbcTlsIdentitySegmentCipher(wrappingKey: ByteArray) : TlsIdentitySegmentCipher {
    override val ivSize: Int = 16
    private val key: ByteArray

    init {
        require(wrappingKey.size == WRAPPING_KEY_SIZE_BYTES) {
            "TLS identity wrapping key must be 256 bits"
        }
        key = wrappingKey.copyOf()
    }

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
                digestPinned.addressOf(0).reinterpret()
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

private const val DEFAULT_KEYCHAIN_SERVICE = "com.folderspan.security"
private const val DEFAULT_KEYCHAIN_ACCOUNT = "device-tls-identity-wrapping-key.v2"
private const val KEYCHAIN_CREATE_ATTEMPTS = 3
private const val WRAPPING_KEY_SIZE_BYTES = 32
private const val IDENTITY_KEY_ID = "com.folderspan.device-tls-identity.v2"
private const val IDENTITY_FILE_SUFFIX = ".fmi"
private const val TEMPORARY_FILE_RANDOM_BYTES = 16
