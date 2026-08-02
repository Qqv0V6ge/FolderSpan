package com.folderspan.service.network

import strings.AppStrings

import com.folderspan.data.main.network.FtpPathEncoding
import com.folderspan.data.main.network.Network
import com.folderspan.exception.NetworkUnsupportedException
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.utils.LogKit
import com.folderspan.utils.NetworkHostUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import org.apache.commons.net.ftp.*
import org.apache.commons.net.ftp.parser.DefaultFTPFileEntryParserFactory
import java.io.*
import java.net.Socket
import java.nio.charset.Charset
import java.time.Duration

private interface BoundedFtpListingClient {
    fun openListDataConnection(path: String): Socket?
}

private class BoundedFTPClient : FTPClient(), BoundedFtpListingClient {
    override fun openListDataConnection(path: String): Socket? {
        return _openDataConnection_(FTPCmd.LIST, getListArguments(path))
    }
}

private class BoundedFTPSClient : FTPSClient(), BoundedFtpListingClient {
    override fun openListDataConnection(path: String): Socket? {
        return _openDataConnection_(FTPCmd.LIST, getListArguments(path))
    }
}

internal class FtpNetworkClient(private val network: Network) : NetworkClient, ChunkReadableNetworkClient {
    private suspend fun <T> withClient(block: suspend (FTPClient) -> T): Result<T> = withContext(Dispatchers.IO) {
        val ftpExtras = network.extras.ftp
        val client: FTPClient = if (ftpExtras.ftpsEnabled) {
            BoundedFTPSClient().apply { setEndpointCheckingEnabled(true) }
        } else {
            BoundedFTPClient()
        }
        val resolved = NetworkHostUtils.resolveHostPort(network.host, 21)
        val host = resolved.host
        val port = resolved.port ?: 21
        val controlEncoding = ftpExtras.pathEncoding.toControlEncoding()
        val autoDetectUtf8 = ftpExtras.pathEncoding == FtpPathEncoding.Auto
        LogKit.i(
            AppStrings.ui_ftp_connection_arg0_arg1_passive_arg2_ftps_arg3_encoding.format(arg0 = (host).toString(), arg1 = (port).toString(), arg2 = (ftpExtras.passiveMode).toString(), arg3 = (ftpExtras.ftpsEnabled).toString(), arg4 = (ftpExtras.pathEncoding).toString())
        )
        try {
            client.controlEncoding = controlEncoding
            client.autodetectUTF8 = autoDetectUtf8
            client.connectTimeout = NetworkSecurityDefaults.networkWork.handshakeDeadlineMs.toInt()
            client.defaultTimeout = NetworkSecurityDefaults.networkWork.idleReadDeadlineMs.toInt()
            client.dataTimeout = Duration.ofMillis(NetworkSecurityDefaults.networkWork.idleReadDeadlineMs)
            client.connect(host, port)
            client.soTimeout = NetworkSecurityDefaults.networkWork.idleReadDeadlineMs.toInt()
            if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                throw IllegalStateException(client.replyString)
            }
            val username = network.username.ifBlank { "anonymous" }
            val password = network.password
            if (!client.login(username, password)) {
                throw IllegalStateException("FTP 登录失败")
            }
            LogKit.i("FTP 已连接: $host:$port")
            if (ftpExtras.passiveMode) {
                client.enterLocalPassiveMode()
            } else {
                client.enterLocalActiveMode()
            }
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (client is FTPSClient) {
                client.execPBSZ(0)
                client.execPROT("P")
            }
            Result.success(block(client))
        } catch (e: Exception) {
            LogKit.w(AppStrings.ui_ftp_operation_failed_arg0.format(arg0 = (e.message).toString()), e)
            Result.failure(e)
        } finally {
            if (client.isConnected) {
                runCatching { client.logout() }
                runCatching { client.disconnect() }
            }
        }
    }

    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        return withClient { client ->
            val target = normalizePath(path)
            val files = readBoundedFtpDirectoryListing(
                client = client,
                path = target,
            )
            val entries = collectBoundedRemoteDirectoryEntries(files) { file ->
                if (file.name == "." || file.name == "..") {
                    null
                } else {
                    val safeName = requireSafeRemoteEntryName(file.name)
                    NetworkFileEntry(
                        name = safeName,
                        path = joinPath(target, safeName),
                        isDirectory = file.isDirectory,
                        size = if (file.isDirectory) -1 else file.size,
                        createdDate = file.timestamp?.time?.time ?: 0L,
                        updatedDate = file.timestamp?.time?.time ?: 0L,
                        isHidden = safeName.startsWith(".")
                    )
                }
            }
            LogKit.i(AppStrings.ui_ftp_list_arg0_count_arg1.format(arg0 = (target).toString(), arg1 = (entries.size).toString()))
            entries
        }
    }

    override suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return withClient { client ->
            val success = client.retrieveFileStream(normalizePath(remotePath))?.use { input ->
                FileSystem.SYSTEM.sink(localPath.toPath()).buffer().use { sink ->
                    copyStreamWithProgress(input, sink.outputStream(), size, onProgress)
                }
                client.completePendingCommand()
            } ?: false
            if (!success) {
                throw IllegalStateException("FTP 下载失败: ${client.replyString}")
            }
            true
        }
    }

    override suspend fun downloadByChunks(
        remotePath: String,
        size: Long,
        onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
    ): Result<Boolean> {
        return withClient { client ->
            val success = client.retrieveFileStream(normalizePath(remotePath))?.use { input ->
                relayStreamByChunks(input, size, onChunk).getOrElse { error ->
                    throw error
                }
                client.completePendingCommand()
            } ?: false
            if (!success) {
                throw IllegalStateException("FTP 流式下载失败: ${client.replyString}")
            }
            true
        }
    }

    override suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return withClient { client ->
            FileSystem.SYSTEM.source(localPath.toPath()).buffer().use { source ->
                val progressInput = ProgressInputStream(source.inputStream(), size, onProgress)
                val success = client.storeFile(normalizePath(remotePath), progressInput)
                if (!success) {
                    throw IllegalStateException("FTP 上传失败: ${client.replyString}")
                }
            }
            true
        }
    }

    override suspend fun copyFile(sourcePath: String, targetPath: String): Result<Boolean> {
        return withClient { client ->
            copyFileWithFtpSiteCommands(
                client = client,
                sourcePath = normalizePath(sourcePath),
                targetPath = normalizePath(targetPath),
            )
            true
        }
    }

    override suspend fun rename(path: String, newPath: String): Result<Boolean> {
        return withClient { client ->
            client.rename(normalizePath(path), normalizePath(newPath))
        }
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        return withClient { client ->
            if (isDirectory) {
                client.removeDirectory(normalizePath(path))
            } else {
                client.deleteFile(normalizePath(path))
            }
        }
    }

    override suspend fun createFolder(path: String): Result<Boolean> {
        return withClient { client ->
            client.makeDirectory(normalizePath(path))
        }
    }

    override suspend fun createFile(path: String): Result<Boolean> {
        return withClient { client ->
            val empty = ByteArrayInputStream(ByteArray(0))
            client.storeFile(normalizePath(path), empty)
        }
    }

    private fun normalizePath(path: String): String {
        if (path.isBlank()) return network.pathSeparator
        return path
    }

    private fun joinPath(base: String, name: String): String {
        val separator = network.pathSeparator
        val normalized = if (base.endsWith(separator)) base else base + separator
        return normalized + name
    }
}

internal fun readBoundedFtpDirectoryListing(
    client: FTPClient,
    path: String,
    maxEntries: Int = MAX_REMOTE_DIRECTORY_ENTRIES,
    maxBytes: Long = MAX_REMOTE_DIRECTORY_LISTING_BYTES,
): List<FTPFile> {
    require(maxEntries > 0)
    require(maxBytes > 0L)
    val listingClient = client as? BoundedFtpListingClient
        ?: throw IllegalArgumentException("FTP client does not support bounded LIST streaming")
    val parser = DefaultFTPFileEntryParserFactory()
        .createFileEntryParser(client.systemTypeOverride)
    val socket = listingClient.openListDataConnection(path)
        ?: throw IOException("FTP LIST data connection failed: ${client.replyString}")
    val files = socket.use { dataSocket ->
        val boundedInput = BoundedFtpListingInputStream(
            input = dataSocket.getInputStream(),
            maxBytes = maxBytes,
        )
        BufferedReader(
            InputStreamReader(
                boundedInput,
                Charset.forName(client.controlEncoding),
            )
        ).use { reader ->
            parseBoundedFtpListing(reader, parser, maxEntries)
        }
    }
    if (!client.completePendingCommand()) {
        throw IOException("FTP LIST completion failed: ${client.replyString}")
    }
    return files
}

internal fun parseBoundedFtpListing(
    reader: BufferedReader,
    parser: FTPFileEntryParser,
    maxEntries: Int = MAX_REMOTE_DIRECTORY_ENTRIES,
): List<FTPFile> {
    require(maxEntries > 0)
    val files = ArrayList<FTPFile>(minOf(maxEntries, 256))
    var observedEntries = 0
    var firstEntry = true
    while (true) {
        val rawEntry = parser.readNextEntry(reader) ?: break
        observedEntries += 1
        if (observedEntries > maxEntries) {
            throw SecurityBoundaryException(
                code = "REMOTE_DIRECTORY_ENTRIES",
                message = "FTP directory listing exceeds the configured entry limit",
            )
        }
        val entriesToParse = if (firstEntry) {
            firstEntry = false
            parser.preParse(mutableListOf(rawEntry))
        } else {
            listOf(rawEntry)
        }
        entriesToParse.forEach { entry ->
            parser.parseFTPEntry(entry)?.let(files::add)
        }
    }
    return files
}

internal class BoundedFtpListingInputStream(
    input: InputStream,
    private val maxBytes: Long,
) : FilterInputStream(input) {
    private var consumedBytes = 0L

    init {
        require(maxBytes > 0L)
    }

    override fun read(): Int {
        if (consumedBytes >= maxBytes) {
            val extra = super.read()
            if (extra == -1) return -1
            throwListingByteLimit()
        }
        return super.read().also { value ->
            if (value != -1) consumedBytes += 1L
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val remaining = maxBytes - consumedBytes
        if (remaining <= 0L) return readLimitProbe()
        val allowed = minOf(length.toLong(), remaining).toInt()
        return super.read(buffer, offset, allowed).also { count ->
            if (count > 0) consumedBytes += count.toLong()
        }
    }

    private fun readLimitProbe(): Int {
        val extra = super.read()
        if (extra == -1) return -1
        throwListingByteLimit()
    }

    private fun throwListingByteLimit(): Nothing {
        throw SecurityBoundaryException(
            code = "RESPONSE_BYTES",
            message = "FTP directory listing exceeds the configured byte limit",
        )
    }
}

internal fun copyFileWithFtpSiteCommands(
    client: FTPClient,
    sourcePath: String,
    targetPath: String,
) {
    require(
        !sourcePath.contains('\r') &&
            !sourcePath.contains('\n') &&
            !targetPath.contains('\r') &&
            !targetPath.contains('\n')
    ) {
        AppStrings.ui_ftp_server_copy_path_cannot_contain_newline_characters
    }
    val copyFromReply = client.sendCommand("SITE", "CPFR $sourcePath")
    if (
        isFtpServerCopyUnsupportedReply(copyFromReply) ||
        !FTPReply.isPositiveIntermediate(copyFromReply) &&
        !FTPReply.isPositiveCompletion(copyFromReply)
    ) {
        throwFtpServerCopyFailure("CPFR", copyFromReply, client.replyString)
    }

    val copyToReply = client.sendCommand("SITE", "CPTO $targetPath")
    if (isFtpServerCopyUnsupportedReply(copyToReply) || !FTPReply.isPositiveCompletion(copyToReply)) {
        throwFtpServerCopyFailure("CPTO", copyToReply, client.replyString)
    }
}

private fun throwFtpServerCopyFailure(command: String, replyCode: Int, reply: String): Nothing {
    val message = AppStrings.ui_ftp_server_rejected_site_arg0_arg1.format(arg0 = (command).toString(), arg1 = (reply.trim()).toString())
    if (isFtpServerCopyUnsupportedReply(replyCode)) {
        throw NetworkUnsupportedException("无法执行 FTP 服务端复制，$message")
    }
    throw IllegalStateException(message)
}

private fun isFtpServerCopyUnsupportedReply(replyCode: Int): Boolean =
    replyCode == 202 || replyCode == 500 || replyCode == 502 || replyCode == 504

private class ProgressInputStream(
    input: InputStream,
    private val totalBytes: Long,
    private val onProgress: (Long, Long) -> Unit
) : FilterInputStream(input) {
    private var doneBytes = 0L

    override fun read(): Int {
        val result = super.read()
        if (result >= 0) {
            doneBytes++
            onProgress(doneBytes, totalBytes)
        }
        return result
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val read = super.read(b, off, len)
        if (read > 0) {
            doneBytes += read
            onProgress(doneBytes, totalBytes)
        }
        return read
    }
}

private fun FtpPathEncoding.toControlEncoding(): String {
    return when (this) {
        FtpPathEncoding.Auto -> "UTF-8"
        FtpPathEncoding.Utf8 -> "UTF-8"
        FtpPathEncoding.Gb18030 -> "GB18030"
        FtpPathEncoding.ShiftJis -> "Shift_JIS"
        FtpPathEncoding.Cp949 -> "CP949"
        FtpPathEncoding.Windows1251 -> "windows-1251"
    }
}
