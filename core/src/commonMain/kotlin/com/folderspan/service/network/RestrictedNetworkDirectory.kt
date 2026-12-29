package com.folderspan.service.network

import com.folderspan.data.main.network.NetworkProtocol
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The owner must still validate its authorization and connection identity on each invocation. */
interface RestrictedNetworkDirectory {
    val active: Boolean
    val canCreate: Boolean
    suspend fun list(path: String): List<RestrictedNetworkEntry>
    suspend fun stat(path: String): RestrictedNetworkEntry
    suspend fun read(path: String, offset: Long, length: Int): RestrictedNetworkRead
    suspend fun create(path: String, bytes: ByteArray): RestrictedNetworkEntry
}

// Opaque versions are only for comparing observations in the host. Do not serialize them for extensions.
class RestrictedNetworkEntry internal constructor(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val updatedAt: Long,
    val version: String,
) {
    val name: String get() = path.substringAfterLast('/')
}

class RestrictedNetworkRead internal constructor(val entry: RestrictedNetworkEntry, val bytes: ByteArray) {
    val version: String get() = entry.version
}

class RestrictedNetworkException internal constructor(val code: String) : Exception(code)

internal fun restrictedFailure(code: String = "io_error"): Nothing = throw RestrictedNetworkException(code)

internal class RestrictedS3Call(
    val method: HttpMethod,
    val key: String?,
    val query: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val limit: Int = 0,
) {
    suspend fun receive(response: HttpResponse): RestrictedS3Reply {
        val expected = if (HttpHeaders.Range in headers) 206 else 200
        when (response.status.value) {
            401, 403 -> restrictedFailure("permission_denied")
            404 -> restrictedFailure("not_found")
            409, 412, 416 -> restrictedFailure("conflict")
            429 -> restrictedFailure("resource_exhausted")
            in 300..399, 405, 501 -> restrictedFailure("unsupported")
            expected -> Unit
            else -> restrictedFailure()
        }
        val fields = response.headers
        if (fields.names().any { name ->
                name.startsWith("x-amz-meta-", ignoreCase = true) ||
                    name.lowercase() in setOf("location", "x-amz-delete-marker", "x-amz-website-redirect-location")
            } || fields[HttpHeaders.ContentEncoding]?.lowercase()?.let { it != "identity" } == true ||
            fields[HttpHeaders.ContentType]?.substringBefore(';')?.lowercase() in setOf(
                "application/x-directory", "application/x-symlink", "inode/symlink", "inode/directory",
            )
        ) restrictedFailure("unsupported")
        if (method == HttpMethod.Head) return RestrictedS3Reply(fields, byteArrayOf())
        val length = fields[HttpHeaders.ContentLength]?.let { it.toLongOrNull() ?: restrictedFailure() }
        if (length != null && length !in 0L..limit.toLong()) restrictedFailure("resource_exhausted")
        val input = response.bodyAsChannel()
        val data = ByteArray(limit + 1)
        var count = 0
        while (!input.isClosedForRead) {
            val read = input.readAvailable(data, count, data.size - count)
            if (read < 0) break
            count += read
            if (count > limit) restrictedFailure("resource_exhausted")
        }
        input.closedCause?.let { throw it }
        if (length != null && count.toLong() != length) restrictedFailure()
        return RestrictedS3Reply(fields, data.copyOf(count))
    }
}

internal class RestrictedS3Reply(val headers: Headers, val bytes: ByteArray) {
    fun header(name: String): String = headers.getAll(name)?.singleOrNull() ?: restrictedFailure()
    fun version(): String = restrictedVersion(header(HttpHeaders.ETag))
    fun modified(): Long = headers[HttpHeaders.LastModified]?.fromHttpToGmtDate()?.timestamp ?: 0L
}

private val strongVersion = Regex("\"[a-zA-Z0-9._-]{1,128}\"")
internal fun restrictedVersion(value: String): String =
    value.takeIf(strongVersion::matches) ?: restrictedFailure("unsupported")

private const val MAX_READ = 1024 * 1024
private const val MAX_CREATE = 24 * 1024
internal const val MAX_S3_LIST_BYTES = 48 * 1024
internal const val MAX_S3_ITEMS = 128
internal const val MAX_S3_SIZE = 9_007_199_254_740_991L

internal class RestrictedS3Directory private constructor(
    private val root: String,
    private val bucket: String,
    private val trustedCreate: Boolean,
    private val connected: () -> Boolean,
    private val send: suspend (RestrictedS3Call) -> RestrictedS3Reply,
) : RestrictedNetworkDirectory {
    override val active: Boolean get() = connected()
    override val canCreate: Boolean get() = active && trustedCreate

    companion object {
        private val validEndpoint = Regex("""https://[a-zA-Z0-9][a-zA-Z0-9.-]*(?::[1-9][0-9]{0,4})?/?""")
        private val validRegion = Regex("[a-z0-9][a-z0-9-]{0,62}")
        private val awsRegion = Regex("[a-z]{2}(-[a-z0-9]+)+-[0-9]+")
        private val validBucket = Regex("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")

        fun open(
            config: NetworkConnectionConfig,
            root: String,
            connected: () -> Boolean,
            send: suspend (RestrictedS3Call) -> RestrictedS3Reply,
        ): RestrictedNetworkDirectory? {
            val s3 = config.extras.s3
            if (!connected() || config.protocol != NetworkProtocol.S3.name || config.pathSeparator != "/" ||
                config.extras.contentEncryption != null || config.username.isBlank() || config.password.isBlank() ||
                !validBucket.matches(s3.bucket) || !validRegion.matches(s3.region) || !safeS3Path(root)
            ) return null
            val endpoint = s3.endpoint.ifBlank { config.host }
            if (!validEndpoint.matches(endpoint) || endpoint.trimEnd('/') != config.host.trimEnd('/')) return null
            val trusted = awsRegion.matches(s3.region) && endpoint.trimEnd('/') == "https://s3." + s3.region + ".amazonaws.com"
            return RestrictedS3Directory(root, s3.bucket, trusted, connected, send)
        }
    }

    private fun check(path: String) {
        if (!active) restrictedFailure("not_connected")
        if (!safeS3Path(path) || path != root && !path.startsWith("$root/")) restrictedFailure("permission_denied")
    }

    private suspend fun request(call: RestrictedS3Call): RestrictedS3Reply {
        if (!active) restrictedFailure("not_connected")
        currentCoroutineContext().ensureActive()
        val reply = send(call)
        currentCoroutineContext().ensureActive()
        if (!active) restrictedFailure("not_connected")
        return reply
    }

    private suspend fun <T> guard(path: String, run: suspend () -> T): T {
        try {
            check(path)
            return run()
        } catch (failure: RestrictedNetworkException) {
            throw failure
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            restrictedFailure(if (active) "io_error" else "not_connected")
        } catch (_: Exception) {
            // Transport errors can contain signed requests, URLs and response fragments.
            restrictedFailure(if (active) "io_error" else "not_connected")
        }
    }

    private suspend fun page(path: String, probe: Boolean): RestrictedS3Page {
        val prefix = path.drop(1) + "/"
        val limit = if (probe) 1 else MAX_S3_ITEMS + 1
        val reply = request(RestrictedS3Call(
            HttpMethod.Get, key = null,
            query = mapOf("list-type" to "2", "prefix" to prefix, "delimiter" to "/", "max-keys" to limit.toString()),
            limit = MAX_S3_LIST_BYTES,
        ))
        return parseRestrictedPage(reply.bytes, bucket, prefix, probe)
    }

    override suspend fun list(path: String): List<RestrictedNetworkEntry> = guard(path) {
        val page = page(path, probe = false)
        if (!page.exists) restrictedFailure("not_found")
        page.entries
    }

    private suspend fun head(path: String): RestrictedNetworkEntry {
        if (path == root) restrictedFailure("not_found")
        val reply = request(RestrictedS3Call(HttpMethod.Head, key = path.drop(1)))
        val size = reply.header(HttpHeaders.ContentLength).toLongOrNull()?.takeIf { it in 0..MAX_S3_SIZE }
            ?: restrictedFailure()
        return RestrictedNetworkEntry(path, false, size, reply.modified(), reply.version())
    }

    override suspend fun stat(path: String): RestrictedNetworkEntry = guard(path) {
        try {
            head(path)
        } catch (failure: RestrictedNetworkException) {
            if (failure.code != "not_found" || !page(path, probe = true).exists) throw failure
            RestrictedNetworkEntry(path, true, 0, 0, "")
        }
    }

    override suspend fun read(path: String, offset: Long, length: Int): RestrictedNetworkRead = guard(path) {
        if (path == root || offset < 0 || length !in 1..MAX_READ) restrictedFailure("invalid_argument")
        val entry = head(path)
        if (offset > entry.size) restrictedFailure("invalid_argument")
        val count = minOf(length.toLong(), entry.size - offset).toInt()
        if (count == 0) return@guard RestrictedNetworkRead(entry, byteArrayOf())
        val end = offset + count - 1
        val reply = request(RestrictedS3Call(
            HttpMethod.Get, key = path.drop(1), limit = count,
            headers = mapOf(HttpHeaders.Range to "bytes=$offset-$end", HttpHeaders.IfMatch to entry.version),
        ))
        if (reply.version() != entry.version || reply.header(HttpHeaders.ContentRange) != "bytes $offset-$end/" + entry.size ||
            reply.bytes.size != count
        ) restrictedFailure("conflict")
        RestrictedNetworkRead(entry, reply.bytes)
    }

    override suspend fun create(path: String, bytes: ByteArray): RestrictedNetworkEntry = guard(path) {
        if (!canCreate) restrictedFailure("unsupported")
        if (path == root) restrictedFailure("permission_denied")
        if (bytes.size > MAX_CREATE) restrictedFailure("resource_exhausted")
        val content = bytes.copyOf()
        if (page(path, probe = true).exists) restrictedFailure("conflict")
        val reply = request(RestrictedS3Call(
            HttpMethod.Put, key = path.drop(1), body = content, headers = mapOf(HttpHeaders.IfNoneMatch to "*"),
        ))
        RestrictedNetworkEntry(path, false, content.size.toLong(), reply.modified(), reply.version())
    }
}

internal fun safeS3Path(path: String): Boolean {
    if (path.length !in 2..1025 || !path.startsWith('/')) return false
    return try {
        path.drop(1).encodeToByteArray(throwOnInvalidSequence = true).size <= 1024 &&
            path.drop(1).split('/').all { part ->
                !isUnsafeNetworkPathSegment(part) && part == part.trim() && !part.startsWith('.') &&
                    !part.endsWith('.') && part.none {
                        it.isISOControl() || it in "%*?:#[]{}!" || it in '\u2028'..'\u202e' || it in '\u2066'..'\u2069'
                    }
            }
    } catch (_: Exception) {
        false
    }
}
