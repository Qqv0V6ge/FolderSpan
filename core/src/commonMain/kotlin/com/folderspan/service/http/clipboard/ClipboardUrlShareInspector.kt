package com.folderspan.service.http.clipboard

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBodyWriter
import com.folderspan.ui.state.main.TaskRuntimeStoreLock
import io.ktor.client.HttpClient
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlin.time.Clock

private const val URL_SHARE_READ_BLOCK_BYTES = 1024 * 1024
private const val URL_SHARE_READ_BLOCK_LIMIT = 16
private val urlShareBlockFillPermits = Semaphore(4)

sealed interface ClipboardUrlShareInspectionResult {
    data class Success(
        val file: FileSimpleInfo,
        val release: () -> Unit,
    ) : ClipboardUrlShareInspectionResult

    data class Failure(val error: ClipboardUrlDownloadError) : ClipboardUrlShareInspectionResult
}

fun interface ClipboardUrlShareInspector {
    suspend fun inspect(url: String): ClipboardUrlShareInspectionResult
}

class DefaultClipboardUrlShareInspector(
    private val clientProvider: () -> HttpClient = { ClipboardUrlHttpClientFactory().create() },
    private val policy: ClipboardUrlDownloadPolicy = ClipboardUrlDownloadPolicy(),
    private val capabilities: ClipboardUrlDownloadPlatformCapabilities = clipboardUrlDownloadPlatformCapabilities,
) : ClipboardUrlShareInspector {
    override suspend fun inspect(url: String): ClipboardUrlShareInspectionResult {
        if (!url.isSafeClipboardHttpUrl()) {
            return ClipboardUrlShareInspectionResult.Failure(ClipboardUrlDownloadError.InvalidUrl)
        }
        val config = url.toMetadataRequestConfig(capabilities)
        val client = clientProvider()
        var clientTransferred = false
        return try {
            val metadata = withTimeout(policy.totalTaskTimeoutMillis) {
                executeClipboardUrlGet(
                    client = client,
                    config = config,
                    policy = policy,
                    range = 0L..0L,
                ) { response, finalUrl ->
                    val headers = response.headers.entries().associate { (name, values) ->
                        name to values.joinToString(", ")
                    }
                    val classification = classifyClipboardUrlResponse(
                        status = response.status.value,
                        headers = headers,
                        finalUrl = finalUrl,
                    )
                    classification.kind.toInspectionError()?.let { error ->
                        throw ClipboardUrlShareInspectionException(error)
                    }
                    val contentRange = parseClipboardContentRange(response.headers[HttpHeaders.ContentRange])
                    val totalBytes = when (response.status.value) {
                        206 -> contentRange
                            ?.takeIf { range -> range.first == 0L && range.last == 0L }
                            ?.total
                            ?: throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.RangeRejected)

                        else -> classification.contentLength
                    } ?: throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.MissingFileSize)
                    if (totalBytes < 0L) {
                        throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.MissingFileSize)
                    }
                    ClipboardUrlShareMetadata(
                        displayName = resolveClipboardDownloadFileName(
                            response.headers[HttpHeaders.ContentDisposition],
                            finalUrl,
                            classification.contentType,
                        ),
                        contentType = classification.contentType,
                        totalBytes = totalBytes,
                        version = response.headers[HttpHeaders.ETag]
                            ?.trim()
                            ?.takeIf { response.status.value == 206 && it.isQuotedStrongEtag() }
                            ?.let { ClipboardUrlShareVersion(finalUrl, it) },
                    )
                }
            }
            ClipboardUrlShareSourceRegistry.register(
                requestUrl = url,
                metadata = metadata,
                client = client,
                policy = policy,
                capabilities = capabilities,
            ).also { clientTransferred = true }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            ClipboardUrlShareInspectionResult.Failure(
                (error as? ClipboardUrlShareInspectionException)?.error
                    ?: error.toClipboardDownloadError()
            )
        } finally {
            config.clearSensitive()
            if (!clientTransferred) client.close()
        }
    }
}

internal data class ClipboardUrlShareMetadata(
    val displayName: String,
    val contentType: String?,
    val totalBytes: Long,
    val version: ClipboardUrlShareVersion?,
)

internal data class ClipboardUrlShareVersion(val url: String, val etag: String)

internal class ClipboardUrlShareSource(
    private val registrationPath: String,
    private val requestUrl: String,
    val totalBytes: Long,
    private val version: ClipboardUrlShareVersion?,
    private val client: HttpClient,
    private val policy: ClipboardUrlDownloadPolicy,
    private val capabilities: ClipboardUrlDownloadPlatformCapabilities,
) {
    suspend fun streamRange(
        startOffset: Long,
        endOffsetExclusive: Long,
        writer: LinkShareHttpResponseBodyWriter,
        bufferFirstBlock: Boolean = true,
    ) {
        require(startOffset >= 0L && endOffsetExclusive > startOffset && endOffsetExclusive <= totalBytes)
        ClipboardUrlShareSourceRegistry.requireActive(registrationPath)
        val config = requestUrl.toMetadataRequestConfig(capabilities)
        try {
            withTimeout(policy.totalTaskTimeoutMillis) {
                val useBlock = bufferFirstBlock && version != null && endOffsetExclusive - startOffset > 1L
                val streamOffset = if (useBlock) {
                    writeFirstBlock(config, startOffset, endOffsetExclusive, writer)
                } else {
                    startOffset
                }
                if (streamOffset < endOffsetExclusive) {
                    val requestedRange = streamOffset..(endOffsetExclusive - 1L)
                    readUpstream(config, requestedRange, verifyVersion = useBlock) { response ->
                        copyResponseRange(
                            responseStartOffset = if (response.status.value == 206) streamOffset else 0L,
                            requestedRange = requestedRange,
                            writer = writer,
                            channel = response.bodyAsChannel(),
                            chunkSize = policy.chunkSize,
                        )
                    }
                }
            }
            writer.flush()
        } catch (error: ClipboardUrlShareInspectionException) {
            // Browser seeks routinely interrupt the downstream writer; that does not invalidate source bytes.
            ClipboardUrlShareSourceRegistry.dropBlocks(registrationPath)
            throw error
        } finally {
            config.clearSensitive()
        }
    }

    private suspend fun writeFirstBlock(
        config: ClipboardUrlDownloadTaskConfig,
        startOffset: Long,
        endOffsetExclusive: Long,
        writer: LinkShareHttpResponseBodyWriter,
    ): Long {
        val blockStart = startOffset - startOffset % URL_SHARE_READ_BLOCK_BYTES
        val blockLength = minOf(URL_SHARE_READ_BLOCK_BYTES.toLong(), totalBytes - blockStart).toInt()
        val existing = ClipboardUrlShareSourceRegistry.readBlock(registrationPath, blockStart)
        val block = if (existing == null) {
            val range = blockStart..(blockStart + blockLength - 1L)
            urlShareBlockFillPermits.withPermit {
                readUpstream(config, range, verifyVersion = true) { response ->
                    response.readExactBufferedRange(blockLength)
                }.also { ClipboardUrlShareSourceRegistry.putBlock(registrationPath, blockStart, it) }
            }
        } else {
            // This is a per-share application buffer, not an HTTP response cache.
            // Recheck upstream authorization and version before each downstream response.
            readUpstream(config, 0L..0L, verifyVersion = true) { response ->
                response.readExactBufferedRange(1)
            }
            existing
        }
        ClipboardUrlShareSourceRegistry.requireActive(registrationPath)
        val nextOffset = minOf(endOffsetExclusive, blockStart + blockLength)
        writer.write(block, (startOffset - blockStart).toInt(), (nextOffset - startOffset).toInt())
        return nextOffset
    }

    private suspend fun <T> readUpstream(
        config: ClipboardUrlDownloadTaskConfig,
        range: LongRange,
        verifyVersion: Boolean,
        consume: suspend (HttpResponse) -> T,
    ): T = executeClipboardUrlGet(
        client = client,
        config = config,
        policy = policy,
        range = range,
        ifRange = if (verifyVersion) checkNotNull(version).etag else null,
    ) { response, finalUrl ->
        validateStreamResponse(
            status = response.status.value,
            headers = response.headers.entries().associate { (name, values) -> name to values.joinToString(", ") },
            contentRangeHeader = response.headers[HttpHeaders.ContentRange],
            finalUrl = finalUrl,
            requestedRange = range,
        )
        if (verifyVersion) {
            val expected = checkNotNull(version)
            val encoding = response.headers[HttpHeaders.ContentEncoding]
            val length = response.headers[HttpHeaders.ContentLength]
            if (
                response.status.value != 206 ||
                finalUrl != expected.url ||
                response.headers[HttpHeaders.ETag]?.trim() != expected.etag ||
                (encoding != null && !encoding.equals("identity", ignoreCase = true)) ||
                (length != null && length.toLongOrNull() != range.last - range.first + 1L)
            ) {
                throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.ResponseChanged)
            }
        }
        consume(response)
    }

    internal fun close() = client.close()

    private fun validateStreamResponse(
        status: Int,
        headers: Map<String, String>,
        contentRangeHeader: String?,
        finalUrl: String,
        requestedRange: LongRange,
    ) {
        val classification = classifyClipboardUrlResponse(
            status = status,
            headers = headers,
            finalUrl = finalUrl,
        )
        classification.kind.toInspectionError()?.let { error ->
            throw ClipboardUrlShareInspectionException(error)
        }
        when (status) {
            206 -> {
                val actual = parseClipboardContentRange(contentRangeHeader)
                    ?: throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.RangeRejected)
                if (
                    actual.first != requestedRange.first ||
                    actual.last != requestedRange.last ||
                    actual.total != totalBytes
                ) {
                    throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.ResponseChanged)
                }
            }

            200 -> if (classification.contentLength != totalBytes) {
                throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.ResponseChanged)
            }

            else -> throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.HttpFailure)
        }
    }
}

internal object ClipboardUrlShareSourceRegistry {
    private val lock = TaskRuntimeStoreLock()
    private val sources = mutableMapOf<String, ClipboardUrlShareSource>()
    private val readBlocks = linkedMapOf<Pair<String, Long>, ByteArray>()
    private var nextId = 0L

    internal fun register(
        requestUrl: String,
        metadata: ClipboardUrlShareMetadata,
        client: HttpClient,
        policy: ClipboardUrlDownloadPolicy,
        capabilities: ClipboardUrlDownloadPlatformCapabilities,
    ): ClipboardUrlShareInspectionResult.Success = withLock {
        nextId++
        val path = "/.folderspan-url-share/$nextId/${metadata.displayName}"
        val now = Clock.System.now().toEpochMilliseconds()
        val file = FileSimpleInfo(
            name = metadata.displayName,
            isDirectory = false,
            isHidden = false,
            path = path,
            mineType = metadata.contentType.orEmpty(),
            size = metadata.totalBytes,
            createdDate = now,
            updatedDate = now,
        )
        sources[path] = ClipboardUrlShareSource(
            registrationPath = path,
            requestUrl = requestUrl,
            totalBytes = metadata.totalBytes,
            version = metadata.version,
            client = client,
            policy = policy,
            capabilities = capabilities,
        )
        ClipboardUrlShareInspectionResult.Success(
            file = file,
            release = { release(path) },
        )
    }

    internal fun find(path: String): ClipboardUrlShareSource? = withLock { sources[path] }

    internal fun requireActive(path: String) = withLock { check(path in sources) }

    internal fun readBlock(path: String, offset: Long): ByteArray? = withLock {
        check(path in sources)
        val key = path to offset
        readBlocks.remove(key)?.also { readBlocks[key] = it }
    }

    internal fun putBlock(path: String, offset: Long, bytes: ByteArray) = withLock {
        check(path in sources)
        val key = path to offset
        readBlocks.remove(key)
        readBlocks[key] = bytes
        if (readBlocks.size > URL_SHARE_READ_BLOCK_LIMIT) readBlocks.remove(readBlocks.keys.first())
    }

    internal fun dropBlocks(path: String) = withLock { readBlocks.keys.removeAll { it.first == path } }

    internal fun release(path: String) {
        withLock {
            readBlocks.keys.removeAll { it.first == path }
            sources.remove(path)
        }?.close()
    }

    internal fun releaseAll() {
        val removed = withLock {
            readBlocks.clear()
            sources.values.toList().also { sources.clear() }
        }
        removed.forEach { it.close() }
    }

    private inline fun <T> withLock(block: () -> T): T {
        lock.lock()
        return try {
            block()
        } finally {
            lock.unlock()
        }
    }
}

private fun String.isQuotedStrongEtag(): Boolean = length >= 2 &&
    first() == '"' && last() == '"' &&
    (1 until lastIndex).all { this[it] != '"' && this[it].code >= 0x21 && this[it].code != 0x7f }

private suspend fun HttpResponse.readExactBufferedRange(length: Int): ByteArray {
    val channel = bodyAsChannel()
    val bytes = ByteArray(length)
    channel.readFully(bytes)
    if (headers[HttpHeaders.ContentLength] == null) {
        val extra = ByteArray(1)
        while (true) {
            when (channel.readAvailable(extra, 0, 1)) {
                -1 -> break
                0 -> continue
                else -> throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.ResponseChanged)
            }
        }
    }
    return bytes
}

private suspend fun copyResponseRange(
    responseStartOffset: Long,
    requestedRange: LongRange,
    writer: LinkShareHttpResponseBodyWriter,
    channel: ByteReadChannel,
    chunkSize: Int,
) {
    val buffer = ByteArray(chunkSize.coerceAtLeast(1))
    var responseOffset = responseStartOffset
    var written = 0L
    val expected = requestedRange.last - requestedRange.first + 1L
    while (written < expected) {
        val read = channel.readAvailable(buffer, 0, buffer.size)
        if (read < 0) throw ClipboardUrlShareInspectionException(ClipboardUrlDownloadError.TransportInterrupted)
        if (read == 0) continue
        val chunkStart = responseOffset
        val chunkEndExclusive = responseOffset + read
        val writeStart = maxOf(chunkStart, requestedRange.first)
        val writeEndExclusive = minOf(chunkEndExclusive, requestedRange.last + 1L)
        if (writeEndExclusive > writeStart) {
            val offset = (writeStart - chunkStart).toInt()
            val length = minOf(writeEndExclusive - writeStart, expected - written).toInt()
            writer.write(buffer, offset, length)
            written += length
        }
        responseOffset = chunkEndExclusive
    }
}

private fun String.toMetadataRequestConfig(
    capabilities: ClipboardUrlDownloadPlatformCapabilities,
): ClipboardUrlDownloadTaskConfig = ClipboardUrlDownloadTaskConfig(
    url = this,
    rawText = "",
    retries = 0,
    cookie = "",
    userAgent = if (capabilities.canSetUserAgent) {
        defaultClipboardUrlUserAgent(capabilities = capabilities)
    } else {
        ""
    },
    automaticHeaders = capabilities.canControlAutomaticHeaders,
    threads = 1,
    capabilities = capabilities,
)

private fun String.isSafeClipboardHttpUrl(): Boolean {
    val parsed = runCatching { Url(this) }.getOrNull() ?: return false
    return parsed.protocol.name in setOf("http", "https") &&
        parsed.host.isNotBlank() &&
        parsed.user == null &&
        parsed.password == null
}

private fun ClipboardUrlResponseKind.toInspectionError(): ClipboardUrlDownloadError? = when (this) {
    ClipboardUrlResponseKind.Downloadable -> null
    ClipboardUrlResponseKind.AuthenticationRequired -> ClipboardUrlDownloadError.AuthenticationRequired
    ClipboardUrlResponseKind.Html -> ClipboardUrlDownloadError.HtmlContent
    ClipboardUrlResponseKind.MissingFileIdentity -> ClipboardUrlDownloadError.MissingFileIdentity
    ClipboardUrlResponseKind.Redirect -> ClipboardUrlDownloadError.RedirectRejected
    ClipboardUrlResponseKind.RetryableFailure,
    ClipboardUrlResponseKind.HttpFailure -> ClipboardUrlDownloadError.HttpFailure
}

private class ClipboardUrlShareInspectionException(
    val error: ClipboardUrlDownloadError,
) : Exception()
