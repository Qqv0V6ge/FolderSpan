package app.filemanager.service.network

import app.filemanager.data.main.network.Network
import app.filemanager.utils.LogKit
import aws.sdk.kotlin.services.s3.S3Client
import aws.sdk.kotlin.services.s3.model.CopyObjectRequest
import aws.sdk.kotlin.services.s3.model.Delete
import aws.sdk.kotlin.services.s3.model.DeleteObjectRequest
import aws.sdk.kotlin.services.s3.model.DeleteObjectsRequest
import aws.sdk.kotlin.services.s3.model.GetObjectRequest
import aws.sdk.kotlin.services.s3.model.HeadObjectRequest
import aws.sdk.kotlin.services.s3.model.ListObjectsV2Request
import aws.sdk.kotlin.services.s3.model.ObjectIdentifier
import aws.sdk.kotlin.services.s3.model.PutObjectRequest
import aws.smithy.kotlin.runtime.auth.awscredentials.Credentials
import aws.smithy.kotlin.runtime.auth.awscredentials.CredentialsProvider
import aws.smithy.kotlin.runtime.collections.Attributes
import aws.smithy.kotlin.runtime.content.FileContent
import aws.smithy.kotlin.runtime.content.asByteStream
import aws.smithy.kotlin.runtime.content.toFlow
import aws.smithy.kotlin.runtime.net.url.Url
import aws.smithy.kotlin.runtime.time.epochMilliseconds
import io.ktor.http.encodeURLPathPart
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.collect

private const val S3_LIST_DELIMITER = "/"
private const val S3_DELETE_MAX_KEYS = 1000
private const val S3_STREAM_BUFFER_SIZE = 64 * 1024

internal class S3NetworkClient(private val network: Network) : NetworkClient {
    private val extras = network.extras.s3
    private val bucketName = extras.bucket.trim()
    private val region = extras.region.trim()
    private val endpoint: String? = extras.endpoint.trim().ifBlank { network.host.trim() }.ifBlank { null }
    private val forcePathStyle = extras.forcePathStyle

    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        val normalizedPath = normalizeRemotePath(path)
        val prefix = listPrefixFromPath(normalizedPath)
        val currentComparablePath = comparablePath(normalizedPath)
        return runWithClient(operation = "列表", detail = normalizedPath) { client ->
            val entriesByPath = LinkedHashMap<String, NetworkFileEntry>()
            var continuationToken: String? = null
            do {
                val response = client.listObjectsV2(
                    ListObjectsV2Request {
                        bucket = bucketName
                        delimiter = S3_LIST_DELIMITER
                        if (prefix.isNotEmpty()) {
                            this.prefix = prefix
                        }
                        continuationToken?.let { token -> this.continuationToken = token }
                    }
                )

                response.commonPrefixes.orEmpty().forEach { commonPrefix ->
                    val rawPrefix = commonPrefix.prefix?.trim().orEmpty()
                    if (rawPrefix.isBlank()) return@forEach
                    val dirKey = rawPrefix.trimEnd('/')
                    if (dirKey.isBlank()) return@forEach
                    val entryPath = "/$dirKey"
                    if (comparablePath(entryPath) == currentComparablePath) return@forEach
                    val dirName = dirKey.substringAfterLast('/', dirKey)
                    if (dirName.isBlank()) return@forEach
                    entriesByPath.putIfAbsent(
                        entryPath,
                        NetworkFileEntry(
                            name = dirName,
                            path = entryPath,
                            isDirectory = true,
                            size = -1L,
                            createdDate = 0L,
                            updatedDate = 0L,
                            isHidden = dirName.startsWith('.')
                        )
                    )
                }

                response.contents.orEmpty().forEach { item ->
                    val key = item.key?.trim().orEmpty()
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
                    val updated = item.lastModified?.epochMilliseconds ?: 0L
                    println("item = ${item.size}")
                    entriesByPath.putIfAbsent(
                        entryPath,
                        NetworkFileEntry(
                            name = name,
                            path = entryPath,
                            isDirectory = isDirectory,
                            size = if (isDirectory) -1L else (item.size ?: 0L),
                            createdDate = updated,
                            updatedDate = updated,
                            isHidden = name.startsWith('.')
                        )
                    )
                }

                continuationToken = response.nextContinuationToken
            } while (continuationToken != null)

            val entries = entriesByPath.values.toList()
            LogKit.i("S3 列表: $normalizedPath count=${entries.size}")
            entries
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
        return runWithClient(operation = "下载", detail = key) { client ->
            client.getObject(
                GetObjectRequest {
                    bucket = bucketName
                    this.key = key
                }
            ) { response ->
                val body = response.body ?: throw IllegalStateException("S3 下载失败: 对象内容为空")
                val totalBytes = response.contentLength ?: size.coerceAtLeast(0L)
                FileOutputStream(localPath).use { output ->
                    var doneBytes = 0L
                    body.toFlow(S3_STREAM_BUFFER_SIZE.toLong()).collect { bytes ->
                        if (bytes.isEmpty()) return@collect
                        output.write(bytes)
                        doneBytes += bytes.size
                        val progressTotal = if (totalBytes > 0L) totalBytes else doneBytes
                        onProgress(doneBytes, progressTotal)
                    }
                    val progressTotal = if (totalBytes > 0L) totalBytes else doneBytes
                    onProgress(doneBytes, progressTotal)
                }
            }
            LogKit.i("S3 下载成功: $key")
            true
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
        val sourceFile = File(localPath)
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return Result.failure(IllegalArgumentException("本地文件不存在: $localPath"))
        }
        val fileSize = sourceFile.length()
        return runWithClient(operation = "上传", detail = key) { client ->
            client.putObject(
                PutObjectRequest {
                    bucket = bucketName
                    this.key = key
                    body = FileContent(sourceFile)
                    contentLength = fileSize
                }
            )
            onProgress(fileSize, if (size > 0L) size else fileSize)
            LogKit.i("S3 上传成功: $key")
            true
        }
    }

    override suspend fun rename(path: String, newPath: String): Result<Boolean> {
        val sourceKey = normalizeObjectKey(path, keepTrailingSlash = true)
        val targetKey = normalizeObjectKey(newPath, keepTrailingSlash = true)
        if (sourceKey.isBlank() || targetKey.isBlank()) {
            return Result.failure(IllegalArgumentException("S3 路径不能为空"))
        }
        return runWithClient(operation = "重命名", detail = "$sourceKey -> $targetKey") { client ->
            val sourceIsDirectory = isDirectoryKey(client, sourceKey)
            if (!sourceIsDirectory) {
                copyObject(client, sourceKey, targetKey.trimEnd('/'))
                client.deleteObject(
                    DeleteObjectRequest {
                        bucket = bucketName
                        key = sourceKey.trimEnd('/')
                    }
                )
            } else {
                val sourcePrefix = ensureDirectoryKey(sourceKey)
                val targetPrefix = ensureDirectoryKey(targetKey)
                movePrefix(client, sourcePrefix, targetPrefix)
            }
            LogKit.i("S3 重命名成功: $sourceKey -> $targetKey")
            true
        }
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        val key = normalizeObjectKey(path, keepTrailingSlash = isDirectory)
        if (key.isBlank()) {
            return Result.failure(IllegalArgumentException("不支持删除 S3 根目录"))
        }
        return runWithClient(operation = "删除", detail = key) { client ->
            if (isDirectory) {
                deletePrefix(client, ensureDirectoryKey(key))
            } else {
                client.deleteObject(
                    DeleteObjectRequest {
                        bucket = bucketName
                        this.key = key.trimEnd('/')
                    }
                )
            }
            LogKit.i("S3 删除成功: $key")
            true
        }
    }

    override suspend fun createFolder(path: String): Result<Boolean> {
        val key = normalizeObjectKey(path, keepTrailingSlash = true)
        if (key.isBlank()) return Result.success(true)
        val folderKey = ensureDirectoryKey(key)
        return runWithClient(operation = "创建目录", detail = folderKey) { client ->
            client.putObject(
                PutObjectRequest {
                    bucket = bucketName
                    this.key = folderKey
                    body = ByteArray(0).asByteStream()
                    contentLength = 0L
                }
            )
            LogKit.i("S3 创建目录成功: $folderKey")
            true
        }
    }

    override suspend fun createFile(path: String): Result<Boolean> {
        val key = normalizeObjectKey(path, keepTrailingSlash = false)
        if (key.isBlank()) return Result.failure(IllegalArgumentException("S3 对象路径不能为空"))
        return runWithClient(operation = "创建文件", detail = key) { client ->
            client.putObject(
                PutObjectRequest {
                    bucket = bucketName
                    this.key = key
                    body = ByteArray(0).asByteStream()
                    contentLength = 0L
                }
            )
            LogKit.i("S3 创建文件成功: $key")
            true
        }
    }

    private suspend fun <T> runWithClient(
        operation: String,
        detail: String,
        block: suspend (S3Client) -> T,
    ): Result<T> {
        val accessKeyId = network.username.trim()
        if (bucketName.isBlank()) return Result.failure(IllegalArgumentException("S3 Bucket 不能为空"))
        if (accessKeyId.isBlank()) return Result.failure(IllegalArgumentException("S3 Access Key 不能为空"))
        if (network.password.isBlank()) return Result.failure(IllegalArgumentException("S3 Secret Key 不能为空"))

        val endpointLabel = endpoint ?: "AWS 默认"
        LogKit.i("S3 $operation 开始: $detail")
        val regionLabel = region.ifBlank { "(empty)" }
        LogKit.i("S3 连接: bucket=$bucketName region=$regionLabel endpoint=$endpointLabel forcePathStyle=$forcePathStyle")

        return try {
            val client = S3Client.fromEnvironment {
                if (this@S3NetworkClient.region.isNotBlank()) {
                    this.region = this@S3NetworkClient.region
                }
                this.forcePathStyle = this@S3NetworkClient.forcePathStyle
                this.credentialsProvider = staticCredentialsProvider(
                    accessKeyId = accessKeyId,
                    secretAccessKey = network.password,
                    sessionToken = extras.sessionToken.trim().ifBlank { null }
                )
                endpoint?.let { endpointValue ->
                    endpointUrl = Url.parse(endpointValue)
                }
            }
            try {
                LogKit.i("S3 已连接: bucket=$bucketName")
                Result.success(block(client))
            } finally {
                runCatching { client.close() }
            }
        } catch (e: Exception) {
            LogKit.w("S3 $operation 失败: ${e.message}", e)
            Result.failure(e)
        }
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

    private suspend fun movePrefix(client: S3Client, sourcePrefix: String, targetPrefix: String) {
        if (sourcePrefix == targetPrefix) return
        val sourceKeys = listAllKeys(client, sourcePrefix)
        if (sourceKeys.isEmpty()) {
            return
        }
        sourceKeys.forEach { sourceKey ->
            val suffix = sourceKey.removePrefix(sourcePrefix)
            val targetKey = targetPrefix + suffix
            copyObject(client, sourceKey, targetKey)
        }
        deleteKeys(client, sourceKeys)
    }

    private suspend fun deletePrefix(client: S3Client, prefix: String) {
        val keys = listAllKeys(client, prefix)
        if (keys.isEmpty()) {
            // 兼容仅存在目录占位对象的情况
            runCatching {
                client.deleteObject(
                    DeleteObjectRequest {
                        bucket = bucketName
                        key = prefix
                    }
                )
            }
            return
        }
        deleteKeys(client, keys)
    }

    private suspend fun listAllKeys(client: S3Client, prefix: String): List<String> {
        val keys = mutableListOf<String>()
        var continuationToken: String? = null
        do {
            val response = client.listObjectsV2(
                ListObjectsV2Request {
                    bucket = bucketName
                    this.prefix = prefix
                    continuationToken?.let { token -> this.continuationToken = token }
                }
            )
            response.contents.orEmpty().forEach { item ->
                val key = item.key?.trim().orEmpty()
                if (key.isNotBlank()) keys.add(key)
            }
            continuationToken = response.nextContinuationToken
        } while (continuationToken != null)
        return keys
    }

    private suspend fun deleteKeys(client: S3Client, keys: List<String>) {
        keys.chunked(S3_DELETE_MAX_KEYS).forEach { batch ->
            client.deleteObjects(
                DeleteObjectsRequest {
                    bucket = bucketName
                    delete = Delete {
                        objects = batch.map { keyValue ->
                            ObjectIdentifier {
                                key = keyValue
                            }
                        }
                        quiet = true
                    }
                }
            )
        }
    }

    private suspend fun copyObject(client: S3Client, sourceKey: String, targetKey: String) {
        val normalizedTarget = targetKey.trimEnd('/').ifBlank {
            throw IllegalArgumentException("S3 目标路径不能为空")
        }
        client.copyObject(
            CopyObjectRequest {
                bucket = bucketName
                key = normalizedTarget
                copySource = buildCopySource(sourceKey)
            }
        )
    }

    private fun buildCopySource(sourceKey: String): String {
        val encodedKey = sourceKey
            .split('/')
            .joinToString("/") { segment -> segment.encodeURLPathPart() }
        return "$bucketName/$encodedKey"
    }

    private suspend fun isDirectoryKey(client: S3Client, key: String): Boolean {
        if (key.endsWith('/')) return true
        val normalizedKey = key.trimEnd('/')
        if (objectExists(client, normalizedKey)) return false
        val prefix = ensureDirectoryKey(normalizedKey)
        return listHasAnyObject(client, prefix)
    }

    private suspend fun objectExists(client: S3Client, key: String): Boolean {
        return runCatching {
            client.headObject(
                HeadObjectRequest {
                    bucket = bucketName
                    this.key = key
                }
            )
            true
        }.getOrDefault(false)
    }

    private suspend fun listHasAnyObject(client: S3Client, prefix: String): Boolean {
        val response = client.listObjectsV2(
            ListObjectsV2Request {
                bucket = bucketName
                this.prefix = prefix
                maxKeys = 1
            }
        )
        return (response.keyCount ?: 0) > 0
    }

    private fun staticCredentialsProvider(
        accessKeyId: String,
        secretAccessKey: String,
        sessionToken: String?,
    ): CredentialsProvider {
        return object : CredentialsProvider {
            override suspend fun resolve(attributes: Attributes): Credentials {
                return Credentials(
                    accessKeyId = accessKeyId,
                    secretAccessKey = secretAccessKey,
                    sessionToken = sessionToken,
                    providerName = "NetworkS3"
                )
            }
        }
    }
}
