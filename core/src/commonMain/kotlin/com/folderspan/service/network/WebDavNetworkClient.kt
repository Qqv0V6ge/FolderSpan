package com.folderspan.service.network

import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.WebDavAuthType
import com.folderspan.data.main.network.WebDavDriveExtras
import com.folderspan.exception.NetworkUnsupportedException
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.checkedTransferEndOffset
import com.folderspan.security.requireDeclaredTransferBytes
import com.folderspan.service.http.client.createNoProxyHttpClient
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import io.ktor.client.*
import io.ktor.client.plugins.auth.*
import io.ktor.client.plugins.auth.providers.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.utils.io.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Instant

private const val WEBDAV_STREAM_BUFFER_SIZE = 64 * 1024
private const val WEBDAV_CHUNK_SIZE = 1024L * 1024L

internal class WebDavNetworkClient(
    private val network: Network,
    overrideClient: HttpClient? = null,
    private val maxDownloadBytes: Long = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
) : NetworkClient, ChunkReadableNetworkClient {
    private val extras = network.extras.webdav
    private val hasCustomAuthorization = extras.headers.keys.any { key ->
        key.trim().equals(HttpHeaders.Authorization, ignoreCase = true)
    }
    private val client: HttpClient = overrideClient ?: createNoProxyHttpClient {
        expectSuccess = false
        applyRemoteStorageHttpSecurity()
        if (extras.authType != WebDavAuthType.Token && !hasCustomAuthorization) {
            install(Auth) {
                when (extras.authType) {
                    WebDavAuthType.Basic -> basic {
                        credentials {
                            BasicAuthCredentials(
                                username = network.username,
                                password = network.password
                            )
                        }
                        sendWithoutRequest { true }
                    }

                    WebDavAuthType.Digest -> digest {
                        credentials {
                            DigestAuthCredentials(
                                username = network.username,
                                password = network.password
                            )
                        }
                    }

                    WebDavAuthType.Token -> Unit
                }
            }
        }
    }
    private val baseUrl = network.host.trim()
    private val baseUrlParsed: Url? = runCatching { Url(baseUrl) }.getOrNull()
    private val baseEncodedPath: String = baseUrlParsed?.encodedPath?.trimEnd('/') ?: ""

    init {
        require(maxDownloadBytes > 0L)
    }

    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        val target = ensureDirectoryPath(normalizeRemotePath(path))
        LogKit.i("WebDav 列表开始: $target")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        return try {
            val response = client.request {
                method = HttpMethod("PROPFIND")
                url(buildUrl(baseUrlValue, target))
                headers.append("Depth", "1")
                headers.append(HttpHeaders.ContentType, ContentType.Application.Xml.toString())
                accept(ContentType.Application.Xml)
                applyWebDavHeaders(this)
                setBody(PROPFIND_BODY)
            }
            if (!response.status.isSuccess()) {
                response.readBoundedText()
                val message = "WebDav 列表失败: HTTP ${response.status.value}"
                LogKit.w(message)
                return Result.failure(Exception(message))
            }
            val xml = response.readBoundedText().text
            val entries = parsePropfindResponse(xml, target)
            LogKit.i("WebDav 列表成功: $target count=${entries.size}")
            Result.success(entries)
        } catch (e: Exception) {
            LogKit.w("WebDav 列表失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        val target = normalizeRemotePath(remotePath)
        LogKit.i("WebDav 下载开始: $target")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        val expectedBytes = runCatching {
            requireDeclaredTransferBytes(size.coerceAtLeast(0L), maxDownloadBytes)
        }.getOrElse { error ->
            return Result.failure(error)
        }
        return try {
            client.prepareRequest {
                method = HttpMethod.Get
                url(buildUrl(baseUrlValue, target))
                applyWebDavHeaders(this)
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    response.readBoundedText()
                    val message = "WebDav 下载失败: HTTP ${response.status.value}"
                    LogKit.w(message)
                    return@execute Result.failure(Exception(message))
                }
                val responseLength = runCatching {
                    response.contentLength()?.let { declared ->
                        requireDeclaredTransferBytes(declared, maxDownloadBytes)
                    }
                }.getOrElse { error ->
                    return@execute Result.failure(error)
                }
                val totalBytes = responseLength ?: expectedBytes
                val createResult = withContext(Dispatchers.Default) {
                    FileUtils.createFile(localPath)
                }
                if (createResult.isFailure) {
                    return@execute Result.failure(createResult.exceptionOrNull() ?: Exception("创建文件失败"))
                }
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(WEBDAV_STREAM_BUFFER_SIZE)
                var offset = 0L
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) break
                    val chunk = buffer.copyOf(read)
                    val nextOffset = checkedTransferEndOffset(
                        offset = offset,
                        chunkBytes = read,
                        maxBytes = maxDownloadBytes,
                    )
                    if (responseLength != null && nextOffset > responseLength) {
                        return@execute Result.failure(
                            SecurityBoundaryException(
                                code = "TRANSFER_FILE_BYTES",
                                message = "WebDAV 响应数据超过声明的文件大小",
                            ),
                        )
                    }
                    val writeResult = FileUtils.writeBytes(localPath, nextOffset, chunk, offset)
                    if (writeResult.isFailure) {
                        return@execute Result.failure(writeResult.exceptionOrNull() ?: Exception("写入失败"))
                    }
                    offset = nextOffset
                    val total = if (totalBytes > 0L) totalBytes else offset
                    onProgress(offset, total)
                }
                val total = if (totalBytes > 0L) totalBytes else offset
                onProgress(offset, total)
                if (offset != expectedBytes) {
                    return@execute Result.failure(
                        SecurityBoundaryException(
                            code = "TRANSFER_FILE_BYTES",
                            message = "WebDAV 响应长度与声明的文件大小不一致",
                        ),
                    )
                }
                LogKit.i("WebDav 下载成功: $target")
                Result.success(true)
            }
        } catch (e: Exception) {
            LogKit.w("WebDav 下载失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun downloadByChunks(
        remotePath: String,
        size: Long,
        onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
    ): Result<Boolean> {
        val target = normalizeRemotePath(remotePath)
        LogKit.i("WebDav 流式下载开始: $target")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        val expectedBytes = runCatching {
            requireDeclaredTransferBytes(size.coerceAtLeast(0L), maxDownloadBytes)
        }.getOrElse { error ->
            return Result.failure(error)
        }
        return try {
            client.prepareRequest {
                method = HttpMethod.Get
                url(buildUrl(baseUrlValue, target))
                applyWebDavHeaders(this)
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    response.readBoundedText()
                    val message = "WebDav 流式下载失败: HTTP ${response.status.value}"
                    LogKit.w(message)
                    return@execute Result.failure(Exception(message))
                }
                val responseLength = runCatching {
                    response.contentLength()?.let { declared ->
                        requireDeclaredTransferBytes(declared, maxDownloadBytes)
                    }
                }.getOrElse { error ->
                    return@execute Result.failure(error)
                }
                val totalBytes = responseLength ?: expectedBytes
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(WEBDAV_STREAM_BUFFER_SIZE)
                var receivedBytes = 0L
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) break
                    val nextReceivedBytes = checkedTransferEndOffset(
                        offset = receivedBytes,
                        chunkBytes = read,
                        maxBytes = maxDownloadBytes,
                    )
                    if (responseLength != null && nextReceivedBytes > responseLength) {
                        return@execute Result.failure(
                            SecurityBoundaryException(
                                code = "TRANSFER_FILE_BYTES",
                                message = "WebDAV 响应数据超过声明的文件大小",
                            ),
                        )
                    }
                    val chunkResult = onChunk(buffer.copyOf(read), totalBytes)
                    if (chunkResult.isFailure) {
                        return@execute Result.failure(chunkResult.exceptionOrNull() ?: Exception("流式下载失败"))
                    }
                    receivedBytes = nextReceivedBytes
                }
                if (receivedBytes != expectedBytes) {
                    return@execute Result.failure(
                        SecurityBoundaryException(
                            code = "TRANSFER_FILE_BYTES",
                            message = "WebDAV 响应长度与声明的文件大小不一致",
                        ),
                    )
                }
                LogKit.i("WebDav 流式下载成功: $target")
                Result.success(true)
            }
        } catch (e: Exception) {
            LogKit.w("WebDav 流式下载失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        val target = normalizeRemotePath(remotePath)
        LogKit.i("WebDav 上传开始: $target")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        return try {
            val response = client.request {
                method = HttpMethod.Put
                url(buildUrl(baseUrlValue, target))
                headers.append(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString())
                applyWebDavHeaders(this)
                setBody(object : OutgoingContent.WriteChannelContent() {
                    override val contentLength: Long? = size.takeIf { it > 0L }

                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        var doneBytes = 0L
                        FileUtils.readFileChunks(localPath, WEBDAV_CHUNK_SIZE).collect { result ->
                            val chunk = result.getOrElse { error ->
                                throw error
                            }.second
                            if (chunk.isEmpty()) return@collect
                            channel.writeFully(chunk)
                            doneBytes += chunk.size
                            val total = if (size > 0L) size else doneBytes
                            onProgress(doneBytes, total)
                        }
                        val total = if (size > 0L) size else doneBytes
                        onProgress(doneBytes, total)
                    }
                })
            }
            if (!response.status.isSuccess()) {
                response.readBoundedText()
                val message = "WebDav 上传失败: HTTP ${response.status.value}"
                LogKit.w(message)
                return Result.failure(Exception(message))
            }
            LogKit.i("WebDav 上传成功: $target")
            Result.success(true)
        } catch (e: Exception) {
            LogKit.w("WebDav 上传失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun copyFile(sourcePath: String, targetPath: String): Result<Boolean> {
        val normalizedSource = normalizeRemotePath(sourcePath)
        val normalizedTarget = normalizeRemotePath(targetPath)
        if (normalizedSource == "/" || normalizedTarget == "/") {
            return Result.failure(IllegalArgumentException("WebDav 文件路径不能为空"))
        }
        LogKit.i("WebDav 复制开始: $normalizedSource -> $normalizedTarget")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        return try {
            val response = client.request {
                method = HttpMethod("COPY")
                url(buildUrl(baseUrlValue, normalizedSource))
                headers.append(HttpHeaders.Destination, buildUrl(baseUrlValue, normalizedTarget))
                headers.append("Overwrite", "T")
                applyWebDavHeaders(this)
            }
            if (!response.status.isSuccess()) {
                response.readBoundedText()
                val message = "WebDav 复制失败: HTTP ${response.status.value}"
                LogKit.w(message)
                val error = when (response.status) {
                    HttpStatusCode.MethodNotAllowed,
                    HttpStatusCode.NotImplemented -> NetworkUnsupportedException(message)

                    else -> Exception(message)
                }
                return Result.failure(error)
            }
            LogKit.i("WebDav 复制成功: $normalizedSource -> $normalizedTarget")
            Result.success(true)
        } catch (e: Exception) {
            LogKit.w("WebDav 复制失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun rename(path: String, newPath: String): Result<Boolean> {
        val sourcePath = normalizeRemotePath(path)
        val destPath = normalizeRemotePath(newPath)
        LogKit.i("WebDav 重命名开始: $sourcePath -> $destPath")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        return try {
            val response = client.request {
                method = HttpMethod("MOVE")
                url(buildUrl(baseUrlValue, sourcePath))
                headers.append(HttpHeaders.Destination, buildUrl(baseUrlValue, destPath))
                headers.append("Overwrite", "T")
                applyWebDavHeaders(this)
            }
            if (!response.status.isSuccess()) {
                response.readBoundedText()
                val message = "WebDav 重命名失败: HTTP ${response.status.value}"
                LogKit.w(message)
                return Result.failure(Exception(message))
            }
            LogKit.i("WebDav 重命名成功: $sourcePath -> $destPath")
            Result.success(true)
        } catch (e: Exception) {
            LogKit.w("WebDav 重命名失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        val normalized = normalizeRemotePath(path)
        val target = if (isDirectory) ensureDirectoryPath(normalized) else normalized
        LogKit.i("WebDav 删除开始: $target")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        return try {
            val response = client.request {
                method = HttpMethod.Delete
                url(buildUrl(baseUrlValue, target))
                applyWebDavHeaders(this)
            }
            if (!response.status.isSuccess()) {
                response.readBoundedText()
                val message = "WebDav 删除失败: HTTP ${response.status.value}"
                LogKit.w(message)
                return Result.failure(Exception(message))
            }
            LogKit.i("WebDav 删除成功: $target")
            Result.success(true)
        } catch (e: Exception) {
            LogKit.w("WebDav 删除失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun createFolder(path: String): Result<Boolean> {
        val target = ensureDirectoryPath(normalizeRemotePath(path))
        LogKit.i("WebDav 创建目录开始: $target")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        return try {
            val response = client.request {
                method = HttpMethod("MKCOL")
                url(buildUrl(baseUrlValue, target))
                applyWebDavHeaders(this)
            }
            if (!response.status.isSuccess()) {
                response.readBoundedText()
                val message = "WebDav 创建目录失败: HTTP ${response.status.value}"
                LogKit.w(message)
                return Result.failure(Exception(message))
            }
            LogKit.i("WebDav 创建目录成功: $target")
            Result.success(true)
        } catch (e: Exception) {
            LogKit.w("WebDav 创建目录失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun createFile(path: String): Result<Boolean> {
        val target = normalizeRemotePath(path)
        LogKit.i("WebDav 创建文件开始: $target")
        val baseUrlValue = secureBaseUrl().getOrElse { error -> return Result.failure(error) }
        return try {
            val response = client.request {
                method = HttpMethod.Put
                url(buildUrl(baseUrlValue, target))
                headers.append(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString())
                applyWebDavHeaders(this)
                setBody(ByteArray(0))
            }
            if (!response.status.isSuccess()) {
                response.readBoundedText()
                val message = "WebDav 创建文件失败: HTTP ${response.status.value}"
                LogKit.w(message)
                return Result.failure(Exception(message))
            }
            LogKit.i("WebDav 创建文件成功: $target")
            Result.success(true)
        } catch (e: Exception) {
            LogKit.w("WebDav 创建文件失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    private fun applyWebDavHeaders(builder: HttpRequestBuilder) {
        if (extras.authType == WebDavAuthType.Token) {
            val headerName = extras.tokenHeaderName.trim().ifBlank { HttpHeaders.Authorization }
            val tokenValue = buildTokenHeaderValue(extras)
            if (tokenValue.isNotBlank()) {
                builder.headers.remove(headerName)
                builder.headers.append(headerName, tokenValue)
            }
        }
        extras.headers.forEach { (key, value) ->
            val headerName = key.trim()
            if (headerName.isNotEmpty()) {
                builder.headers.remove(headerName)
                builder.headers.append(headerName, value)
            }
        }
    }

    private fun secureBaseUrl(): Result<Url> {
        val url = baseUrlParsed
            ?: return Result.failure(IllegalArgumentException("WebDAV 地址格式无效"))
        if (url.protocol != URLProtocol.HTTPS) {
            return Result.failure(
                SecurityBoundaryException(
                    code = "CLEARTEXT_WEBDAV",
                    message = "WebDAV 仅允许使用 HTTPS 端点",
                ),
            )
        }
        return Result.success(url)
    }

    private fun buildUrl(baseUrl: Url, remotePath: String): String {
        val normalizedPath = normalizeRemotePath(remotePath)
        val encodedPath = encodePath(normalizedPath)
        val basePath = baseUrl.encodedPath.trimEnd('/')
        val combinedPath = when {
            basePath.isBlank() || basePath == "/" -> encodedPath
            encodedPath == "/" -> "$basePath/"
            else -> basePath + encodedPath
        }
        val base = baseUrlString(baseUrl)
        return if (combinedPath == "/") "$base/" else base + combinedPath
    }

    private fun normalizeRemotePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return "/"
        val separator = network.pathSeparator
        val normalized = if (separator != "/") {
            trimmed.replace(separator, "/")
        } else {
            trimmed
        }
        return if (normalized.startsWith("/")) normalized else "/$normalized"
    }

    private fun ensureDirectoryPath(path: String): String {
        return if (path.endsWith("/")) path else "$path/"
    }

    private fun normalizeComparablePath(path: String): String {
        val normalized = normalizeRemotePath(path)
        return if (normalized != "/") normalized.trimEnd('/') else normalized
    }

    private fun encodePath(path: String): String {
        val normalized = normalizeRemotePath(path)
        val segments = normalized.split('/')
        val encodedSegments = segments.map { segment ->
            if (segment.isEmpty()) segment else segment.encodeURLPathPart()
        }
        val encoded = encodedSegments.joinToString("/")
        return if (encoded.startsWith("/")) encoded else "/$encoded"
    }

    private fun parsePropfindResponse(xml: String, requestedPath: String): List<NetworkFileEntry> {
        val responses = RESPONSE_REGEX.findAll(xml)
        val items = mutableListOf<NetworkFileEntry>()
        val seenPaths = mutableSetOf<String>()
        val requestedComparable = normalizeComparablePath(requestedPath)
        for (match in responses) {
            val block = match.groupValues.getOrNull(1) ?: continue
            val hrefRaw = extractTagValue(block, "href") ?: continue
            val href = unescapeXml(hrefRaw)
            val hrefPath = extractHrefPath(href)
            val relativeEncoded = stripBasePath(hrefPath)
            val decodedPath = decodePath(relativeEncoded)
            val normalizedPath = normalizeRemotePath(decodedPath)
            val comparable = normalizeComparablePath(normalizedPath)
            if (comparable == requestedComparable) continue

            val pathName = requireSafeRemoteEntryName(
                normalizedPath.trimEnd('/').substringAfterLast('/')
            )
            val name = extractTagValue(block, "displayname")
                ?.let { unescapeXml(it).trim() }
                ?.takeIf { it.isNotEmpty() }
                ?.let(::requireSafeRemoteEntryName)
                ?: pathName
            if (name != pathName) {
                throw SecurityBoundaryException(
                    code = "INCONSISTENT_ENTRY_NAME",
                    message = "WebDAV display name does not match the response path",
                )
            }
            val isDirectory = COLLECTION_REGEX.containsMatchIn(block) || hrefPath.endsWith("/")
            val size = extractTagValue(block, "getcontentlength")?.trim()?.toLongOrNull() ?: 0L
            val createdDate = parseInstant(extractTagValue(block, "creationdate"))
            val updatedDate = parseInstant(extractTagValue(block, "getlastmodified"))
            val displayPath = toDisplayPath(normalizedPath)
            if (!seenPaths.add(displayPath)) {
                throw SecurityBoundaryException(
                    code = "REPEATED_ENTRY",
                    message = "WebDAV PROPFIND response repeated an entry path",
                )
            }

            if (items.size >= NetworkSecurityDefaults.networkWork.maxParsedItems) {
                throw SecurityBoundaryException(
                    code = "PARSED_ITEMS",
                    message = "WebDAV PROPFIND response exceeds the configured item limit",
                )
            }
            items += NetworkFileEntry(
                name = name,
                path = displayPath,
                isDirectory = isDirectory,
                size = if (isDirectory) -1 else size,
                createdDate = if(isDirectory) -1 else createdDate,
                updatedDate = if (isDirectory) -1 else updatedDate,
                isHidden = name.startsWith(".")
            )
        }
        return items
    }

    private fun extractHrefPath(href: String): String {
        val trimmed = href.trim()
        if (trimmed.isEmpty()) return trimmed
        val withoutFragment = trimmed.substringBefore('#').substringBefore('?')
        return if (withoutFragment.contains("://")) {
            runCatching { Url(withoutFragment).encodedPath }.getOrElse { withoutFragment }
        } else {
            withoutFragment
        }
    }

    private fun stripBasePath(path: String): String {
        val normalizedBase = when {
            baseEncodedPath.isBlank() || baseEncodedPath == "/" -> ""
            else -> baseEncodedPath
        }
        val normalizedPath = if (!path.startsWith("/")) "/$path" else path
        return if (normalizedBase.isNotEmpty() && normalizedPath.startsWith(normalizedBase)) {
            normalizedPath.removePrefix(normalizedBase).ifBlank { "/" }
        } else {
            normalizedPath
        }
    }

    private fun decodePath(path: String): String {
        return runCatching { path.decodeURLPart() }.getOrDefault(path)
    }

    private fun baseUrlString(baseUrl: Url): String {
        val port = baseUrl.specifiedPort
        val includePort = port != DEFAULT_PORT && port != baseUrl.protocol.defaultPort
        val portSuffix = if (includePort) ":$port" else ""
        return "${baseUrl.protocol.name}://${baseUrl.host}$portSuffix"
    }

    private fun toDisplayPath(path: String): String {
        return if (network.pathSeparator == "/") path else path.replace("/", network.pathSeparator)
    }

    private fun parseInstant(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        return runCatching { Instant.parse(value.trim()).toEpochMilliseconds() }.getOrDefault(0L)
    }

    private fun extractTagValue(xml: String, tag: String): String? {
        val escaped = Regex.escape(tag)
        val pattern = "(?is)<\\s*(?:\\w+:)?$escaped\\b[^>]*>(.*?)</\\s*(?:\\w+:)?$escaped\\b>"
        return pattern.toRegex()
            .find(xml)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
    }

    private fun unescapeXml(value: String): String {
        return value
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }

    private fun buildTokenHeaderValue(extras: WebDavDriveExtras): String {
        val token = extras.token.trim()
        if (token.isEmpty()) return ""
        val prefix = extras.tokenPrefix.trim()
        return if (prefix.isEmpty()) token else "$prefix $token"
    }

    private companion object {
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:displayname />
    <d:resourcetype />
    <d:getcontentlength />
    <d:getlastmodified />
    <d:creationdate />
  </d:prop>
</d:propfind>
"""
        private val RESPONSE_REGEX = Regex(
            "(?is)<\\s*(?:\\w+:)?response\\b[^>]*>(.*?)</\\s*(?:\\w+:)?response\\b>"
        )
        private val COLLECTION_REGEX = Regex(
            "<\\s*(?:\\w+:)?collection\\b",
            setOf(RegexOption.IGNORE_CASE)
        )
    }
}
