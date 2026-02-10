@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.filemanager.data.main.network

import app.filemanager.utils.LogKit
import app.filemanager.utils.IosSecurityScopeStore
import app.filemanager.utils.NetworkHostUtils
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import platform.curl.CURL_GLOBAL_DEFAULT
import platform.curl.CURLE_OK
import platform.curl.CURLOPT_CUSTOMREQUEST
import platform.curl.CURLOPT_FTPPORT
import platform.curl.CURLOPT_INFILESIZE_LARGE
import platform.curl.CURLOPT_NOBODY
import platform.curl.CURLOPT_PASSWORD
import platform.curl.CURLOPT_QUOTE
import platform.curl.CURLOPT_READFUNCTION
import platform.curl.CURLOPT_READDATA
import platform.curl.CURLOPT_UPLOAD
import platform.curl.CURLOPT_URL
import platform.curl.CURLOPT_USERNAME
import platform.curl.CURLOPT_USE_SSL
import platform.curl.CURLOPT_WRITEFUNCTION
import platform.curl.CURLOPT_WRITEDATA
import platform.curl.curl_easy_cleanup
import platform.curl.curl_easy_init
import platform.curl.curl_easy_perform
import platform.curl.curl_easy_setopt
import platform.curl.curl_easy_strerror
import platform.curl.curl_global_cleanup
import platform.curl.curl_global_init
import platform.curl.curl_slist
import platform.curl.curl_slist_append
import platform.curl.curl_slist_free_all
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.size_t
import platform.posix.FILE
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

internal class FtpNetworkClient(private val network: Network) : NetworkClient {
    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        val normalized = normalizePath(path)
        val mlsdResult = fetchListing(normalized, useMlsd = true)
        val parsed = mlsdResult.getOrNull()?.let { parseListing(it, path) }
        if (parsed != null && parsed.isNotEmpty()) {
            LogKit.i("FTP 列表: $normalized count=${parsed.size}")
            return Result.success(parsed)
        }
        return fetchListing(normalized, useMlsd = false).map { list ->
            val result = parseListing(list, path)
            LogKit.i("FTP 列表: $normalized count=${result.size}")
            result
        }
    }

    override suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(localPath) {
            val file =
                fopen(localPath, "wb") ?: return@withSecurityScopeIfNeeded Result.failure(Exception("无法写入本地文件"))
            try {
                withCurl("下载", buildUrl(remotePath)) { curl ->
                    val context = CurlTransferContext(file, size, onProgress)
                    val ref = StableRef.create(context)
                    try {
                        curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, staticCFunction(::curlWriteFileCallback))
                        curl_easy_setopt(curl, CURLOPT_WRITEDATA, ref.asCPointer())
                        val res = curl_easy_perform(curl)
                        if (res != CURLE_OK) {
                            Result.failure(Exception("FTP 下载失败: ${curlError(res)}"))
                        } else {
                            Result.success(true)
                        }
                    } finally {
                        ref.dispose()
                    }
                }
            } finally {
                fclose(file)
            }
        }
    }

    override suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return IosSecurityScopeStore.withSecurityScopeIfNeeded(localPath) {
            val file =
                fopen(localPath, "rb") ?: return@withSecurityScopeIfNeeded Result.failure(Exception("无法读取本地文件"))
            try {
                withCurl("上传", buildUrl(remotePath)) { curl ->
                    curl_easy_setopt(curl, CURLOPT_UPLOAD, 1L)
                    curl_easy_setopt(curl, CURLOPT_INFILESIZE_LARGE, size)
                    val context = CurlTransferContext(file, size, onProgress)
                    val ref = StableRef.create(context)
                    try {
                        curl_easy_setopt(curl, CURLOPT_READFUNCTION, staticCFunction(::curlReadFileCallback))
                        curl_easy_setopt(curl, CURLOPT_READDATA, ref.asCPointer())
                        val res = curl_easy_perform(curl)
                        if (res != CURLE_OK) {
                            Result.failure(Exception("FTP 上传失败: ${curlError(res)}"))
                        } else {
                            Result.success(true)
                        }
                    } finally {
                        ref.dispose()
                    }
                }
            } finally {
                fclose(file)
            }
        }
    }

    override suspend fun rename(path: String, newPath: String): Result<Boolean> {
        return performQuote(
            listOf(
                "RNFR ${normalizePath(path)}",
                "RNTO ${normalizePath(newPath)}"
            )
        )
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        val command = if (isDirectory) "RMD ${normalizePath(path)}" else "DELE ${normalizePath(path)}"
        return performQuote(listOf(command))
    }

    override suspend fun createFolder(path: String): Result<Boolean> {
        return performQuote(listOf("MKD ${normalizePath(path)}"))
    }

    override suspend fun createFile(path: String): Result<Boolean> {
        return withCurl("创建文件", buildUrl(path)) { curl ->
            curl_easy_setopt(curl, CURLOPT_UPLOAD, 1L)
            curl_easy_setopt(curl, CURLOPT_INFILESIZE_LARGE, 0L)
            curl_easy_setopt(curl, CURLOPT_READFUNCTION, staticCFunction(::curlEmptyReadCallback))
            val res = curl_easy_perform(curl)
            if (res != CURLE_OK) {
                Result.failure(Exception("FTP 创建文件失败: ${curlError(res)}"))
            } else {
                Result.success(true)
            }
        }
    }

    private fun fetchListing(path: String, useMlsd: Boolean): Result<String> {
        val targetPath = path.trimEnd('/')
        val listingPath = if (targetPath.isBlank()) "" else "$targetPath/"
        val buffer = CurlBuffer()
        val ref = StableRef.create(buffer)
        var quoteList: CPointer<curl_slist>? = null
        return try {
            withCurl(if (useMlsd) "列表(MLSD)" else "列表(LIST)", buildUrl(listingPath)) { curl ->
                quoteList = curl_slist_append(quoteList, "*OPTS UTF8 ON")
                if (quoteList != null) {
                    curl_easy_setopt(curl, CURLOPT_QUOTE, quoteList)
                }
                curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, staticCFunction(::curlWriteCallback))
                curl_easy_setopt(curl, CURLOPT_WRITEDATA, ref.asCPointer())
                if (useMlsd) {
                    curl_easy_setopt(curl, CURLOPT_CUSTOMREQUEST, "MLSD")
                } else {
                    curl_easy_setopt(curl, CURLOPT_CUSTOMREQUEST, "LIST")
                }
                val res = curl_easy_perform(curl)
                if (res != CURLE_OK) {
                    Result.failure(Exception("FTP 列表失败: ${curlError(res)}"))
                } else {
                    Result.success(buffer.asString())
                }
            }
        } finally {
            if (quoteList != null) {
                curl_slist_free_all(quoteList)
            }
            ref.dispose()
        }
    }

    private fun performQuote(commands: List<String>): Result<Boolean> {
        var slist: CPointer<curl_slist>? = null
        return try {
            commands.forEach { cmd ->
                slist = curl_slist_append(slist, cmd)
            }
            withCurl("命令", buildUrl("")) { curl ->
                curl_easy_setopt(curl, CURLOPT_NOBODY, 1L)
                curl_easy_setopt(curl, CURLOPT_QUOTE, slist)
                val res = curl_easy_perform(curl)
                if (res != CURLE_OK) {
                    Result.failure(Exception("FTP 命令失败: ${curlError(res)}"))
                } else {
                    Result.success(true)
                }
            }
        } finally {
            if (slist != null) {
                curl_slist_free_all(slist)
            }
        }
    }

    private fun <T> withCurl(label: String, url: String, block: (COpaquePointer) -> Result<T>): Result<T> {
        LogKit.i("FTP $label: $url")
        val globalInit = curl_global_init(CURL_GLOBAL_DEFAULT.toLong())
        if (globalInit != CURLE_OK) {
            LogKit.w("FTP 初始化失败: $label")
            return Result.failure(Exception("初始化 FTP 客户端失败"))
        }
        val curl = curl_easy_init() ?: run {
            curl_global_cleanup()
            LogKit.w("FTP 初始化失败: $label")
            return Result.failure(Exception("初始化 FTP 客户端失败"))
        }
        return try {
            configureCommon(curl, url)
            val result = runCatching { block(curl) }.getOrElse { error ->
                LogKit.w("FTP $label 异常: ${error.message}", error)
                Result.failure(error)
            }
            if (result.isSuccess) {
                LogKit.i("FTP $label 成功: ${network.host}")
            } else {
                LogKit.w("FTP $label 失败: ${result.exceptionOrNull()?.message}")
            }
            result
        } finally {
            curl_easy_cleanup(curl)
            curl_global_cleanup()
        }
    }

    private fun configureCommon(curl: COpaquePointer, url: String) {
        val ftpExtras = network.extras.ftp
        curl_easy_setopt(curl, CURLOPT_URL, url)
        val username = network.username.ifBlank { "anonymous" }
        curl_easy_setopt(curl, CURLOPT_USERNAME, username)
        curl_easy_setopt(curl, CURLOPT_PASSWORD, network.password)
        val sslMode = if (ftpExtras.ftpsEnabled) 3L else 0L
        curl_easy_setopt(curl, CURLOPT_USE_SSL, sslMode)
        if (!ftpExtras.passiveMode) {
            curl_easy_setopt(curl, CURLOPT_FTPPORT, "-")
        }
    }

    private fun buildUrl(path: String): String {
        val scheme = if (network.extras.ftp.ftpsEnabled) "ftps" else "ftp"
        val resolved = NetworkHostUtils.resolveHostPort(network.host, 21)
        val port = resolved.port ?: 21
        val hostPort = NetworkHostUtils.combineHostPort(resolved.host, port)
        val normalized = normalizePath(path)
        return if (normalized.isBlank()) {
            "$scheme://$hostPort/"
        } else {
            "$scheme://$hostPort/$normalized"
        }
    }

    private fun normalizePath(path: String): String {
        if (path.isBlank()) return ""
        return path.replace("\\", "/").trimStart('/')
    }

    private fun joinPath(base: String, name: String): String {
        val separator = network.pathSeparator
        val normalized = if (base.endsWith(separator)) base else base + separator
        return normalized + name
    }

    private fun parseListing(raw: String, basePath: String): List<NetworkFileEntry> {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val hasMlsd = lines.any { it.contains("type=", ignoreCase = true) }
        return if (hasMlsd) {
            parseMlsd(lines, basePath)
        } else {
            parseList(lines, basePath)
        }
    }

    private fun parseMlsd(lines: List<String>, basePath: String): List<NetworkFileEntry> {
        val entries = mutableListOf<NetworkFileEntry>()
        for (line in lines) {
            val parts = line.split(" ", limit = 2)
            if (parts.size < 2) continue
            val name = parts[1].trim()
            if (name == "." || name == "..") continue
            val facts = parts[0].split(";")
                .mapNotNull {
                    val idx = it.indexOf('=')
                    if (idx <= 0) null else it.substring(0, idx).lowercase() to it.substring(idx + 1)
                }.toMap()
            val type = facts["type"]?.lowercase().orEmpty()
            val isDir = type == "dir" || type == "cdir" || type == "pdir"
            val size = if (isDir) -1L else (facts["size"]?.toLongOrNull() ?: 0L)
            val modified = facts["modify"]?.let { parseMlsdTime(it) } ?: 0L
            entries.add(
                NetworkFileEntry(
                    name = name,
                    path = joinPath(basePath, name),
                    isDirectory = isDir,
                    size = size,
                    createdDate = modified,
                    updatedDate = modified,
                    isHidden = name.startsWith(".")
                )
            )
        }
        return entries
    }

    private fun parseList(lines: List<String>, basePath: String): List<NetworkFileEntry> {
        val entries = mutableListOf<NetworkFileEntry>()
        for (line in lines) {
            if (line.startsWith("total")) continue
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) continue
            val name = parts.lastOrNull()?.trim().orEmpty()
            if (name.isEmpty() || name == "." || name == "..") continue
            val isDir = line.firstOrNull() == 'd'
            entries.add(
                NetworkFileEntry(
                    name = name,
                    path = joinPath(basePath, name),
                    isDirectory = isDir,
                    size = if (isDir) 0L else 0L,
                    createdDate = 0L,
                    updatedDate = 0L,
                    isHidden = name.startsWith(".")
                )
            )
        }
        return entries
    }

    private fun parseMlsdTime(value: String): Long {
        if (value.length < 14) return 0L
        return runCatching {
            val year = value.substring(0, 4).toInt()
            val month = value.substring(4, 6).toInt()
            val day = value.substring(6, 8).toInt()
            val hour = value.substring(8, 10).toInt()
            val minute = value.substring(10, 12).toInt()
            val second = value.substring(12, 14).toInt()
            LocalDateTime(year, month, day, hour, minute, second)
                .toInstant(TimeZone.UTC)
                .toEpochMilliseconds()
        }.getOrDefault(0L)
    }

    private fun curlError(code: UInt): String {
        return curl_easy_strerror(code)?.toKString() ?: "Unknown error"
    }
}

private class CurlBuffer {
    private var data = ByteArray(0)

    fun append(chunk: ByteArray) {
        if (chunk.isEmpty()) return
        val merged = ByteArray(data.size + chunk.size)
        data.copyInto(merged, 0, 0, data.size)
        chunk.copyInto(merged, data.size, 0, chunk.size)
        data = merged
    }

    fun asString(): String = data.decodeToString()
}

private class CurlTransferContext(
    val file: CPointer<FILE>,
    val totalBytes: Long,
    val onProgress: (Long, Long) -> Unit
) {
    var doneBytes: Long = 0L
}

private fun curlWriteFileCallback(
    buffer: CPointer<ByteVar>?,
    size: size_t,
    nmemb: size_t,
    userData: COpaquePointer?
): size_t {
    if (buffer == null || userData == null) return 0UL
    val context = userData.asStableRef<CurlTransferContext>().get()
    val written = fwrite(buffer, size, nmemb, context.file)
    if (written > 0UL) {
        context.doneBytes += (written * size).toLong()
        val totalBytes = if (context.totalBytes > 0L) context.totalBytes else context.doneBytes
        context.onProgress(context.doneBytes, totalBytes)
    }
    return written
}

private fun curlReadFileCallback(
    buffer: CPointer<ByteVar>?,
    size: size_t,
    nmemb: size_t,
    userData: COpaquePointer?
): size_t {
    if (buffer == null || userData == null) return 0UL
    val context = userData.asStableRef<CurlTransferContext>().get()
    val read = fread(buffer, size, nmemb, context.file)
    if (read > 0UL) {
        context.doneBytes += (read * size).toLong()
        val totalBytes = if (context.totalBytes > 0L) context.totalBytes else context.doneBytes
        context.onProgress(context.doneBytes, totalBytes)
    }
    return read
}

private fun curlWriteCallback(
    buffer: CPointer<ByteVar>?,
    size: size_t,
    nmemb: size_t,
    userData: COpaquePointer?
): size_t {
    if (buffer == null || userData == null) return 0UL
    val total = size * nmemb
    val bytes = buffer.readBytes(total.toInt())
    userData.asStableRef<CurlBuffer>().get().append(bytes)
    return total
}

private fun curlEmptyReadCallback(
    buffer: CPointer<ByteVar>?,
    size: size_t,
    nmemb: size_t,
    userData: COpaquePointer?
): size_t = 0UL
