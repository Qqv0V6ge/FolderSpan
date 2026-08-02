package com.folderspan.security

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class NetworkWorkBudget(
    val maxHeaderLineBytes: Int,
    val maxHeaderBytes: Int,
    val maxHeaderCount: Int,
    val maxPreAuthBodyBytes: Long,
    val maxBufferedBodyBytes: Long,
    val maxRequestBodyBytes: Long,
    val maxResponseBytes: Long,
    val maxParsedItems: Int,
    val maxConnections: Int,
    val reservedControlConnections: Int,
    val maxPeerSessions: Int,
    val maxPendingActions: Int,
    val maxRetainedEvents: Int,
    val maxQueueFrames: Int,
    val maxPaginationCalls: Int,
    val handshakeDeadlineMs: Long,
    val headerDeadlineMs: Long,
    val idleReadDeadlineMs: Long,
    val totalRequestDeadlineMs: Long,
    val shutdownDeadlineMs: Long,
    val maxDurationMs: Long,
) {
    init {
        require(
            listOf(
                maxHeaderLineBytes,
                maxHeaderBytes,
                maxHeaderCount,
                maxParsedItems,
                maxConnections,
                maxPeerSessions,
                maxPendingActions,
                maxRetainedEvents,
                maxQueueFrames,
                maxPaginationCalls,
            ).all { value -> value > 0 },
        )
        require(
            listOf(
                maxPreAuthBodyBytes,
                maxBufferedBodyBytes,
                maxRequestBodyBytes,
                maxResponseBytes,
                handshakeDeadlineMs,
                headerDeadlineMs,
                idleReadDeadlineMs,
                totalRequestDeadlineMs,
                shutdownDeadlineMs,
                maxDurationMs,
            ).all { value -> value > 0L },
        )
        require(reservedControlConnections in 0 until maxConnections)
    }
}

data class TraversalBudget(
    val maxEntries: Int,
    val maxDepth: Int,
    val maxVisitedIdentities: Int,
    val maxAggregatePathBytes: Long,
    val maxDurationMs: Long,
) {
    init {
        require(maxEntries > 0)
        require(maxDepth >= 0)
        require(maxVisitedIdentities > 0)
        require(maxAggregatePathBytes > 0L)
        require(maxDurationMs > 0L)
    }
}

object NetworkSecurityDefaults {
    const val LINK_SHARE_GENERATED_PASSWORD_LENGTH = 16
    const val MAX_DECLARED_TRANSFER_BYTES = 128L * 1024L * 1024L * 1024L
    const val MAX_JSON_DEPTH = 64

    val networkWork = NetworkWorkBudget(
        maxHeaderLineBytes = 16 * 1024,
        maxHeaderBytes = 64 * 1024,
        maxHeaderCount = 96,
        maxPreAuthBodyBytes = 8 * 1024L,
        maxBufferedBodyBytes = 8 * 1024 * 1024L,
        maxRequestBodyBytes = 128 * 1024 * 1024L,
        maxResponseBytes = 8 * 1024 * 1024L,
        maxParsedItems = 10_000,
        maxConnections = 64,
        reservedControlConnections = 8,
        maxPeerSessions = 32,
        maxPendingActions = 64,
        maxRetainedEvents = 1024,
        maxQueueFrames = 256,
        maxPaginationCalls = 1024,
        handshakeDeadlineMs = 10_000L,
        headerDeadlineMs = 15_000L,
        idleReadDeadlineMs = 30_000L,
        totalRequestDeadlineMs = 5 * 60_000L,
        shutdownDeadlineMs = 5_000L,
        maxDurationMs = 30 * 60_000L,
    )

    val traversal = TraversalBudget(
        maxEntries = 100_000,
        maxDepth = 128,
        maxVisitedIdentities = 100_000,
        maxAggregatePathBytes = 16 * 1024 * 1024L,
        maxDurationMs = 30 * 60_000L,
    )
}

internal fun requireDeclaredTransferBytes(
    bytes: Long,
    maxBytes: Long = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
): Long {
    if (maxBytes <= 0L || bytes !in 0L..maxBytes) {
        throw SecurityBoundaryException(
            code = "TRANSFER_FILE_BYTES",
            message = "Declared transfer size exceeds the configured byte limit",
        )
    }
    return bytes
}

internal fun checkedTransferEndOffset(
    offset: Long,
    chunkBytes: Int,
    maxBytes: Long = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
): Long {
    if (offset < 0L || chunkBytes < 0 || maxBytes <= 0L || offset > maxBytes) {
        throw SecurityBoundaryException(
            code = "TRANSFER_FILE_BYTES",
            message = "Transfer byte range exceeds the configured byte limit",
        )
    }
    val chunkLength = chunkBytes.toLong()
    if (chunkLength > maxBytes - offset) {
        throw SecurityBoundaryException(
            code = "TRANSFER_FILE_BYTES",
            message = "Transfer byte range exceeds the configured byte limit",
        )
    }
    return offset + chunkLength
}

fun JsonElement.requireWithinNetworkSecurityBudget(
    maxItems: Int = NetworkSecurityDefaults.networkWork.maxParsedItems,
    maxDepth: Int = NetworkSecurityDefaults.MAX_JSON_DEPTH,
): JsonElement {
    validateNetworkJsonElements(
        elements = listOf(this),
        maxItems = maxItems,
        maxDepth = maxDepth,
    )
    return this
}

fun Iterable<JsonElement>.requireWithinNetworkSecurityBudget(
    maxItems: Int = NetworkSecurityDefaults.networkWork.maxParsedItems,
    maxDepth: Int = NetworkSecurityDefaults.MAX_JSON_DEPTH,
): Iterable<JsonElement> {
    validateNetworkJsonElements(
        elements = this,
        maxItems = maxItems,
        maxDepth = maxDepth,
    )
    return this
}

fun String.requireWithinNetworkJsonTextBudget(
    maxItems: Int = NetworkSecurityDefaults.networkWork.maxParsedItems,
    maxDepth: Int = NetworkSecurityDefaults.MAX_JSON_DEPTH,
): String {
    require(maxItems > 0)
    require(maxDepth >= 0)
    var depth = 0
    var itemCount = 1
    var inString = false
    var escaped = false
    forEach { character ->
        if (inString) {
            when {
                escaped -> escaped = false
                character == '\\' -> escaped = true
                character == '"' -> inString = false
            }
            return@forEach
        }
        when (character) {
            '"' -> inString = true
            '{', '[' -> {
                depth += 1
                if (depth > maxDepth) {
                    throw SecurityBoundaryException(
                        code = "JSON_DEPTH",
                        message = "Remote JSON exceeds the configured nesting-depth limit",
                    )
                }
            }
            '}', ']' -> depth = (depth - 1).coerceAtLeast(0)
            ',', ':' -> {
                itemCount += 1
                if (itemCount > maxItems) {
                    throw SecurityBoundaryException(
                        code = "JSON_ITEMS",
                        message = "Remote JSON exceeds the configured item-count limit",
                    )
                }
            }
        }
    }
    return this
}

private fun validateNetworkJsonElements(
    elements: Iterable<JsonElement>,
    maxItems: Int,
    maxDepth: Int,
) {
    require(maxItems > 0)
    require(maxDepth >= 0)
    var visitedItems = 0
    elements.forEach { root ->
        val pending = mutableListOf(root to 0)
        while (pending.isNotEmpty()) {
            val (element, depth) = pending.removeAt(pending.lastIndex)
            if (depth > maxDepth) {
                throw SecurityBoundaryException(
                    code = "JSON_DEPTH",
                    message = "Remote JSON exceeds the configured nesting-depth limit",
                )
            }
            val children = when (element) {
                is JsonArray -> element
                is JsonObject -> element.values
                else -> emptyList()
            }
            if (children.size > maxItems - visitedItems) {
                throw SecurityBoundaryException(
                    code = "JSON_ITEMS",
                    message = "Remote JSON exceeds the configured item-count limit",
                )
            }
            visitedItems += children.size
            children.forEach { child -> pending += child to (depth + 1) }
        }
    }
}

internal fun checkedBufferedChunkCount(
    currentCount: Int,
    maxCount: Int = NetworkSecurityDefaults.networkWork.maxParsedItems,
): Int {
    if (currentCount < 0 || maxCount <= 0 || currentCount >= maxCount) {
        throw SecurityBoundaryException(
            "BUFFERED_BODY_CHUNKS",
            "Chunked request body exceeds the configured chunk-count limit",
        )
    }
    return currentCount + 1
}

class NetworkWorkBudgetTracker(
    private val budget: NetworkWorkBudget = NetworkSecurityDefaults.networkWork,
    private val startedAtMs: Long,
    private val nowMs: () -> Long,
    private val isCancelled: () -> Boolean = { false },
) {
    var headerBytes: Long = 0L
        private set
    var bodyBytes: Long = 0L
        private set
    var responseBytes: Long = 0L
        private set
    var parsedItems: Int = 0
        private set
    var queueFrames: Int = 0
        private set
    var connections: Int = 0
        private set
    var headerCount: Int = 0
        private set

    fun consumeHeader(bytes: Long, lineBytes: Int? = null) {
        checkActive()
        lineBytes?.let { value ->
            requireWithin(value >= 0, "HEADER_LINE_BYTES")
            requireWithin(value <= budget.maxHeaderLineBytes, "HEADER_LINE_BYTES")
        }
        headerBytes = checkedAdd(headerBytes, bytes, "HEADER_BYTES")
        requireWithin(headerBytes <= budget.maxHeaderBytes, "HEADER_BYTES")
        headerCount++
        requireWithin(headerCount <= budget.maxHeaderCount, "HEADER_COUNT")
    }

    fun consumeBody(
        bytes: Long,
        preAuthentication: Boolean,
        buffered: Boolean = false,
    ) {
        checkActive()
        bodyBytes = checkedAdd(bodyBytes, bytes, "BODY_BYTES")
        val limit = if (preAuthentication) budget.maxPreAuthBodyBytes else budget.maxRequestBodyBytes
        requireWithin(bodyBytes <= limit, "BODY_BYTES")
        if (buffered) {
            requireWithin(bodyBytes <= budget.maxBufferedBodyBytes, "BUFFERED_BODY_BYTES")
        }
    }

    fun consumeResponse(bytes: Long) {
        checkActive()
        responseBytes = checkedAdd(responseBytes, bytes, "RESPONSE_BYTES")
        requireWithin(responseBytes <= budget.maxResponseBytes, "RESPONSE_BYTES")
    }

    fun consumeParsedItem(count: Int = 1) {
        checkActive()
        requireWithin(count >= 0, "PARSED_ITEMS")
        parsedItems = checkedAdd(parsedItems.toLong(), count.toLong(), "PARSED_ITEMS").toInt()
        requireWithin(parsedItems <= budget.maxParsedItems, "PARSED_ITEMS")
    }

    fun enqueueFrame() {
        checkActive()
        queueFrames++
        requireWithin(queueFrames <= budget.maxQueueFrames, "QUEUE_FRAMES")
    }

    fun dequeueFrame() {
        queueFrames = (queueFrames - 1).coerceAtLeast(0)
    }

    fun acquireConnection(controlRoute: Boolean = false) {
        checkActive()
        val dataPlaneLimit = budget.maxConnections - budget.reservedControlConnections
        val limit = if (controlRoute) budget.maxConnections else dataPlaneLimit
        connections++
        requireWithin(connections <= limit, "CONNECTIONS")
    }

    fun releaseConnection() {
        connections = (connections - 1).coerceAtLeast(0)
    }

    fun checkActive() {
        if (isCancelled()) {
            throw SecurityBoundaryException("CANCELLED", "Network work was cancelled")
        }
        requireWithin(nowMs() - startedAtMs <= budget.maxDurationMs, "DURATION")
    }

    private fun checkedAdd(current: Long, amount: Long, code: String): Long {
        requireWithin(amount >= 0L, code)
        if (Long.MAX_VALUE - current < amount) {
            throw SecurityBoundaryException(code, "Security budget counter overflow")
        }
        return current + amount
    }
}

class TraversalBudgetTracker(
    private val budget: TraversalBudget = NetworkSecurityDefaults.traversal,
    private val startedAtMs: Long,
    private val nowMs: () -> Long,
    private val isCancelled: () -> Boolean = { false },
) {
    private val visited = mutableSetOf<String>()
    var entries: Int = 0
        private set
    var aggregatePathBytes: Long = 0L
        private set

    fun visit(identity: String, relativePath: UntrustedRelativePath, depth: Int) {
        if (isCancelled()) {
            throw SecurityBoundaryException("CANCELLED", "Traversal was cancelled")
        }
        requireWithin(nowMs() - startedAtMs <= budget.maxDurationMs, "TRAVERSAL_DURATION")
        requireWithin(depth in 0..budget.maxDepth, "TRAVERSAL_DEPTH")
        requireWithin(identity.isNotBlank(), "TRAVERSAL_IDENTITY")
        requireWithin(visited.add(identity), "TRAVERSAL_CYCLE")
        requireWithin(visited.size <= budget.maxVisitedIdentities, "TRAVERSAL_VISITED")
        entries++
        requireWithin(entries <= budget.maxEntries, "TRAVERSAL_ENTRIES")
        val pathBytes = relativePath.normalized.encodeToByteArray().size.toLong()
        if (Long.MAX_VALUE - aggregatePathBytes < pathBytes) {
            throw SecurityBoundaryException("TRAVERSAL_PATH_BYTES", "Traversal path counter overflow")
        }
        aggregatePathBytes += pathBytes
        requireWithin(aggregatePathBytes <= budget.maxAggregatePathBytes, "TRAVERSAL_PATH_BYTES")
    }
}

private fun requireWithin(condition: Boolean, code: String) {
    if (!condition) {
        throw SecurityBoundaryException(code, "Security work budget exceeded: $code")
    }
}
