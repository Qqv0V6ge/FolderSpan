package app.filemanager.service.network

import app.filemanager.data.main.network.Network
import app.filemanager.service.http.client.createNoProxyHttpClient
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.collect
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

private const val S3_LIST_DELIMITER = "/"
private const val S3_STREAM_BUFFER_SIZE = 64 * 1024

internal class KtorS3NetworkClient(
    private val network: Network,
    private val overrideClient: HttpClient? = null,
) : NetworkClient {
    private val extras = network.extras.s3
    private val bucketName = extras.bucket.trim()
    private val region = extras.region.trim()
    private val endpointInput: String? = extras.endpoint.trim().ifBlank { network.host.trim() }.ifBlank { null }
    private val forcePathStyle = extras.forcePathStyle
    private val accessKeyId = network.username.trim()
    private val secretAccessKey = network.password
    private val sessionToken = extras.sessionToken.trim().ifBlank { null }

    private val client: HttpClient = overrideClient ?: createNoProxyHttpClient {
        expectSuccess = false
    }
    private val endpointConfig = resolveEndpointConfig()

    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        val normalizedPath = normalizeRemotePath(path)
        val prefix = listPrefixFromPath(normalizedPath)
        val currentComparablePath = comparablePath(normalizedPath)

        return runWithConfig(operation = "列表", detail = normalizedPath) {
            val entriesByPath = LinkedHashMap<String, NetworkFileEntry>()
            var continuationToken: String? = null
            do {
                val query = linkedMapOf(
                    "list-type" to "2",
                    "delimiter" to S3_LIST_DELIMITER
                )
                if (prefix.isNotEmpty()) {
                    query["prefix"] = prefix
                }
                if (!continuationToken.isNullOrBlank()) {
                    query["continuation-token"] = continuationToken
                }

                val response = signedRequest(
                    method = HttpMethod.Get,
                    key = null,
                    query = query
                )
                if (!response.status.isSuccess()) {
                    return@runWithConfig failureWithResponse<List<NetworkFileEntry>>("S3 列表失败", response)
                }
                val page = parseListObjectsPage(response.bodyAsText())

                page.commonPrefixes.forEach { rawPrefix ->
                    val dirKey = rawPrefix.trim().trimEnd('/')
                    if (dirKey.isBlank()) return@forEach
                    val entryPath = "/$dirKey"
                    if (comparablePath(entryPath) == currentComparablePath) return@forEach
                    val dirName = dirKey.substringAfterLast('/', dirKey)
                    if (dirName.isBlank()) return@forEach
                    if (!entriesByPath.containsKey(entryPath)) {
                        entriesByPath[entryPath] = NetworkFileEntry(
                            name = dirName,
                            path = entryPath,
                            isDirectory = true,
                            size = -1L,
                            createdDate = 0L,
                            updatedDate = 0L,
                            isHidden = dirName.startsWith('.')
                        )
                    }
                }

                page.contents.forEach { item ->
                    val key = item.key.trim()
                    if (key.isBlank()) return@forEach
                    if (prefix.isNotEmpty() && !key.startsWith(prefix)) return@forEach
                    val relative = if (prefix.isEmpty()) key else key.removePrefix(prefix)
                    if (relative.isBlank()) return@forEach
                    if (relative.contains('/')) return@forEach

                    val isDirectory = key.endsWith('/')
                    val normalizedKey = if (isDirectory) key.trimEnd('/') else key
                    if (normalizedKey.isBlank()) return@forEach
                    val entryPath = "/$normalizedKey"
                    if (comparablePath(entryPath) == currentComparablePath) return@forEach

                    val name = normalizedKey.substringAfterLast('/', normalizedKey)
                    if (name.isBlank()) return@forEach
                    val updated = parseInstant(item.lastModified)
                    if (!entriesByPath.containsKey(entryPath)) {
                        entriesByPath[entryPath] = NetworkFileEntry(
                            name = name,
                            path = entryPath,
                            isDirectory = isDirectory,
                            size = if (isDirectory) -1L else item.size,
                            createdDate = updated,
                            updatedDate = updated,
                            isHidden = name.startsWith('.')
                        )
                    }
                }

                continuationToken = page.nextContinuationToken
            } while (!continuationToken.isNullOrBlank())

            val entries = entriesByPath.values.toList()
            LogKit.i("S3 列表: $normalizedPath count=${entries.size}")
            Result.success(entries)
        }
    }

    override suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        val key = normalizeObjectKey(remotePath, keepTrailingSlash = false)
        if (key.isBlank()) return Result.failure(IllegalArgumentException("S3 对象路径不能为空"))

        return runWithConfig(operation = "下载", detail = key) {
            val response = signedRequest(method = HttpMethod.Get, key = key)
            if (!response.status.isSuccess()) {
                return@runWithConfig failureWithResponse("S3 下载失败", response)
            }
            val createResult = FileUtils.createFile(localPath)
            if (createResult.isFailure) {
                val error = createResult.exceptionOrNull() ?: Exception("创建文件失败")
                return@runWithConfig Result.failure(error)
            }

            val totalBytes = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                ?: size.coerceAtLeast(0L)
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(S3_STREAM_BUFFER_SIZE)
            var offset = 0L
            while (!channel.isClosedForRead) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read <= 0) break
                val chunk = buffer.copyOf(read)
                val fileSize = if (totalBytes > 0L) totalBytes else offset + read
                val writeResult = FileUtils.writeBytes(localPath, fileSize, chunk, offset)
                if (writeResult.isFailure) {
                    val error = writeResult.exceptionOrNull() ?: Exception("写入失败")
                    return@runWithConfig Result.failure(error)
                }
                offset += read
                val progressTotal = if (totalBytes > 0L) totalBytes else offset
                onProgress(offset, progressTotal)
            }
            val progressTotal = if (totalBytes > 0L) totalBytes else offset
            onProgress(offset, progressTotal)
            LogKit.i("S3 下载成功: $key")
            Result.success(true)
        }
    }

    override suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        val key = normalizeObjectKey(remotePath, keepTrailingSlash = false)
        if (key.isBlank()) return Result.failure(IllegalArgumentException("S3 对象路径不能为空"))

        val localSize = resolveLocalFileSize(localPath, size)
        if (localSize < 0L) {
            return Result.failure(IllegalArgumentException("本地文件不存在: $localPath"))
        }

        return runWithConfig(operation = "上传", detail = key) {
            val response = signedRequest(
                method = HttpMethod.Put,
                key = key,
                extraHeaders = mapOf(
                    HttpHeaders.ContentType to ContentType.Application.OctetStream.toString()
                ),
                bodyBuilder = {
                    setBody(object : OutgoingContent.WriteChannelContent() {
                        override val contentLength: Long? = localSize.takeIf { it >= 0L }

                        override suspend fun writeTo(channel: io.ktor.utils.io.ByteWriteChannel) {
                            var doneBytes = 0L
                            FileUtils.readFileChunks(localPath, 1024L * 1024L).collect { result ->
                                val chunk = result.getOrElse { error -> throw error }.second
                                if (chunk.isEmpty()) return@collect
                                channel.writeFully(chunk)
                                doneBytes += chunk.size
                                val total = if (localSize > 0L) localSize else doneBytes
                                onProgress(doneBytes, total)
                            }
                            val total = if (localSize > 0L) localSize else doneBytes
                            onProgress(doneBytes, total)
                        }
                    })
                }
            )
            if (!response.status.isSuccess()) {
                return@runWithConfig failureWithResponse("S3 上传失败", response)
            }
            LogKit.i("S3 上传成功: $key")
            Result.success(true)
        }
    }

    override suspend fun rename(path: String, newPath: String): Result<Boolean> {
        val sourceKey = normalizeObjectKey(path, keepTrailingSlash = true)
        val targetKey = normalizeObjectKey(newPath, keepTrailingSlash = true)
        if (sourceKey.isBlank() || targetKey.isBlank()) {
            return Result.failure(IllegalArgumentException("S3 路径不能为空"))
        }
        return runWithConfig(operation = "重命名", detail = "$sourceKey -> $targetKey") {
            val sourceIsDirectory = isDirectoryKey(sourceKey)
            if (!sourceIsDirectory) {
                val copy = copyObject(sourceKey, targetKey.trimEnd('/'))
                if (copy.isFailure) return@runWithConfig copy
                val delete = deleteObject(sourceKey.trimEnd('/'))
                if (delete.isFailure) return@runWithConfig delete
            } else {
                val sourcePrefix = ensureDirectoryKey(sourceKey)
                val targetPrefix = ensureDirectoryKey(targetKey)
                val move = movePrefix(sourcePrefix, targetPrefix)
                if (move.isFailure) return@runWithConfig move
            }
            LogKit.i("S3 重命名成功: $sourceKey -> $targetKey")
            Result.success(true)
        }
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        val key = normalizeObjectKey(path, keepTrailingSlash = isDirectory)
        if (key.isBlank()) {
            return Result.failure(IllegalArgumentException("不支持删除 S3 根目录"))
        }
        return runWithConfig(operation = "删除", detail = key) {
            val result = if (isDirectory) {
                deletePrefix(ensureDirectoryKey(key))
            } else {
                deleteObject(key.trimEnd('/'))
            }
            if (result.isFailure) return@runWithConfig result
            LogKit.i("S3 删除成功: $key")
            Result.success(true)
        }
    }

    override suspend fun createFolder(path: String): Result<Boolean> {
        val key = normalizeObjectKey(path, keepTrailingSlash = true)
        if (key.isBlank()) return Result.success(true)
        val folderKey = ensureDirectoryKey(key)
        return runWithConfig(operation = "创建目录", detail = folderKey) {
            val response = signedRequest(
                method = HttpMethod.Put,
                key = folderKey,
                extraHeaders = mapOf(
                    HttpHeaders.ContentType to ContentType.Application.OctetStream.toString()
                ),
                bodyBuilder = { setBody(ByteArray(0)) }
            )
            if (!response.status.isSuccess()) {
                return@runWithConfig failureWithResponse("S3 创建目录失败", response)
            }
            LogKit.i("S3 创建目录成功: $folderKey")
            Result.success(true)
        }
    }

    override suspend fun createFile(path: String): Result<Boolean> {
        val key = normalizeObjectKey(path, keepTrailingSlash = false)
        if (key.isBlank()) return Result.failure(IllegalArgumentException("S3 对象路径不能为空"))
        return runWithConfig(operation = "创建文件", detail = key) {
            val response = signedRequest(
                method = HttpMethod.Put,
                key = key,
                extraHeaders = mapOf(
                    HttpHeaders.ContentType to ContentType.Application.OctetStream.toString()
                ),
                bodyBuilder = { setBody(ByteArray(0)) }
            )
            if (!response.status.isSuccess()) {
                return@runWithConfig failureWithResponse("S3 创建文件失败", response)
            }
            LogKit.i("S3 创建文件成功: $key")
            Result.success(true)
        }
    }

    private suspend fun <T> runWithConfig(
        operation: String,
        detail: String,
        block: suspend () -> Result<T>,
    ): Result<T> {
        if (bucketName.isBlank()) return Result.failure(IllegalArgumentException("S3 Bucket 不能为空"))
        if (accessKeyId.isBlank()) return Result.failure(IllegalArgumentException("S3 Access Key 不能为空"))
        if (secretAccessKey.isBlank()) return Result.failure(IllegalArgumentException("S3 Secret Key 不能为空"))
        if (region.isBlank()) return Result.failure(IllegalArgumentException("S3 Region 不能为空"))

        val endpointLabel = endpointInput ?: "AWS 默认"
        LogKit.i("S3 $operation 开始: $detail")
        LogKit.i("S3 连接: bucket=$bucketName region=$region endpoint=$endpointLabel forcePathStyle=$forcePathStyle")
        return try {
            block()
        } catch (e: Exception) {
            LogKit.w("S3 $operation 失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun signedRequest(
        method: HttpMethod,
        key: String?,
        query: Map<String, String> = emptyMap(),
        extraHeaders: Map<String, String> = emptyMap(),
        signedHeaders: Map<String, String> = emptyMap(),
        bodyBuilder: (HttpRequestBuilder.() -> Unit)? = null,
    ): HttpResponse {
        val now = Clock.System.now().toLocalDateTime(TimeZone.UTC)
        val dateStamp = "${now.year}${twoDigits(now.monthNumber)}${twoDigits(now.dayOfMonth)}"
        val amzDate = "${dateStamp}T${twoDigits(now.hour)}${twoDigits(now.minute)}${twoDigits(now.second)}Z"

        val hostHeader = endpointConfig.hostWithBucket(bucketName)
        val path = endpointConfig.pathForKey(bucketName, key)
        val payloadHash = "UNSIGNED-PAYLOAD"

        val signingHeaders = linkedMapOf(
            "host" to hostHeader,
            "x-amz-content-sha256" to payloadHash,
            "x-amz-date" to amzDate
        )
        if (!sessionToken.isNullOrBlank()) {
            signingHeaders["x-amz-security-token"] = sessionToken
        }
        signedHeaders.forEach { (headerName, value) ->
            signingHeaders[headerName.lowercase()] = value.trim()
        }

        val canonicalQuery = canonicalQueryString(query)
        val canonicalHeaders = signingHeaders.entries
            .sortedBy { it.key }
            .joinToString(separator = "") { (name, value) ->
                "$name:${normalizeHeaderValue(value)}\n"
            }
        val signedHeadersValue = signingHeaders.keys
            .map { it.lowercase() }
            .sorted()
            .joinToString(";")
        val canonicalRequest = buildString {
            append(method.value.uppercase())
            append('\n')
            append(path)
            append('\n')
            append(canonicalQuery)
            append('\n')
            append(canonicalHeaders)
            append('\n')
            append(signedHeadersValue)
            append('\n')
            append(payloadHash)
        }
        val credentialScope = "$dateStamp/$region/s3/aws4_request"
        val stringToSign = buildString {
            append("AWS4-HMAC-SHA256\n")
            append(amzDate)
            append('\n')
            append(credentialScope)
            append('\n')
            append(S3SigV4Crypto.sha256Hex(canonicalRequest.encodeToByteArray()))
        }
        val signingKey = S3SigV4Crypto.signingKey(
            secretKey = secretAccessKey,
            dateStamp = dateStamp,
            region = region,
            service = "s3"
        )
        val signature = S3SigV4Crypto.hmacSha256Hex(signingKey, stringToSign.encodeToByteArray())
        val authorization = "AWS4-HMAC-SHA256 Credential=$accessKeyId/$credentialScope, SignedHeaders=$signedHeadersValue, Signature=$signature"
        val requestUrl = endpointConfig.requestUrl(hostHeader, path, query, ::awsPercentEncode)

        return client.request {
            this.method = method
            url.takeFrom(requestUrl)
            signingHeaders.forEach { (name, value) ->
                header(name, value)
            }
            extraHeaders.forEach { (name, value) ->
                header(name, value)
            }
            header(HttpHeaders.Authorization, authorization)
            bodyBuilder?.invoke(this)
        }
    }

    private suspend fun movePrefix(sourcePrefix: String, targetPrefix: String): Result<Boolean> {
        if (sourcePrefix == targetPrefix) return Result.success(true)
        val sourceKeys = listAllKeys(sourcePrefix).getOrElse { error -> return Result.failure(error) }
        if (sourceKeys.isEmpty()) return Result.success(true)
        sourceKeys.forEach { sourceKey ->
            val suffix = sourceKey.removePrefix(sourcePrefix)
            val targetKey = targetPrefix + suffix
            val copy = copyObject(sourceKey, targetKey)
            if (copy.isFailure) return copy
        }
        return deleteKeys(sourceKeys)
    }

    private suspend fun deletePrefix(prefix: String): Result<Boolean> {
        val keys = listAllKeys(prefix).getOrElse { error -> return Result.failure(error) }
        if (keys.isEmpty()) {
            return deleteObject(prefix).recoverCatching { true }
        }
        return deleteKeys(keys)
    }

    private suspend fun listAllKeys(prefix: String): Result<List<String>> {
        val keys = mutableListOf<String>()
        var continuationToken: String? = null
        do {
            val query = linkedMapOf("list-type" to "2", "prefix" to prefix)
            if (!continuationToken.isNullOrBlank()) {
                query["continuation-token"] = continuationToken
            }
            val response = signedRequest(
                method = HttpMethod.Get,
                key = null,
                query = query
            )
            if (!response.status.isSuccess()) {
                return failureWithResponse<List<String>>("S3 列表失败", response)
            }
            val page = parseListObjectsPage(response.bodyAsText())
            page.contents.forEach { item ->
                val key = item.key.trim()
                if (key.isNotBlank()) keys += key
            }
            continuationToken = page.nextContinuationToken
        } while (!continuationToken.isNullOrBlank())
        return Result.success(keys)
    }

    private suspend fun deleteKeys(keys: List<String>): Result<Boolean> {
        keys.forEach { key ->
            val result = deleteObject(key)
            if (result.isFailure) return result
        }
        return Result.success(true)
    }

    private suspend fun deleteObject(key: String): Result<Boolean> {
        val response = signedRequest(method = HttpMethod.Delete, key = key)
        return if (response.status.isSuccess()) {
            Result.success(true)
        } else {
            failureWithResponse("S3 删除失败", response)
        }
    }

    private suspend fun copyObject(sourceKey: String, targetKey: String): Result<Boolean> {
        val normalizedTarget = targetKey.trimEnd('/').ifBlank {
            return Result.failure(IllegalArgumentException("S3 目标路径不能为空"))
        }
        val copySourceValue = buildCopySource(sourceKey)
        val response = signedRequest(
            method = HttpMethod.Put,
            key = normalizedTarget,
            signedHeaders = mapOf("x-amz-copy-source" to copySourceValue),
            extraHeaders = mapOf("x-amz-copy-source" to copySourceValue)
        )
        return if (response.status.isSuccess()) {
            Result.success(true)
        } else {
            failureWithResponse("S3 复制失败", response)
        }
    }

    private suspend fun isDirectoryKey(key: String): Boolean {
        if (key.endsWith('/')) return true
        val normalizedKey = key.trimEnd('/')
        if (objectExists(normalizedKey)) return false
        val prefix = ensureDirectoryKey(normalizedKey)
        return listHasAnyObject(prefix)
    }

    private suspend fun objectExists(key: String): Boolean {
        val response = runCatching {
            signedRequest(method = HttpMethod.Head, key = key)
        }.getOrElse { return false }
        return response.status.isSuccess()
    }

    private suspend fun listHasAnyObject(prefix: String): Boolean {
        val response = runCatching {
            signedRequest(
                method = HttpMethod.Get,
                key = null,
                query = linkedMapOf(
                    "list-type" to "2",
                    "prefix" to prefix,
                    "max-keys" to "1"
                )
            )
        }.getOrElse { return false }
        if (!response.status.isSuccess()) return false
        val page = parseListObjectsPage(response.bodyAsText())
        return page.contents.isNotEmpty() || page.commonPrefixes.isNotEmpty()
    }

    private suspend fun <T> failureWithResponse(message: String, response: HttpResponse): Result<T> {
        val body = runCatching { response.bodyAsText() }.getOrElse { "" }
        val errorMessage = buildString {
            append(message)
            append(": HTTP ")
            append(response.status.value)
            if (body.isNotBlank()) {
                append(' ')
                append(body.trim())
            }
        }
        LogKit.w(errorMessage)
        return Result.failure(Exception(errorMessage))
    }

    private fun resolveLocalFileSize(localPath: String, hintedSize: Long): Long {
        if (hintedSize >= 0L) {
            return hintedSize
        }
        return FileUtils.getFile(localPath).getOrNull()?.size ?: -1L
    }

    private fun resolveEndpointConfig(): S3EndpointConfig {
        if (!endpointInput.isNullOrBlank()) {
            val parsed = Url(endpointInput)
            val port = parsed.port.takeIf { it != parsed.protocol.defaultPort }
            return S3EndpointConfig(
                protocol = parsed.protocol,
                host = parsed.host,
                port = port,
                basePath = parsed.encodedPath.trimEnd('/'),
                pathStyle = forcePathStyle
            )
        }
        val resolvedHost = if (region.isBlank()) {
            "s3.amazonaws.com"
        } else {
            "s3.$region.amazonaws.com"
        }
        return S3EndpointConfig(
            protocol = io.ktor.http.URLProtocol.HTTPS,
            host = resolvedHost,
            port = null,
            basePath = "",
            pathStyle = forcePathStyle
        )
    }

    private fun normalizeRemotePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return "/"
        val normalized = if (network.pathSeparator != "/") {
            trimmed.replace(network.pathSeparator, "/")
        } else {
            trimmed
        }
        return if (normalized.startsWith('/')) normalized else "/$normalized"
    }

    private fun normalizeObjectKey(path: String, keepTrailingSlash: Boolean): String {
        val normalizedPath = normalizeRemotePath(path)
        var key = normalizedPath.removePrefix("/").trim()
        if (!keepTrailingSlash) {
            key = key.trimEnd('/')
        }
        return key
    }

    private fun listPrefixFromPath(path: String): String {
        val key = normalizeObjectKey(path, keepTrailingSlash = true)
        if (key.isBlank()) return ""
        return ensureDirectoryKey(key)
    }

    private fun ensureDirectoryKey(key: String): String {
        if (key.isBlank()) return ""
        return if (key.endsWith('/')) key else "$key/"
    }

    private fun comparablePath(path: String): String {
        val normalized = normalizeRemotePath(path)
        return if (normalized == "/") normalized else normalized.trimEnd('/')
    }

    private fun buildCopySource(sourceKey: String): String {
        val encodedKey = sourceKey
            .split('/')
            .joinToString("/") { segment -> segment.encodeURLPathPart() }
        return "$bucketName/$encodedKey"
    }

    private fun parseListObjectsPage(xml: String): ListObjectsPage {
        val commonPrefixes = COMMON_PREFIX_REGEX.findAll(xml)
            .mapNotNull { match ->
                match.groupValues.getOrNull(1)?.trim()?.let(::unescapeXml)
            }
            .filter { item -> item.isNotBlank() }
            .toList()

        val contents = CONTENTS_REGEX.findAll(xml).mapNotNull { match ->
            val block = match.groupValues.getOrNull(1) ?: return@mapNotNull null
            val key = extractTagValue(block, "Key")?.let(::unescapeXml)?.trim().orEmpty()
            if (key.isBlank()) return@mapNotNull null
            val size = extractTagValue(block, "Size")?.trim()?.toLongOrNull() ?: 0L
            val lastModified = extractTagValue(block, "LastModified")?.trim().orEmpty()
            S3ObjectItem(key = key, size = size, lastModified = lastModified)
        }.toList()

        val nextContinuationToken = extractTagValue(xml, "NextContinuationToken")
            ?.let(::unescapeXml)
            ?.trim()
            ?.ifBlank { null }
        return ListObjectsPage(
            commonPrefixes = commonPrefixes,
            contents = contents,
            nextContinuationToken = nextContinuationToken
        )
    }

    private fun extractTagValue(xml: String, tag: String): String? {
        val escaped = Regex.escape(tag)
        val pattern = "(?is)<\\s*$escaped\\b[^>]*>(.*?)</\\s*$escaped\\b>"
        return pattern.toRegex()
            .find(xml)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
    }

    private fun parseInstant(value: String): Long {
        if (value.isBlank()) return 0L
        return runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrDefault(0L)
    }

    private fun unescapeXml(value: String): String {
        return value
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }

    private fun canonicalQueryString(query: Map<String, String>): String {
        return query.entries
            .sortedWith(compareBy<Map.Entry<String, String>> { it.key }.thenBy { it.value })
            .joinToString("&") { (name, value) ->
                "${awsPercentEncode(name)}=${awsPercentEncode(value)}"
            }
    }

    private fun awsPercentEncode(value: String): String {
        return value.encodeToByteArray().joinToString(separator = "") { byte ->
            val intValue = byte.toInt() and 0xff
            when (intValue.toChar()) {
                in 'A'..'Z', in 'a'..'z', in '0'..'9', '-', '_', '.', '~' -> intValue.toChar().toString()
                else -> "%${intValue.toString(16).uppercase().padStart(2, '0')}"
            }
        }
    }

    private fun normalizeHeaderValue(value: String): String {
        return value.trim().replace(Regex("\\s+"), " ")
    }

    private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

    private data class S3EndpointConfig(
        val protocol: io.ktor.http.URLProtocol,
        val host: String,
        val port: Int?,
        val basePath: String,
        val pathStyle: Boolean,
    ) {
        fun hostWithBucket(bucket: String): String {
            return if (pathStyle) host else "$bucket.$host"
        }

        fun pathForKey(bucket: String, key: String?): String {
            val pathSegments = mutableListOf<String>()
            val cleanedBase = basePath.trim('/').takeIf { it.isNotBlank() }
            if (cleanedBase != null) {
                pathSegments += cleanedBase.split('/').filter { it.isNotBlank() }
            }
            if (pathStyle) {
                pathSegments += bucket
            }
            val normalizedKey = key?.trim()?.trim('/')?.takeIf { it.isNotBlank() }
            if (normalizedKey != null) {
                pathSegments += normalizedKey.split('/').map { segment -> segment.encodeURLPathPart() }
            }
            return if (pathSegments.isEmpty()) {
                "/"
            } else {
                "/${pathSegments.joinToString("/")}"
            }
        }

        fun requestUrl(
            hostWithBucket: String,
            path: String,
            query: Map<String, String>,
            encoder: (String) -> String,
        ): String {
            val portSuffix = port?.let { ":$it" }.orEmpty()
            val queryString = if (query.isEmpty()) {
                ""
            } else {
                query.entries.joinToString("&", prefix = "?") { (name, value) ->
                    "${encoder(name)}=${encoder(value)}"
                }
            }
            return "${protocol.name}://$hostWithBucket$portSuffix$path$queryString"
        }
    }

    private data class S3ObjectItem(
        val key: String,
        val size: Long,
        val lastModified: String,
    )

    private data class ListObjectsPage(
        val commonPrefixes: List<String>,
        val contents: List<S3ObjectItem>,
        val nextContinuationToken: String?,
    )

    private companion object {
        private val COMMON_PREFIX_REGEX = Regex(
            "(?is)<\\s*CommonPrefixes\\b[^>]*>\\s*<\\s*Prefix\\b[^>]*>(.*?)</\\s*Prefix\\b>\\s*</\\s*CommonPrefixes\\b>"
        )
        private val CONTENTS_REGEX = Regex(
            "(?is)<\\s*Contents\\b[^>]*>(.*?)</\\s*Contents\\b>"
        )
    }
}

private object S3SigV4Crypto {
    private val K = intArrayOf(
        0x428a2f98.toInt(), 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
        0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
        0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
        0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da.toInt(),
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
        0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
        0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
        0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
        0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee.toInt(), 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
        0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt()
    )

    fun sha256Hex(data: ByteArray): String = toHex(sha256(data))

    fun hmacSha256Hex(key: ByteArray, data: ByteArray): String = toHex(hmacSha256(key, data))

    fun signingKey(secretKey: String, dateStamp: String, region: String, service: String): ByteArray {
        val kSecret = ("AWS4$secretKey").encodeToByteArray()
        val kDate = hmacSha256(kSecret, dateStamp.encodeToByteArray())
        val kRegion = hmacSha256(kDate, region.encodeToByteArray())
        val kService = hmacSha256(kRegion, service.encodeToByteArray())
        return hmacSha256(kService, "aws4_request".encodeToByteArray())
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val blockSize = 64
        val normalizedKey = if (key.size > blockSize) sha256(key) else key
        val keyBlock = ByteArray(blockSize)
        normalizedKey.copyInto(keyBlock)

        val oKeyPad = ByteArray(blockSize)
        val iKeyPad = ByteArray(blockSize)
        for (i in 0 until blockSize) {
            oKeyPad[i] = (keyBlock[i].toInt() xor 0x5c).toByte()
            iKeyPad[i] = (keyBlock[i].toInt() xor 0x36).toByte()
        }
        val inner = sha256(iKeyPad + data)
        return sha256(oKeyPad + inner)
    }

    private fun sha256(input: ByteArray): ByteArray {
        val h = intArrayOf(
            0x6a09e667,
            0xbb67ae85.toInt(),
            0x3c6ef372,
            0xa54ff53a.toInt(),
            0x510e527f,
            0x9b05688c.toInt(),
            0x1f83d9ab,
            0x5be0cd19
        )

        val padded = padSha256(input)
        val w = IntArray(64)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                val j = offset + i * 4
                w[i] = ((padded[j].toInt() and 0xff) shl 24) or
                        ((padded[j + 1].toInt() and 0xff) shl 16) or
                        ((padded[j + 2].toInt() and 0xff) shl 8) or
                        (padded[j + 3].toInt() and 0xff)
            }
            for (i in 16 until 64) {
                val s0 = rotr(w[i - 15], 7) xor rotr(w[i - 15], 18) xor (w[i - 15] ushr 3)
                val s1 = rotr(w[i - 2], 17) xor rotr(w[i - 2], 19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }

            var a = h[0]
            var b = h[1]
            var c = h[2]
            var d = h[3]
            var e = h[4]
            var f = h[5]
            var g = h[6]
            var hh = h[7]

            for (i in 0 until 64) {
                val s1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = hh + s1 + ch + K[i] + w[i]
                val s0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj

                hh = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }

            h[0] += a
            h[1] += b
            h[2] += c
            h[3] += d
            h[4] += e
            h[5] += f
            h[6] += g
            h[7] += hh

            offset += 64
        }

        val out = ByteArray(32)
        for (i in h.indices) {
            val value = h[i]
            out[i * 4] = (value ushr 24).toByte()
            out[i * 4 + 1] = (value ushr 16).toByte()
            out[i * 4 + 2] = (value ushr 8).toByte()
            out[i * 4 + 3] = value.toByte()
        }
        return out
    }

    private fun padSha256(input: ByteArray): ByteArray {
        val bitLength = input.size.toLong() * 8L
        val withOne = input.size + 1
        val padZeros = ((56 - (withOne % 64)) + 64) % 64
        val totalSize = withOne + padZeros + 8
        val out = ByteArray(totalSize)
        input.copyInto(out)
        out[input.size] = 0x80.toByte()
        for (i in 0 until 8) {
            out[totalSize - 1 - i] = ((bitLength ushr (8 * i)) and 0xff).toByte()
        }
        return out
    }

    private fun rotr(value: Int, bits: Int): Int = (value ushr bits) or (value shl (32 - bits))

    private fun toHex(bytes: ByteArray): String {
        return bytes.joinToString(separator = "") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }
}
