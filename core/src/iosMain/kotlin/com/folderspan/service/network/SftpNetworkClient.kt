@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.folderspan.service.network

import strings.AppStrings

import com.folderspan.data.main.network.*
import com.folderspan.security.NormalizedRemoteEndpoint
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.SftpCredentialReleaseGate
import com.folderspan.security.SftpTrustPolicy
import com.folderspan.utils.IosSecurityScopeStore
import com.folderspan.utils.LogKit
import com.folderspan.utils.NetworkHostUtils
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.refTo
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.libssh2.LIBSSH2_FXF_CREAT
import platform.libssh2.LIBSSH2_FXF_READ
import platform.libssh2.LIBSSH2_FXF_TRUNC
import platform.libssh2.LIBSSH2_FXF_WRITE
import platform.libssh2.LIBSSH2_KNOWNHOST_CHECK_MATCH
import platform.libssh2.LIBSSH2_KNOWNHOST_FILE_OPENSSH
import platform.libssh2.LIBSSH2_KNOWNHOST_KEYENC_RAW
import platform.libssh2.LIBSSH2_KNOWNHOST_TYPE_PLAIN
import platform.libssh2.LIBSSH2_SESSION
import platform.libssh2.LIBSSH2_SFTP
import platform.libssh2.LIBSSH2_SFTP_ATTRIBUTES
import platform.libssh2.LIBSSH2_SFTP_ATTR_ACMODTIME
import platform.libssh2.LIBSSH2_SFTP_ATTR_SIZE
import platform.libssh2.LIBSSH2_SFTP_OPENDIR
import platform.libssh2.LIBSSH2_SFTP_OPENFILE
import platform.libssh2.LIBSSH2_SFTP_RENAME_OVERWRITE
import platform.libssh2.LIBSSH2_SFTP_S_IFDIR
import platform.libssh2.LIBSSH2_SFTP_S_IFMT
import platform.libssh2.libssh2_exit
import platform.libssh2.libssh2_init
import platform.libssh2.libssh2_knownhost_checkp
import platform.libssh2.libssh2_knownhost_free
import platform.libssh2.libssh2_knownhost_init
import platform.libssh2.libssh2_knownhost_readfile
import platform.libssh2.libssh2_session_disconnect_ex
import platform.libssh2.libssh2_session_free
import platform.libssh2.libssh2_session_handshake
import platform.libssh2.libssh2_session_hostkey
import platform.libssh2.libssh2_session_init_ex
import platform.libssh2.libssh2_session_last_error
import platform.libssh2.libssh2_session_set_blocking
import platform.libssh2.libssh2_session_set_timeout
import platform.libssh2.libssh2_sftp_close_handle
import platform.libssh2.libssh2_sftp_init
import platform.libssh2.libssh2_sftp_mkdir_ex
import platform.libssh2.libssh2_sftp_open_ex
import platform.libssh2.libssh2_sftp_read
import platform.libssh2.libssh2_sftp_readdir_ex
import platform.libssh2.libssh2_sftp_rename_ex
import platform.libssh2.libssh2_sftp_rmdir_ex
import platform.libssh2.libssh2_sftp_shutdown
import platform.libssh2.libssh2_sftp_unlink_ex
import platform.libssh2.libssh2_sftp_write
import platform.libssh2.libssh2_userauth_password_ex
import platform.libssh2.libssh2_userauth_publickey_fromfile_ex
import platform.posix.*
import kotlin.Boolean
import kotlin.ByteArray
import kotlin.Exception
import kotlin.IllegalStateException
import kotlin.Int
import kotlin.Long
import kotlin.OptIn
import kotlin.Result
import kotlin.String
import kotlin.Unit
import kotlin.let
import kotlin.text.contains
import kotlin.text.encodeToByteArray
import kotlin.text.endsWith
import kotlin.text.isBlank
import kotlin.text.isNotBlank
import kotlin.text.replace
import kotlin.text.startsWith
import kotlin.text.trim
import kotlin.toUInt
import kotlin.toULong

internal fun decodeSftpEntryName(
    buffer: CPointer<ByteVar>,
    returnedLength: Int,
    maximumLength: Int,
): String {
    if (returnedLength !in 0..maximumLength) {
        throw SecurityBoundaryException(
            code = "SFTP_NAME_BYTES",
            message = "SFTP entry name exceeds the configured byte limit",
        )
    }
    return buffer.readBytes(returnedLength).decodeToString(throwOnInvalidSequence = true)
}

internal class SftpNetworkClient(private val network: Network) : NetworkClient {
    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        return withSftp { sftp ->
            val target = normalizePath(path)
            val handle = libssh2_sftp_open_ex(
                sftp,
                target,
                target.encodeToByteArray().size.toUInt(),
                0uL,
                0L,
                LIBSSH2_SFTP_OPENDIR
            ) ?: return@withSftp Result.failure(Exception("打开目录失败"))
            val entries = mutableListOf<NetworkFileEntry>()
            memScoped {
                val attrs = alloc<LIBSSH2_SFTP_ATTRIBUTES>()
                val nameBuf = allocArray<ByteVar>(MAX_SFTP_NAME_BYTES)
                val longBuf = allocArray<ByteVar>(MAX_SFTP_NAME_BYTES)
                val bufSize = MAX_SFTP_NAME_BYTES.toULong()
                while (true) {
                    val rc = libssh2_sftp_readdir_ex(
                        handle,
                        nameBuf,
                        bufSize,
                        longBuf,
                        bufSize,
                        attrs.ptr
                    )
                    if (rc <= 0) break
                    val rawName = decodeSftpEntryName(
                        buffer = nameBuf,
                        returnedLength = rc.toInt(),
                        maximumLength = MAX_SFTP_NAME_BYTES,
                    )
                    if (rawName == "." || rawName == "..") continue
                    val name = requireSafeNetworkEntryName(rawName)
                    if (entries.size >= NetworkSecurityDefaults.networkWork.maxParsedItems) {
                        throw SecurityBoundaryException(
                            code = "PARSED_ITEMS",
                            message = "SFTP directory listing exceeds the configured item limit",
                        )
                    }
                    val isDir = (attrs.permissions.toInt() and LIBSSH2_SFTP_S_IFMT) == LIBSSH2_SFTP_S_IFDIR
                    val size = if (isDir) {
                        -1L
                    } else if (attrs.flags.toInt() and LIBSSH2_SFTP_ATTR_SIZE != 0) {
                        attrs.filesize.toLong()
                    } else {
                        0L
                    }
                    val modified = if (attrs.flags.toInt() and LIBSSH2_SFTP_ATTR_ACMODTIME != 0) {
                        attrs.mtime.toLong() * 1000
                    } else {
                        0L
                    }
                    entries.add(
                        NetworkFileEntry(
                            name = name,
                            path = joinPath(path, name),
                            isDirectory = isDir,
                            size = size,
                            createdDate = modified,
                            updatedDate = modified,
                            isHidden = name.startsWith(".")
                        )
                    )
                }
            }
            libssh2_sftp_close_handle(handle)
            LogKit.i(AppStrings.ui_sftp_list_arg0_count_arg1.format(arg0 = (target).toString(), arg1 = (entries.size).toString()))
            Result.success(entries)
        }
    }

    override suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return withSftp { sftp ->
            IosSecurityScopeStore.withSecurityScopeIfNeeded(localPath) {
                val normalized = normalizePath(remotePath)
                val handle = libssh2_sftp_open_ex(
                    sftp,
                    normalized,
                    normalized.encodeToByteArray().size.toUInt(),
                    LIBSSH2_FXF_READ.toULong(),
                    0L,
                    LIBSSH2_SFTP_OPENFILE
                ) ?: return@withSecurityScopeIfNeeded Result.failure(Exception("打开远程文件失败"))
                val fd = open(localPath, O_WRONLY or O_CREAT or O_TRUNC, 420)
                if (fd < 0) {
                    libssh2_sftp_close_handle(handle)
                    return@withSecurityScopeIfNeeded Result.failure(posixError(AppStrings.ui_unable_create_local_file))
                }
                val buffer = ByteArray(8192)
                var doneBytes = 0L
                try {
                    while (true) {
                        val readCount = libssh2_sftp_read(
                            handle,
                            buffer.refTo(0),
                            buffer.size.toULong()
                        )
                        if (readCount == 0L) break
                        if (readCount < 0L) {
                            return@withSecurityScopeIfNeeded Result.failure(Exception("SFTP 下载失败"))
                        }
                        var offset = 0
                        while (offset < readCount.toInt()) {
                            val written = write(
                                fd,
                                buffer.refTo(offset),
                                (readCount.toInt() - offset).toULong()
                            )
                            if (written <= 0) {
                                return@withSecurityScopeIfNeeded Result.failure(posixError(AppStrings.ui_writing_local_file_failed))
                            }
                            offset += written.toInt()
                        }
                        doneBytes += readCount
                        onProgress(doneBytes, size)
                    }
                } finally {
                    close(fd)
                    libssh2_sftp_close_handle(handle)
                }
                Result.success(true)
            }
        }
    }

    override suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return withSftp { sftp ->
            IosSecurityScopeStore.withSecurityScopeIfNeeded(localPath) {
                val normalized = normalizePath(remotePath)
                val handle = libssh2_sftp_open_ex(
                    sftp,
                    normalized,
                    normalized.encodeToByteArray().size.toUInt(),
                    (LIBSSH2_FXF_WRITE or LIBSSH2_FXF_CREAT or LIBSSH2_FXF_TRUNC).toULong(),
                    0L,
                    LIBSSH2_SFTP_OPENFILE
                ) ?: return@withSecurityScopeIfNeeded Result.failure(Exception("打开远程文件失败"))
                val fd = open(localPath, O_RDONLY)
                if (fd < 0) {
                    libssh2_sftp_close_handle(handle)
                    return@withSecurityScopeIfNeeded Result.failure(posixError(AppStrings.ui_unable_read_local_file))
                }
                val buffer = ByteArray(8192)
                var doneBytes = 0L
                try {
                    while (true) {
                        val readCount = read(fd, buffer.refTo(0), buffer.size.toULong())
                        if (readCount == 0L) break
                        if (readCount < 0L) {
                            return@withSecurityScopeIfNeeded Result.failure(posixError(AppStrings.ui_failed_read_local_file))
                        }
                        var offset = 0
                        while (offset < readCount.toInt()) {
                            val written = libssh2_sftp_write(
                                handle,
                                buffer.refTo(offset),
                                (readCount.toInt() - offset).toULong()
                            )
                            if (written < 0L) {
                                return@withSecurityScopeIfNeeded Result.failure(Exception("SFTP 上传失败"))
                            }
                            runCatching {
                                requirePositiveRemoteUploadWriteProgress("SFTP", written)
                            }.exceptionOrNull()?.let { error ->
                                return@withSecurityScopeIfNeeded Result.failure(error)
                            }
                            offset += written.toInt()
                            doneBytes += written
                            onProgress(doneBytes, size)
                        }
                    }
                } finally {
                    close(fd)
                    libssh2_sftp_close_handle(handle)
                }
                Result.success(true)
            }
        }
    }

    override suspend fun rename(path: String, newPath: String): Result<Boolean> {
        return withSftp { sftp ->
            val source = normalizePath(path)
            val target = normalizePath(newPath)
            val rc = libssh2_sftp_rename_ex(
                sftp,
                source,
                source.encodeToByteArray().size.toUInt(),
                target,
                target.encodeToByteArray().size.toUInt(),
                LIBSSH2_SFTP_RENAME_OVERWRITE.toLong()
            )
            if (rc == 0) Result.success(true) else Result.failure(Exception("SFTP 重命名失败"))
        }
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        return withSftp { sftp ->
            val normalized = normalizePath(path)
            val rc = if (isDirectory) {
                libssh2_sftp_rmdir_ex(sftp, normalized, normalized.encodeToByteArray().size.toUInt())
            } else {
                libssh2_sftp_unlink_ex(sftp, normalized, normalized.encodeToByteArray().size.toUInt())
            }
            if (rc == 0) Result.success(true) else Result.failure(Exception("SFTP 删除失败"))
        }
    }

    override suspend fun createFolder(path: String): Result<Boolean> {
        return withSftp { sftp ->
            val normalized = normalizePath(path)
            val rc = libssh2_sftp_mkdir_ex(
                sftp,
                normalized,
                normalized.encodeToByteArray().size.toUInt(),
                0L
            )
            if (rc == 0) Result.success(true) else Result.failure(Exception("SFTP 创建目录失败"))
        }
    }

    override suspend fun createFile(path: String): Result<Boolean> {
        return withSftp { sftp ->
            val normalized = normalizePath(path)
            val handle = libssh2_sftp_open_ex(
                sftp,
                normalized,
                normalized.encodeToByteArray().size.toUInt(),
                (LIBSSH2_FXF_CREAT or LIBSSH2_FXF_WRITE or LIBSSH2_FXF_TRUNC).toULong(),
                0L,
                LIBSSH2_SFTP_OPENFILE
            ) ?: return@withSftp Result.failure(Exception("SFTP 创建文件失败"))
            libssh2_sftp_close_handle(handle)
            Result.success(true)
        }
    }

    private suspend fun <T> withSftp(block: (CPointer<LIBSSH2_SFTP>) -> Result<T>): Result<T> =
        withContext(Dispatchers.Default) {
        var socketFd = -1
        var session: CPointer<LIBSSH2_SESSION>? = null
        var sftp: CPointer<LIBSSH2_SFTP>? = null
        var knownHosts: CPointer<platform.libssh2.LIBSSH2_KNOWNHOSTS>? = null
        var knownHostsPath: String? = null
        var privateKeyPath: String? = null
        val resolved = NetworkHostUtils.resolveHostPort(network.host, 22)
        val host = resolved.host
        val port = resolved.port ?: 22
        val sftpExtras = network.extras.sftp
        val credentialGate = SftpCredentialReleaseGate()
        val trustDecision = runCatching {
            SftpTrustPolicy.evaluateEnrollment(
                endpoint = NormalizedRemoteEndpoint(host, port),
                knownHosts = sftpExtras.knownHosts,
                confirmedFingerprint = sftpExtras.confirmedHostKeyFingerprint,
                confirmedEndpoint = sftpExtras.confirmedHostKeyEndpoint,
            )
        }.getOrElse { error ->
            return@withContext Result.failure(IllegalStateException("SFTP 主机信任配置无效", error))
        }
        if (!trustDecision.ready) {
            return@withContext Result.failure(
                IllegalStateException("SFTP 主机信任校验失败：${trustDecision.failure}")
            )
        }
        val authHint = if (sftpExtras.privateKey.isNotBlank()) "key" else "password"
        val knownHostsHint = "known_hosts=required"
        LogKit.i(AppStrings.ui_sftp_connection_arg0_arg1_user_arg2_auth_arg3_arg4.format(arg0 = (host).toString(), arg1 = (port).toString(), arg2 = (network.username).toString(), arg3 = (authHint).toString(), arg4 = (knownHostsHint).toString()))
        try {
            if (libssh2_init(0) != 0) {
                return@withContext Result.failure(Exception("初始化 SFTP 失败"))
            }
            socketFd = connectSocket(host, port)
            if (socketFd < 0) {
                return@withContext Result.failure(Exception("连接 SFTP 服务器失败"))
            }
            session = libssh2_session_init_ex(null, null, null, null)
                ?: return@withContext Result.failure(Exception("初始化 SFTP 会话失败"))
            detectLibssh2Stub(session)?.let { message ->
                LogKit.w(message)
                return@withContext Result.failure(IllegalStateException(message))
            }
            libssh2_session_set_blocking(session, 1)
            libssh2_session_set_timeout(
                session,
                NetworkSecurityDefaults.networkWork.idleReadDeadlineMs,
            )
            if (libssh2_session_handshake(session, socketFd) != 0) {
                return@withContext Result.failure(Exception(sessionError(session, "SFTP 握手失败")))
            }
            knownHostsPath = writeTempFile("known_hosts", sftpExtras.knownHosts)
            knownHosts = libssh2_knownhost_init(session)
            if (knownHosts == null) {
                return@withContext Result.failure(Exception("初始化 known_hosts 失败"))
            }
            val readRc = libssh2_knownhost_readfile(
                knownHosts,
                knownHostsPath,
                LIBSSH2_KNOWNHOST_FILE_OPENSSH
            )
            if (readRc < 0) {
                return@withContext Result.failure(Exception("读取 known_hosts 失败"))
            }
            memScoped {
                val keyLen = alloc<size_tVar>()
                val keyType = alloc<IntVar>()
                val hostKey = libssh2_session_hostkey(session, keyLen.ptr, keyType.ptr)
                    ?: return@withContext Result.failure(Exception("获取主机密钥失败"))
                val hostCstr = host.cstr
                val check = libssh2_knownhost_checkp(
                    knownHosts,
                    hostCstr,
                    port,
                    hostKey,
                    keyLen.value,
                    LIBSSH2_KNOWNHOST_TYPE_PLAIN or LIBSSH2_KNOWNHOST_KEYENC_RAW,
                    null
                )
                if (check != LIBSSH2_KNOWNHOST_CHECK_MATCH) {
                    return@withContext Result.failure(Exception("known_hosts 校验失败"))
                }
                credentialGate.markHostAuthenticated()
            }
            val authResult = credentialGate.releaseCredential {
                if (sftpExtras.privateKey.isNotBlank()) {
                    privateKeyPath = writeTempFile("sftp_key", sftpExtras.privateKey)
                    libssh2_userauth_publickey_fromfile_ex(
                        session,
                        network.username,
                        network.username.length.toUInt(),
                        null,
                        privateKeyPath,
                        null
                    )
                } else {
                    libssh2_userauth_password_ex(
                        session,
                        network.username,
                        network.username.length.toUInt(),
                        network.password,
                        network.password.length.toUInt(),
                        null
                    )
                }
            }
            if (authResult != 0) {
                return@withContext Result.failure(Exception(sessionError(session, "SFTP 认证失败")))
            }
            sftp = libssh2_sftp_init(session)
                ?: return@withContext Result.failure(Exception(sessionError(session, "SFTP 初始化失败")))
            LogKit.i("SFTP 已连接: $host:$port")
            block(sftp)
        } catch (e: Exception) {
            LogKit.w(AppStrings.ui_sftp_operation_failed_arg0.format(arg0 = (e.message).toString()), e)
            Result.failure(e)
        } finally {
            if (sftp != null) {
                libssh2_sftp_shutdown(sftp)
            }
            if (knownHosts != null) {
                libssh2_knownhost_free(knownHosts)
            }
            if (session != null) {
                libssh2_session_disconnect_ex(session, 0, null, null)
                libssh2_session_free(session)
            }
            if (socketFd >= 0) {
                close(socketFd)
            }
            libssh2_exit()
            knownHostsPath?.let { removeTempFile(it) }
            privateKeyPath?.let { removeTempFile(it) }
        }
    }

    private fun connectSocket(host: String, port: Int): Int = memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        val result = alloc<CPointerVar<addrinfo>>()
        if (getaddrinfo(host, port.toString(), hints.ptr, result.ptr) != 0) {
            return@memScoped -1
        }
        var addr = result.value
        while (addr != null) {
            val sock = socket(addr.pointed.ai_family, addr.pointed.ai_socktype, addr.pointed.ai_protocol)
            if (sock >= 0) {
                configureSocketDeadlines(sock)
                val conn = connect(sock, addr.pointed.ai_addr, addr.pointed.ai_addrlen)
                if (conn == 0) {
                    freeaddrinfo(result.value)
                    return@memScoped sock
                }
                close(sock)
            }
            addr = addr.pointed.ai_next
        }
        freeaddrinfo(result.value)
        -1
    }

    private fun configureSocketDeadlines(socketFd: Int) = memScoped {
        val timeout = alloc<timeval>()
        val timeoutMs = NetworkSecurityDefaults.networkWork.idleReadDeadlineMs
        timeout.tv_sec = timeoutMs / 1_000L
        timeout.tv_usec = (timeoutMs % 1_000L).toInt() * 1_000
        val optionSize = sizeOf<timeval>().toUInt()
        if (setsockopt(socketFd, SOL_SOCKET, SO_RCVTIMEO, timeout.ptr, optionSize) != 0 ||
            setsockopt(socketFd, SOL_SOCKET, SO_SNDTIMEO, timeout.ptr, optionSize) != 0
        ) {
            throw SecurityBoundaryException(
                code = "SOCKET_DEADLINE",
                message = "Unable to configure SFTP socket deadlines",
            )
        }
    }

    private fun detectLibssh2Stub(session: CPointer<LIBSSH2_SESSION>?): String? {
        val marker = sessionError(session, "").trim()
        if (!marker.contains("stub", ignoreCase = true)) return null
        return AppStrings.ui_it_detected_that_ios_libssh2_stub_placeholder_library_please
    }

    private fun sessionError(session: CPointer<LIBSSH2_SESSION>?, fallback: String): String {
        if (session == null) return fallback
        return memScoped {
            val errorPtr = alloc<CPointerVar<ByteVar>>()
            val errorLen = alloc<IntVar>()
            libssh2_session_last_error(session, errorPtr.ptr, errorLen.ptr, 0)
            errorPtr.value?.toKString() ?: fallback
        }
    }

    private fun normalizePath(path: String): String {
        if (path.isBlank()) return network.pathSeparator
        return path.replace("\\", "/")
    }

    private fun joinPath(base: String, name: String): String {
        val normalized = if (base.endsWith("/")) base else "$base/"
        return normalized + name
    }

    private fun writeTempFile(prefix: String, content: String): String {
        val tempDir = NSTemporaryDirectory()
        val fileName = "${prefix}_${NSUUID().UUIDString}"
        val fullPath = if (tempDir.endsWith("/")) tempDir + fileName else "$tempDir/$fileName"
        val fd = open(fullPath, O_WRONLY or O_CREAT or O_TRUNC, 384)
        if (fd >= 0) {
            val bytes = content.encodeToByteArray()
            bytes.usePinned { pinned ->
                var offset = 0
                while (offset < bytes.size) {
                    val written = write(fd, pinned.addressOf(offset), (bytes.size - offset).toULong())
                    if (written <= 0) break
                    offset += written.toInt()
                }
            }
            close(fd)
        }
        return fullPath
    }

    private fun removeTempFile(path: String) {
        NSFileManager.defaultManager.removeItemAtPath(path, null)
    }

    private fun posixError(message: String): Exception {
        val detail = strerror(errno)?.toKString() ?: "unknown"
        return Exception("$message: $detail")
    }

    private companion object {
        const val MAX_SFTP_NAME_BYTES = 4 * 1024
    }
}
