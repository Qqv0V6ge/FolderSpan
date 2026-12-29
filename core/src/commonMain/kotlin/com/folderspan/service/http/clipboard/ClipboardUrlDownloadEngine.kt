package com.folderspan.service.http.clipboard

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import okio.Path
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import strings.AppStrings

sealed interface ClipboardUrlDownloadResult {
    data class Success(val staged: ClipboardStagedDownload) : ClipboardUrlDownloadResult
    data class Failure(
        val error: ClipboardUrlDownloadError,
        val rawText: String,
        val safeReason: String,
    ) : ClipboardUrlDownloadResult
}

interface ClipboardUrlDownloader {
    suspend fun download(
        config: ClipboardUrlDownloadTaskConfig,
        onProgress: suspend (ClipboardUrlDownloadProgress) -> Unit = {},
        onRetry: suspend (attempt: Int, delayMillis: Long) -> Unit = { _, _ -> },
    ): ClipboardUrlDownloadResult
}

class ClipboardUrlDownloadEngine(
    private val clientProvider: () -> HttpClient = { ClipboardUrlHttpClientFactory().create() },
    private val stagingFactory: ClipboardDownloadStagingFactory = createPlatformClipboardDownloadStagingFactory(),
    private val policy: ClipboardUrlDownloadPolicy = ClipboardUrlDownloadPolicy(),
    private val retryDelay: suspend (Long) -> Unit = { millis -> delay(millis) },
    private val jitter: () -> Double = { Random.nextDouble() },
) : ClipboardUrlDownloader {
    private val sourceRetryGate = ClipboardSourceRetryGate()

    override suspend fun download(
        config: ClipboardUrlDownloadTaskConfig,
        onProgress: suspend (ClipboardUrlDownloadProgress) -> Unit,
        onRetry: suspend (attempt: Int, delayMillis: Long) -> Unit,
    ): ClipboardUrlDownloadResult = download(config, null, onProgress, onRetry)

    internal suspend fun download(
        config: ClipboardUrlDownloadTaskConfig,
        rangeStore: UrlDownloadRangeStore?,
        onProgress: suspend (ClipboardUrlDownloadProgress) -> Unit = {},
        onRetry: suspend (Int, Long) -> Unit = { _, _ -> },
        backgroundFiles: ClipboardBackgroundRangeFiles? = null,
    ): ClipboardUrlDownloadResult {
        val client = clientProvider()
        var staging: ClipboardDownloadStagingBatch? = null
        return try {
            withTimeout(policy.totalTaskTimeoutMillis) {
                staging = rangeStore?.createBatch() ?: stagingFactory.create()
                val counter = DownloadProgressCounter()
                val prepared = if (config.threads > 1 || rangeStore != null) {
                    try {
                        downloadRanges(client, config, requireNotNull(staging), rangeStore, counter, onProgress, onRetry, backgroundFiles)
                    } catch (_: ClipboardRangeFallbackException) {
                        rangeStore?.recover(null)
                        requireNotNull(staging).cleanup()
                        staging = rangeStore?.createBatch() ?: stagingFactory.create()
                        counter.clear()
                        downloadSingle(
                            client = client,
                            config = config,
                            staging = requireNotNull(staging),
                            counter = counter,
                            fellBackToSingleThread = true,
                            onProgress = onProgress,
                            onRetry = onRetry,
                        )
                    }
                } else {
                    downloadSingle(client, config, requireNotNull(staging), counter, false, onProgress, onRetry)
                }
                val published = requireNotNull(staging).publish(
                    partIndices = prepared.partIndices,
                    displayName = prepared.displayName,
                    contentType = prepared.contentType,
                    expectedBytes = prepared.totalBytes,
                )
                staging = null
                ClipboardUrlDownloadResult.Success(published)
            }
        } catch (error: Throwable) {
            withContext(NonCancellable) { staging?.cleanup() }
            currentCoroutineContext().ensureActive()
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            val category = error.toClipboardDownloadError()
            val rawText = if (rangeStore == null) config.rawText else ""
            ClipboardUrlDownloadResult.Failure(category, rawText, category.safeReason())
        } finally {
            config.clearSensitive()
            client.close()
        }
    }

    internal suspend fun testConnection(config: ClipboardUrlDownloadTaskConfig): DownloadConnectionResult {
        val client = clientProvider()
        return try {
            withTimeoutOrNull(12_000) {
                executeClipboardUrlGet(client, config, policy, range = 0L..0L) { response, _ ->
                    val status = response.status.value
                    val size = when (status) {
                        206 -> parseClipboardContentRange(response.headers[HttpHeaders.ContentRange])?.total
                        in 200..299 -> response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { it >= 0 }
                        else -> null
                    }
                    DownloadConnectionResult(status, size)
                }
            } ?: error("Download connection test timed out")
        } finally {
            config.clearSensitive()
            client.close()
        }
    }

    private suspend fun downloadSingle(
        client: HttpClient,
        config: ClipboardUrlDownloadTaskConfig,
        staging: ClipboardDownloadStagingBatch,
        counter: DownloadProgressCounter,
        fellBackToSingleThread: Boolean,
        onProgress: suspend (ClipboardUrlDownloadProgress) -> Unit,
        onRetry: suspend (Int, Long) -> Unit,
    ): PreparedDownload = requestWithRetries(config, onRetry) { attempt ->
        staging.resetPart(SINGLE_PART_INDEX)
        counter.reset(SINGLE_PART_INDEX)
        executeGet(client, config) { response, finalUrl ->
            val metadata = requireDownloadableResponse(config, response, finalUrl)
            streamResponse(
                response = response,
                staging = staging,
                partIndex = SINGLE_PART_INDEX,
                expectedBytes = metadata.totalBytes,
                counter = counter,
                progress = ClipboardUrlDownloadProgress(
                    bytesReceived = 0L,
                    totalBytes = metadata.totalBytes,
                    attempt = attempt,
                    maxAttempts = config.retries + 1,
                    fellBackToSingleThread = fellBackToSingleThread,
                ),
                onProgress = onProgress,
            )
            val actualBytes = staging.partSize(SINGLE_PART_INDEX)
            if (actualBytes != metadata.totalBytes) {
                throw ClipboardTransportInterruptedException()
            }
            PreparedDownload(
                partIndices = listOf(SINGLE_PART_INDEX),
                displayName = metadata.displayName,
                contentType = metadata.contentType,
                totalBytes = actualBytes,
            )
        }
    }

    private suspend fun downloadRanges(
        client: HttpClient,
        config: ClipboardUrlDownloadTaskConfig,
        staging: ClipboardDownloadStagingBatch,
        rangeStore: UrlDownloadRangeStore?,
        counter: DownloadProgressCounter,
        onProgress: suspend (ClipboardUrlDownloadProgress) -> Unit,
        onRetry: suspend (Int, Long) -> Unit,
        backgroundFiles: ClipboardBackgroundRangeFiles?,
    ): PreparedDownload {
        val probe = requestWithRetries(config, onRetry) {
            executeGet(client, config, range = 0L..0L) { response, finalUrl ->
                if (response.status.value >= 400 && response.status.value != 416) {
                    requireDownloadableResponse(config, response, finalUrl)
                }
                if (response.status.value != 206 || !response.isIdentityEncoded()) {
                    throw ClipboardRangeFallbackException()
                }
                val contentRange = parseClipboardContentRange(response.headers[HttpHeaders.ContentRange])
                    ?: throw ClipboardRangeFallbackException()
                if (contentRange.first != 0L || contentRange.last != 0L) throw ClipboardRangeFallbackException()
                val metadata = requireDownloadableResponse(
                    config, response = response,
                    finalUrl = finalUrl,
                    knownFileSize = contentRange.total,
                )
                val validator = clipboardRangeValidator(
                    response.headers[HttpHeaders.ETag],
                    response.headers[HttpHeaders.LastModified],
                ) ?: throw ClipboardRangeFallbackException()
                val channel = response.bodyAsChannel()
                val probeByte = ByteArray(1)
                val probeRead = withTimeout(policy.firstByteTimeoutMillis) {
                    channel.readAvailable(probeByte, 0, 1)
                }
                if (probeRead != 1) throw ClipboardRangeFallbackException()
                val representation = UrlDownloadRepresentation.from(finalUrl, validator, contentRange.total)
                if (rangeStore != null && representation == null) throw ClipboardRangeFallbackException()
                RangeProbe(metadata, contentRange.total, validator, representation, finalUrl)
            }
        }
        val workers = config.threads.coerceAtMost(probe.totalBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        val completed = rangeStore?.recover(probe.representation).orEmpty()
        completed.forEach { counter.add(it.index, it.length) }
        if (backgroundFiles != null && rangeStore != null && probe.representation != null &&
            probe.validator.etag != null && backgroundFiles.canTransfer(config, probe.finalUrl)
        ) {
            return downloadBackgroundRanges(backgroundFiles, config, probe, rangeStore,
                workers, completed, counter, onProgress, onRetry)
        }
        val ranges = AdaptiveClipboardRanges(probe.totalBytes, workers, completed)
        coroutineScope {
            List(workers) {
                async {
                    var previousLength = 0L
                    var durationMillis = 0L
                    while (true) {
                        val range = ranges.claim(previousLength, durationMillis) ?: break
                        val started = TimeSource.Monotonic.markNow()
                        requestWithRetries(config, onRetry) { attempt ->
                            staging.resetPart(range.index)
                            counter.reset(range.index)
                            executeGet(
                                client = client,
                                config = config,
                                range = range.asLongRange(),
                                ifRange = probe.validator.headerValue,
                            ) { response, finalUrl ->
                                if (response.status.value >= 400 && response.status.value != 416) {
                                    requireDownloadableResponse(config, response, finalUrl)
                                }
                                val valid = validateClipboardRangeResponse(
                                    status = response.status.value,
                                    contentRange = response.headers[HttpHeaders.ContentRange],
                                    expected = range,
                                    expectedTotal = probe.totalBytes,
                                    expectedValidator = probe.validator,
                                    etag = response.headers[HttpHeaders.ETag],
                                    lastModified = response.headers[HttpHeaders.LastModified],
                                )
                                if (!valid || !response.isIdentityEncoded()) throw ClipboardRangeFallbackException()
                                if (probe.representation != null &&
                                    UrlDownloadRepresentation.from(finalUrl, probe.validator, probe.totalBytes) != probe.representation
                                ) {
                                    throw ClipboardRangeFallbackException()
                                }
                                streamResponse(
                                    response = response,
                                    staging = staging,
                                    partIndex = range.index,
                                    expectedBytes = range.length,
                                    counter = counter,
                                    progress = ClipboardUrlDownloadProgress(
                                        bytesReceived = 0L,
                                        totalBytes = probe.totalBytes,
                                        attempt = attempt,
                                        maxAttempts = config.retries + 1,
                                        activeSegments = workers,
                                    ),
                                    onProgress = onProgress,
                                )
                                if (staging.partSize(range.index) != range.length) {
                                    throw ClipboardTransportInterruptedException()
                                }
                            }
                        }
                        if (rangeStore != null && probe.representation != null) {
                            rangeStore.confirm(probe.representation, range)
                        }
                        previousLength = range.length
                        durationMillis = started.elapsedNow().inWholeMilliseconds
                    }
                }
            }.awaitAll()
        }
        return PreparedDownload(
            partIndices = ranges.partIndices(),
            displayName = probe.metadata.displayName,
            contentType = probe.metadata.contentType,
            totalBytes = probe.totalBytes,
        )
    }

    private suspend fun downloadBackgroundRanges(
        files: ClipboardBackgroundRangeFiles,
        config: ClipboardUrlDownloadTaskConfig,
        probe: RangeProbe,
        store: UrlDownloadRangeStore,
        workers: Int,
        completed: List<ClipboardByteRange>,
        counter: DownloadProgressCounter,
        onProgress: suspend (ClipboardUrlDownloadProgress) -> Unit,
        onRetry: suspend (Int, Long) -> Unit,
    ): PreparedDownload {
        val representation = requireNotNull(probe.representation)
        var nextIndex = (completed.maxOfOrNull(ClipboardByteRange::index) ?: -1) + 1
        val needed = mutableListOf<ClipboardByteRange>()
        var offset = 0L
        val boundaries = planClipboardByteRanges(probe.totalBytes, workers).map { it.last + 1 }
        fun fillThrough(limit: Long) {
            for (end in boundaries.filter { it > offset && it < limit } + limit) {
                if (offset < end) needed += ClipboardByteRange(nextIndex++, offset, end - 1)
                offset = end
            }
        }
        for (range in completed) {
            fillThrough(range.first)
            offset = range.last + 1
        }
        fillThrough(probe.totalBytes)
        for (group in needed.chunked(workers)) coroutineScope {
            group.map { range ->
                async {
                    requestWithRetries(config, onRetry) { attempt ->
                        counter.reset(range.index)
                        val progress = ClipboardUrlDownloadProgress(0, probe.totalBytes, attempt,
                            config.retries + 1, activeSegments = group.size)
                        val path = files.fetch(probe.finalUrl, representation, probe.validator, range) { received ->
                            onProgress(progress.copy(bytesReceived = counter.set(range.index, received)))
                        }
                        store.confirm(representation, range, transportFile = path)
                        onProgress(progress.copy(bytesReceived = counter.set(range.index, range.length)))
                    }
                }
            }.awaitAll()
        }
        return PreparedDownload((completed + needed).sortedBy(ClipboardByteRange::first).map(ClipboardByteRange::index),
            probe.metadata.displayName, probe.metadata.contentType, probe.totalBytes)
    }

    private suspend fun <T> executeGet(
        client: HttpClient,
        config: ClipboardUrlDownloadTaskConfig,
        range: LongRange? = null,
        ifRange: String? = null,
        consume: suspend (HttpResponse, finalUrl: String) -> T,
    ): T = executeClipboardUrlGet(client, config, policy, range, ifRange, sourceRetryGate::await, consume)

    private fun requireDownloadableResponse(
        config: ClipboardUrlDownloadTaskConfig,
        response: HttpResponse,
        finalUrl: String,
        knownFileSize: Long? = null,
    ): DownloadMetadata {
        val classification = classifyClipboardUrlResponse(
            status = response.status.value,
            headers = response.headers.entries().associate { (name, values) -> name to values.joinToString(", ") },
            finalUrl = finalUrl,
        )
        when (classification.kind) {
            ClipboardUrlResponseKind.Downloadable -> Unit
            ClipboardUrlResponseKind.RetryableFailure -> throw ClipboardRetryableHttpException(
                response.status.value,
                response.headers[HttpHeaders.RetryAfter],
                Url(finalUrl).clipboardOrigin(),
            )
            ClipboardUrlResponseKind.AuthenticationRequired -> throw ClipboardDownloadException(
                ClipboardUrlDownloadError.AuthenticationRequired
            )
            ClipboardUrlResponseKind.Html -> {
                val acceptsHtml = config.customHeaders.entries
                    .firstOrNull { it.key.equals(HttpHeaders.Accept, ignoreCase = true) }?.value
                    ?.split(',')?.any { it.substringBefore(';').trim().equals(classification.contentType, ignoreCase = true) }
                if (acceptsHtml != true) throw ClipboardDownloadException(ClipboardUrlDownloadError.HtmlContent)
            }
            ClipboardUrlResponseKind.MissingFileIdentity -> throw ClipboardDownloadException(
                ClipboardUrlDownloadError.MissingFileIdentity
            )
            ClipboardUrlResponseKind.Redirect -> throw ClipboardDownloadException(ClipboardUrlDownloadError.RedirectRejected)
            ClipboardUrlResponseKind.HttpFailure -> throw ClipboardDownloadException(ClipboardUrlDownloadError.HttpFailure)
        }
        val totalBytes = knownFileSize ?: classification.contentLength
            ?: throw ClipboardDownloadException(ClipboardUrlDownloadError.MissingFileSize)
        return DownloadMetadata(
            displayName = resolveClipboardDownloadFileName(
                response.headers[HttpHeaders.ContentDisposition],
                finalUrl,
                classification.contentType,
            ),
            contentType = classification.contentType,
            totalBytes = totalBytes,
        )
    }

    private suspend fun streamResponse(
        response: HttpResponse,
        staging: ClipboardDownloadStagingBatch,
        partIndex: Int,
        expectedBytes: Long,
        counter: DownloadProgressCounter,
        progress: ClipboardUrlDownloadProgress,
        onProgress: suspend (ClipboardUrlDownloadProgress) -> Unit,
    ) {
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(policy.chunkSize.coerceAtLeast(1))
        var firstRead = true
        var partBytes = 0L
        while (true) {
            val timeout = if (firstRead) policy.firstByteTimeoutMillis else policy.idleReadTimeoutMillis
            val read = withTimeout(timeout) { channel.readAvailable(buffer, 0, buffer.size) }
            firstRead = false
            if (read < 0) break
            if (read == 0) continue
            if (read.toLong() > expectedBytes - partBytes) {
                throw ClipboardDownloadLengthMismatchException()
            }
            val chunk = buffer.copyOf(read)
            staging.append(partIndex, chunk)
            partBytes += read
            val totalReceived = counter.add(partIndex, read.toLong())
            onProgress(progress.copy(bytesReceived = totalReceived))
        }
        if (partBytes != expectedBytes) throw ClipboardTransportInterruptedException()
    }

    private suspend fun <T> requestWithRetries(
        config: ClipboardUrlDownloadTaskConfig,
        onRetry: suspend (Int, Long) -> Unit,
        action: suspend (attempt: Int) -> T,
    ): T {
        var attempt = 1
        while (true) {
            try {
                return action(attempt)
            } catch (error: Throwable) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                currentCoroutineContext().ensureActive()
                if (error is ClipboardRangeFallbackException) throw error
                val retryable = when (error) {
                    is ClipboardRetryableHttpException -> true
                    is ClipboardTransportInterruptedException,
                    is HttpRequestTimeoutException,
                    is ConnectTimeoutException,
                    is SocketTimeoutException,
                    is TimeoutCancellationException -> true
                    is ClipboardDownloadException,
                    is ClipboardDownloadStagingException,
                    is ClipboardDownloadLengthMismatchException -> false
                    is IOException -> !error.isTlsFailure()
                    else -> false
                }
                if (!retryable) throw error
                val waitMillis = clipboardDownloadRetryDelayMillis(
                    retryIndex = attempt - 1,
                    retryAfter = (error as? ClipboardRetryableHttpException)?.retryAfter,
                    jitterUnit = jitter(),
                    maximumDelayMillis = policy.maximumRetryDelayMillis,
                )
                val throttle = (error as? ClipboardRetryableHttpException)
                    ?.takeIf { it.status == 429 || it.retryAfter != null }
                val deadline = throttle?.let { sourceRetryGate.defer(it.origin, waitMillis) }
                if (attempt > config.retries) throw error
                onRetry(attempt + 1, waitMillis)
                retryDelay(waitMillis)
                if (throttle != null && deadline != null) {
                    sourceRetryGate.clear(throttle.origin, deadline)
                }
                attempt++
            }
        }
    }
}

internal suspend fun <T> executeClipboardUrlGet(
    client: HttpClient,
    config: ClipboardUrlDownloadTaskConfig,
    policy: ClipboardUrlDownloadPolicy,
    range: LongRange? = null,
    ifRange: String? = null,
    beforeRequest: suspend (Url) -> Unit = {},
    consume: suspend (HttpResponse, finalUrl: String) -> T,
): T {
    var currentUrl = config.url
    var redirects = 0
    while (true) {
        var redirectLocation: String? = null
        var consumed: T? = null
        val target = Url(currentUrl)
        beforeRequest(target)
        // A rejected origin or revoked delegation is not a transient network outage.
        try {
            config.beforeRequest?.invoke(target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw ClipboardDownloadException(ClipboardUrlDownloadError.RedirectRejected)
        }
        client.prepareGet(currentUrl) {
            val requestHeaders = buildClipboardUrlRequestHeaders(config, currentUrl, range = range, ifRange = ifRange)
            headers {
                requestHeaders.values.forEach { (name, value) -> append(name, value) }
            }
        }.execute { response ->
            val status = response.status.value
            if (!config.capabilities.isBrowser && status in 300..399) {
                redirectLocation = response.headers[HttpHeaders.Location]
            } else {
                val finalUrl = response.call.request.url.toString()
                val parsedFinal = runCatching { Url(finalUrl) }.getOrNull()
                if (
                    parsedFinal == null ||
                    parsedFinal.protocol.name !in setOf("http", "https") ||
                    parsedFinal.user != null ||
                    parsedFinal.password != null
                ) {
                    throw ClipboardDownloadException(ClipboardUrlDownloadError.RedirectRejected)
                }
                consumed = consume(response, finalUrl)
            }
        }
        consumed?.let { return it }
        if (redirects >= policy.maximumRedirects) {
            throw ClipboardDownloadException(ClipboardUrlDownloadError.RedirectLimit)
        }
        val next = redirectLocation?.let { location -> validateClipboardRedirect(currentUrl, location) }
            ?: throw ClipboardDownloadException(ClipboardUrlDownloadError.RedirectRejected)
        currentUrl = next
        redirects++
    }
}

private data class DownloadMetadata(
    val displayName: String,
    val contentType: String?,
    val totalBytes: Long,
)

private data class RangeProbe(
    val metadata: DownloadMetadata,
    val totalBytes: Long,
    val validator: ClipboardRangeValidator,
    val representation: UrlDownloadRepresentation?,
    val finalUrl: String,
)

internal interface ClipboardBackgroundRangeFiles {
    fun canTransfer(config: ClipboardUrlDownloadTaskConfig, finalUrl: String): Boolean
    suspend fun fetch(url: String, representation: UrlDownloadRepresentation, validator: ClipboardRangeValidator,
        range: ClipboardByteRange, onProgress: suspend (Long) -> Unit): Path
}

private data class PreparedDownload(
    val partIndices: List<Int>,
    val displayName: String,
    val contentType: String?,
    val totalBytes: Long,
)

private class AdaptiveClipboardRanges(
    private val totalBytes: Long,
    parallelism: Int,
    completed: List<ClipboardByteRange>,
) {
    private val mutex = Mutex()
    private val fixed = if (completed.isEmpty() && totalBytes <= MIN_RANGE_BYTES * parallelism) {
        planClipboardByteRanges(totalBytes, parallelism)
    } else null
    private val minimumSize = ((totalBytes - 1) / (parallelism * 12) + 1).coerceAtLeast(MIN_RANGE_BYTES)
    private val maximumSize = minimumSize * 4
    private val ordered = completed.toMutableList()
    private val gaps = ArrayDeque<LongRange>()
    private var nextIndex = (completed.maxOfOrNull(ClipboardByteRange::index) ?: -1) + 1

    init {
        var offset = 0L
        completed.forEach { range ->
            if (range.first > offset) gaps.addLast(offset until range.first)
            offset = range.last + 1
        }
        if (offset < totalBytes) gaps.addLast(offset until totalBytes)
    }

    suspend fun claim(previousLength: Long, durationMillis: Long): ClipboardByteRange? = mutex.withLock {
        if (fixed != null) return@withLock fixed.getOrNull(nextIndex)?.also { nextIndex++ }
        val gap = gaps.removeFirstOrNull() ?: return@withLock null
        val desiredLength = when {
            previousLength == 0L -> minimumSize
            durationMillis < 400L -> (previousLength * 2).coerceAtMost(maximumSize)
            durationMillis > 1_600L -> (previousLength / 2).coerceAtLeast(minimumSize)
            else -> previousLength
        }
        val last = gap.first + desiredLength.coerceAtMost(gap.last - gap.first + 1) - 1
        if (last < gap.last) gaps.addFirst((last + 1)..gap.last)
        ClipboardByteRange(nextIndex++, gap.first, last).also(ordered::add)
    }

    suspend fun partIndices(): List<Int> = mutex.withLock {
        (fixed ?: ordered.sortedBy(ClipboardByteRange::first)).map(ClipboardByteRange::index)
    }

    private companion object {
        const val MIN_RANGE_BYTES = 256L * 1024
    }
}

private fun Url.clipboardOrigin(): String = "${protocol.name}://${host.lowercase()}:$port"

private fun HttpResponse.isIdentityEncoded(): Boolean =
    headers[HttpHeaders.ContentEncoding]?.trim()?.equals("identity", ignoreCase = true) != false

private class ClipboardSourceRetryGate {
    private val mutex = Mutex()
    private val deadlines = mutableMapOf<String, TimeMark>()

    suspend fun await(url: Url) {
        val origin = url.clipboardOrigin()
        while (true) {
            val remaining = mutex.withLock {
                val deadline = deadlines[origin] ?: return
                val millis = -deadline.elapsedNow().inWholeMilliseconds
                if (millis <= 0L) deadlines.remove(origin)
                millis
            }
            if (remaining <= 0L) return
            delay(remaining)
        }
    }

    suspend fun defer(origin: String, millis: Long): TimeMark = mutex.withLock {
        deadlines.entries.removeAll { (_, deadline) -> deadline.hasPassedNow() }
        val candidate = TimeSource.Monotonic.markNow() + millis.milliseconds
        val previous = deadlines[origin]
        if (previous == null || previous.elapsedNow() > candidate.elapsedNow()) {
            deadlines[origin] = candidate
        }
        candidate
    }

    suspend fun clear(origin: String, deadline: TimeMark) {
        mutex.withLock {
            if (deadlines[origin] == deadline) deadlines.remove(origin)
        }
    }
}

private class DownloadProgressCounter {
    private val mutex = Mutex()
    private val segmentBytes = mutableMapOf<Int, Long>()

    suspend fun add(index: Int, bytes: Long): Long = mutex.withLock {
        segmentBytes[index] = (segmentBytes[index] ?: 0L) + bytes
        segmentBytes.values.sum()
    }

    suspend fun reset(index: Int) = mutex.withLock { segmentBytes.remove(index) }

    suspend fun set(index: Int, bytes: Long): Long = mutex.withLock {
        segmentBytes[index] = bytes
        segmentBytes.values.sum()
    }

    suspend fun clear() = mutex.withLock { segmentBytes.clear() }
}

private open class ClipboardDownloadException(val error: ClipboardUrlDownloadError) : Exception()
private class ClipboardRetryableHttpException(
    val status: Int,
    val retryAfter: String?,
    val origin: String,
) : Exception()
private class ClipboardTransportInterruptedException : Exception()
private class ClipboardRangeFallbackException : Exception()

internal fun Throwable.toClipboardDownloadError(): ClipboardUrlDownloadError = when (this) {
    is ClipboardDownloadException -> error
    is ClipboardDownloadStagingException -> ClipboardUrlDownloadError.StagingFailure
    is ClipboardDownloadLengthMismatchException,
    is UrlDownloadRepresentationChanged -> ClipboardUrlDownloadError.ResponseChanged
    is ClipboardTransportInterruptedException -> ClipboardUrlDownloadError.TransportInterrupted
    is ClipboardRetryableHttpException -> ClipboardUrlDownloadError.HttpFailure
    is HttpRequestTimeoutException,
    is ConnectTimeoutException,
    is SocketTimeoutException,
    is TimeoutCancellationException -> ClipboardUrlDownloadError.ReadTimeout
    else -> if (isTlsFailure()) ClipboardUrlDownloadError.TlsFailure else ClipboardUrlDownloadError.TransportInterrupted
}

private fun Throwable.isTlsFailure(): Boolean {
    val typeName = this::class.simpleName.orEmpty().lowercase()
    return typeName.contains("ssl") || typeName.contains("tls") || typeName.contains("certificate")
}

private fun ClipboardUrlDownloadError.safeReason(): String = when (this) {
    ClipboardUrlDownloadError.AuthenticationRequired -> AppStrings.ui_server_requires_authentication
    ClipboardUrlDownloadError.HtmlContent -> AppStrings.ui_the_target_returns_the_webpage_content_and_does_not_save_it_as_a_file
    ClipboardUrlDownloadError.MissingFileIdentity -> AppStrings.ui_response_missing_file_information
    ClipboardUrlDownloadError.MissingFileSize -> AppStrings.ui_the_server_does_not_provide_the_total_file_size
    ClipboardUrlDownloadError.RedirectLimit,
    ClipboardUrlDownloadError.RedirectRejected -> AppStrings.ui_redirecting_to_a_location_that_does_not_comply_with_security_rules
    ClipboardUrlDownloadError.ReadTimeout -> AppStrings.ui_download_waiting_timeout
    ClipboardUrlDownloadError.TlsFailure -> AppStrings.ui_security_connection_failed
    ClipboardUrlDownloadError.ResponseChanged,
    ClipboardUrlDownloadError.RangeRejected -> AppStrings.ui_download_process_has_changed_server_content
    ClipboardUrlDownloadError.BrowserPolicy -> AppStrings.ui_the_request_is_restricted_by_the_browsers_security_policy
    ClipboardUrlDownloadError.Cancelled -> AppStrings.ui_download_canceled
    ClipboardUrlDownloadError.InvalidSettings,
    ClipboardUrlDownloadError.InvalidUrl -> AppStrings.ui_download_settings_or_address_invalid
    ClipboardUrlDownloadError.HttpFailure -> AppStrings.ui_the_server_rejected_the_download_request
    ClipboardUrlDownloadError.TransportInterrupted -> AppStrings.ui_network_transmission_interruption
    ClipboardUrlDownloadError.StagingFailure -> AppStrings.ui_unable_to_save_the_downloaded_content
    ClipboardUrlDownloadError.Unknown -> AppStrings.ui_download_failed
}

private const val SINGLE_PART_INDEX = 0
