package app.filemanager.service.webrtc.transfer

import app.filemanager.service.webrtc.models.WebRtcDataChannel
import app.filemanager.service.webrtc.models.WebRtcDataChannelState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

internal const val WEB_RTC_MIN_PARALLEL_STREAMS = 1
internal const val WEB_RTC_MAX_PARALLEL_STREAMS = 12
internal const val WEB_RTC_MAX_DATA_CHANNEL_QUEUE_CAPACITY = 32
internal const val WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES = 256 * 1024
internal const val WEB_RTC_MIN_TRANSPORT_FRAME_BYTES = 32 * 1024
internal const val WEB_RTC_MIN_DATA_CHANNEL_CHUNK_BYTES = 16 * 1024
internal const val WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL = "payload"

private const val WEB_RTC_MAX_TRANSPORT_BUFFERED_AMOUNT_BYTES = 256L * 1024L * 1024L

internal data class WebRtcTransferChannelTuning(
    val chunkSize: Long,
    val bufferedAmountLimit: Long,
    val totalBufferedAmountLimit: Long,
    val bufferedAmountDelayMs: Long
)

internal data class WebRtcTransferDataChannelProfile(
    val label: String,
    val streamCount: Int,
    val streamQueueCapacity: Int,
    val tuning: WebRtcTransferChannelTuning
)

@Serializable
internal data class WebRtcTransportCapabilities(
    val version: Int = 1,
    val platformType: String,
    val profileLabel: String,
    val maxStreams: Int,
    val maxChunkPayloadBytes: Int,
    val maxStreamQueueCapacity: Int,
    val maxBufferedAmountLimit: Long,
    val maxTotalBufferedAmountLimit: Long,
    val bufferedAmountDelayMs: Long,
    val maxFrameBytes: Int
)

internal data class WebRtcStreamDeliveryMode(
    val ordered: Boolean,
    val maxRetransmits: Int?,
    val label: String
)

internal data class WebRtcNegotiatedTransferPlan(
    val profileLabel: String,
    val streamCount: Int,
    val streamQueueCapacity: Int,
    val tuning: WebRtcTransferChannelTuning,
    val frameLimitBytes: Int,
    val deliveryMode: WebRtcStreamDeliveryMode,
    val localCapabilities: WebRtcTransportCapabilities,
    val remoteCapabilities: WebRtcTransportCapabilities?,
    val source: String
)

internal fun isWebRtcPersistentPayloadChannelLabel(label: String): Boolean {
    return label == WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL
}

internal fun shouldRecreateWebRtcPersistentPayloadChannel(
    label: String?,
    state: WebRtcDataChannelState?
): Boolean {
    return label != WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL ||
        state == null ||
        state == WebRtcDataChannelState.Closed ||
        state == WebRtcDataChannelState.Closing
}

internal enum class WebRtcSendWindowAcquireResult {
    Acquired,
    Closed,
    Wait
}

private data class WebRtcStreamWindowState(
    var estimatedBufferedBytes: Long = 0L
)

private val webDataChannelTuning = WebRtcTransferChannelTuning(
    chunkSize = 96 * 1024L,
    bufferedAmountLimit = 2 * 1024 * 1024L,
    totalBufferedAmountLimit = 8 * 1024 * 1024L,
    bufferedAmountDelayMs = 3L
)

private val nativeDataChannelTuning = WebRtcTransferChannelTuning(
    chunkSize = 160 * 1024L,
    bufferedAmountLimit = 4 * 1024 * 1024L,
    totalBufferedAmountLimit = 24 * 1024 * 1024L,
    bufferedAmountDelayMs = 2L
)

private val desktopTurboDataChannelTuning = WebRtcTransferChannelTuning(
    chunkSize = 248 * 1024L,
    bufferedAmountLimit = 8 * 1024 * 1024L,
    totalBufferedAmountLimit = 64 * 1024 * 1024L,
    bufferedAmountDelayMs = 1L
)

private val relayDataChannelTuning = WebRtcTransferChannelTuning(
    chunkSize = 64 * 1024L,
    bufferedAmountLimit = 1 * 1024 * 1024L,
    totalBufferedAmountLimit = 4 * 1024 * 1024L,
    bufferedAmountDelayMs = 5L
)

private val webDataChannelProfile = WebRtcTransferDataChannelProfile(
    label = "web",
    streamCount = 4,
    streamQueueCapacity = 4,
    tuning = webDataChannelTuning
)

private val nativeDataChannelProfile = WebRtcTransferDataChannelProfile(
    label = "native",
    streamCount = 6,
    streamQueueCapacity = 6,
    tuning = nativeDataChannelTuning
)

private val desktopTurboDataChannelProfile = WebRtcTransferDataChannelProfile(
    label = "desktop-turbo",
    streamCount = WEB_RTC_MAX_PARALLEL_STREAMS,
    streamQueueCapacity = 12,
    tuning = desktopTurboDataChannelTuning
)

private val relayDataChannelProfile = WebRtcTransferDataChannelProfile(
    label = "relay",
    streamCount = 3,
    streamQueueCapacity = 3,
    tuning = relayDataChannelTuning
)

internal fun resolveLocalWebRtcDataChannelProfile(
    platformType: String,
    isRelay: Boolean = false
): WebRtcTransferDataChannelProfile {
    if (isRelay) return relayDataChannelProfile
    return when {
        isWebDataChannelType(platformType) -> webDataChannelProfile
        platformType.equals("JVM", ignoreCase = true) -> desktopTurboDataChannelProfile
        else -> nativeDataChannelProfile
    }
}

internal fun resolveWebRtcDataChannelProfile(
    localType: String,
    remoteType: String?,
    isRelay: Boolean = false
): WebRtcTransferDataChannelProfile {
    if (isRelay) return relayDataChannelProfile
    return when {
        isWebDataChannelType(localType) || isWebDataChannelType(remoteType) -> webDataChannelProfile
        isDesktopTurboDataChannelPair(localType, remoteType) -> desktopTurboDataChannelProfile
        else -> nativeDataChannelProfile
    }
}

internal fun WebRtcTransferDataChannelProfile.toTransportCapabilities(
    platformType: String
): WebRtcTransportCapabilities {
    return WebRtcTransportCapabilities(
        platformType = platformType,
        profileLabel = label,
        maxStreams = streamCount.coerceIn(WEB_RTC_MIN_PARALLEL_STREAMS, WEB_RTC_MAX_PARALLEL_STREAMS),
        maxChunkPayloadBytes = tuning.chunkSize.toInt().coerceAtLeast(1),
        maxStreamQueueCapacity = streamQueueCapacity.coerceIn(1, WEB_RTC_MAX_DATA_CHANNEL_QUEUE_CAPACITY),
        maxBufferedAmountLimit = tuning.bufferedAmountLimit.coerceAtLeast(1L),
        maxTotalBufferedAmountLimit = tuning.totalBufferedAmountLimit.coerceAtLeast(tuning.bufferedAmountLimit),
        bufferedAmountDelayMs = tuning.bufferedAmountDelayMs.coerceAtLeast(1L),
        maxFrameBytes = WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
    )
}

internal fun sanitizeWebRtcTransportCapabilities(
    capabilities: WebRtcTransportCapabilities
): WebRtcTransportCapabilities {
    val safeFrameBytes =
        capabilities.maxFrameBytes.coerceIn(WEB_RTC_MIN_TRANSPORT_FRAME_BYTES, WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES)
    val safeChunkBytes =
        capabilities.maxChunkPayloadBytes.coerceIn(WEB_RTC_MIN_DATA_CHANNEL_CHUNK_BYTES, safeFrameBytes)
    val safeBufferedAmountLimit = capabilities.maxBufferedAmountLimit.coerceIn(
        safeChunkBytes.toLong(),
        WEB_RTC_MAX_TRANSPORT_BUFFERED_AMOUNT_BYTES
    )
    val safeTotalBufferedAmountLimit = capabilities.maxTotalBufferedAmountLimit.coerceIn(
        safeBufferedAmountLimit,
        WEB_RTC_MAX_TRANSPORT_BUFFERED_AMOUNT_BYTES
    )
    return capabilities.copy(
        version = capabilities.version.coerceAtLeast(1),
        platformType = capabilities.platformType.ifBlank { "unknown" },
        profileLabel = capabilities.profileLabel.ifBlank { "unknown" },
        maxStreams = capabilities.maxStreams.coerceIn(WEB_RTC_MIN_PARALLEL_STREAMS, WEB_RTC_MAX_PARALLEL_STREAMS),
        maxChunkPayloadBytes = safeChunkBytes,
        maxStreamQueueCapacity = capabilities.maxStreamQueueCapacity.coerceIn(1, WEB_RTC_MAX_DATA_CHANNEL_QUEUE_CAPACITY),
        maxBufferedAmountLimit = safeBufferedAmountLimit,
        maxTotalBufferedAmountLimit = safeTotalBufferedAmountLimit,
        bufferedAmountDelayMs = capabilities.bufferedAmountDelayMs.coerceIn(1L, 20L),
        maxFrameBytes = safeFrameBytes
    )
}

internal fun buildFallbackWebRtcTransferPlan(
    localType: String,
    remoteType: String?,
    deliveryMode: WebRtcStreamDeliveryMode
): WebRtcNegotiatedTransferPlan {
    val fallbackProfile = resolveWebRtcDataChannelProfile(localType, remoteType)
    val fallbackCapabilities = fallbackProfile.toTransportCapabilities(localType)
    return WebRtcNegotiatedTransferPlan(
        profileLabel = fallbackProfile.label,
        streamCount = fallbackCapabilities.maxStreams.coerceIn(WEB_RTC_MIN_PARALLEL_STREAMS, WEB_RTC_MAX_PARALLEL_STREAMS),
        streamQueueCapacity = fallbackCapabilities.maxStreamQueueCapacity.coerceIn(1, WEB_RTC_MAX_DATA_CHANNEL_QUEUE_CAPACITY),
        tuning = fallbackProfile.tuning,
        frameLimitBytes = fallbackCapabilities.maxFrameBytes.coerceIn(
            WEB_RTC_MIN_TRANSPORT_FRAME_BYTES,
            WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
        ),
        deliveryMode = deliveryMode,
        localCapabilities = fallbackCapabilities,
        remoteCapabilities = null,
        source = "fallback"
    )
}

internal fun buildNegotiatedWebRtcTransferPlan(
    localCapabilities: WebRtcTransportCapabilities,
    remoteCapabilities: WebRtcTransportCapabilities,
    deliveryMode: WebRtcStreamDeliveryMode,
    source: String
): WebRtcNegotiatedTransferPlan {
    val frameLimitBytes = minOf(
        WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES,
        localCapabilities.maxFrameBytes,
        remoteCapabilities.maxFrameBytes
    ).coerceIn(WEB_RTC_MIN_TRANSPORT_FRAME_BYTES, WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES)
    val chunkSize = minOf(
        localCapabilities.maxChunkPayloadBytes,
        remoteCapabilities.maxChunkPayloadBytes,
        frameLimitBytes
    ).coerceIn(WEB_RTC_MIN_DATA_CHANNEL_CHUNK_BYTES, frameLimitBytes)
    val bufferedAmountLimit = minOf(
        localCapabilities.maxBufferedAmountLimit,
        remoteCapabilities.maxBufferedAmountLimit
    ).coerceAtLeast(chunkSize.toLong())
    val totalBufferedAmountLimit = minOf(
        localCapabilities.maxTotalBufferedAmountLimit,
        remoteCapabilities.maxTotalBufferedAmountLimit
    ).coerceAtLeast(bufferedAmountLimit)
    val streamCount = minOf(localCapabilities.maxStreams, remoteCapabilities.maxStreams)
        .coerceIn(WEB_RTC_MIN_PARALLEL_STREAMS, WEB_RTC_MAX_PARALLEL_STREAMS)
    val streamQueueCapacity = minOf(
        localCapabilities.maxStreamQueueCapacity,
        remoteCapabilities.maxStreamQueueCapacity
    ).coerceIn(1, WEB_RTC_MAX_DATA_CHANNEL_QUEUE_CAPACITY)
    val negotiatedProfileLabel =
        if (localCapabilities.profileLabel.equals(remoteCapabilities.profileLabel, ignoreCase = true)) {
            localCapabilities.profileLabel
        } else {
            "${localCapabilities.profileLabel}/${remoteCapabilities.profileLabel}"
        }
    return WebRtcNegotiatedTransferPlan(
        profileLabel = negotiatedProfileLabel,
        streamCount = streamCount,
        streamQueueCapacity = streamQueueCapacity,
        tuning = WebRtcTransferChannelTuning(
            chunkSize = chunkSize.toLong(),
            bufferedAmountLimit = bufferedAmountLimit,
            totalBufferedAmountLimit = totalBufferedAmountLimit,
            bufferedAmountDelayMs = maxOf(
                localCapabilities.bufferedAmountDelayMs,
                remoteCapabilities.bufferedAmountDelayMs
            ).coerceAtLeast(1L)
        ),
        frameLimitBytes = frameLimitBytes,
        deliveryMode = deliveryMode,
        localCapabilities = localCapabilities,
        remoteCapabilities = remoteCapabilities,
        source = source
    )
}

internal fun adaptWebRtcTransferPlanForConcurrency(
    plan: WebRtcNegotiatedTransferPlan,
    activeTransferCount: Int
): WebRtcNegotiatedTransferPlan {
    val safeActiveTransferCount = activeTransferCount.coerceAtLeast(1)
    if (safeActiveTransferCount == 1) return plan

    val adaptedStreamCount = (plan.streamCount / safeActiveTransferCount).coerceIn(
        WEB_RTC_MIN_PARALLEL_STREAMS,
        plan.streamCount.coerceAtLeast(WEB_RTC_MIN_PARALLEL_STREAMS)
    )
    val adaptedStreamQueueCapacity = (plan.streamQueueCapacity / safeActiveTransferCount).coerceIn(
        1,
        plan.streamQueueCapacity.coerceAtLeast(1)
    )
    val adaptedBufferedAmountLimit = (plan.tuning.bufferedAmountLimit / safeActiveTransferCount.toLong())
        .coerceAtLeast(plan.tuning.chunkSize.coerceAtLeast(1L))
    val adaptedTotalBufferedAmountLimit = (plan.tuning.totalBufferedAmountLimit / safeActiveTransferCount.toLong())
        .coerceAtLeast(adaptedBufferedAmountLimit)

    return plan.copy(
        streamCount = adaptedStreamCount,
        streamQueueCapacity = adaptedStreamQueueCapacity,
        tuning = plan.tuning.copy(
            bufferedAmountLimit = adaptedBufferedAmountLimit,
            totalBufferedAmountLimit = adaptedTotalBufferedAmountLimit
        )
    )
}

internal fun resolveWebRtcChunkPayloadSize(
    tuning: WebRtcTransferChannelTuning,
    transferId: String,
    striped: Boolean,
    frameLimitBytes: Int = WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
): Int {
    val requested = tuning.chunkSize.toInt().coerceAtLeast(1)
    val safeFrameLimitBytes = frameLimitBytes.coerceIn(1, WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES)
    val overhead = if (striped) {
        val transferIdBytes = transferId.encodeToByteArray().size
        1 + 1 + 1 + transferIdBytes + 1 + 8
    } else {
        1
    }
    val maxPayload = (safeFrameLimitBytes - overhead).coerceAtLeast(1)
    return requested.coerceAtMost(maxPayload)
}

internal fun sumWebRtcBufferedAmount(channels: List<WebRtcDataChannel>): Long {
    return channels.sumOf { channel ->
        when (channel.state) {
            WebRtcDataChannelState.Closed -> 0L
            else -> channel.bufferedAmount
        }
    }
}

internal class WebRtcStripedSendWindow(
    private val channels: List<WebRtcDataChannel>,
    private val tuning: WebRtcTransferChannelTuning,
    private val nowMs: () -> Long,
    private val refreshIntervalMs: Long = 4L,
    private val reservationThreshold: Int = 8
) {
    private val states = MutableList(channels.size) { WebRtcStreamWindowState() }
    private val mutex = Mutex()
    private var totalEstimatedBufferedBytes = 0L
    private var lastRefreshAtMs = 0L
    private var reservationsSinceRefresh = 0

    suspend fun tryAcquire(streamIndex: Int, frameBytes: Long): WebRtcSendWindowAcquireResult {
        if (frameBytes <= 0L) return WebRtcSendWindowAcquireResult.Acquired
        if (streamIndex !in channels.indices) return WebRtcSendWindowAcquireResult.Closed
        return mutex.withLock {
            if (channels[streamIndex].state != WebRtcDataChannelState.Open) {
                return@withLock WebRtcSendWindowAcquireResult.Closed
            }
            refreshLocked(force = shouldRefreshLocked(streamIndex, frameBytes))
            val state = states[streamIndex]
            if (channels[streamIndex].state != WebRtcDataChannelState.Open) {
                return@withLock WebRtcSendWindowAcquireResult.Closed
            }
            if (
                safeAdd(state.estimatedBufferedBytes, frameBytes) >= tuning.bufferedAmountLimit ||
                safeAdd(totalEstimatedBufferedBytes, frameBytes) >= tuning.totalBufferedAmountLimit
            ) {
                return@withLock WebRtcSendWindowAcquireResult.Wait
            }
            state.estimatedBufferedBytes = safeAdd(state.estimatedBufferedBytes, frameBytes)
            totalEstimatedBufferedBytes = safeAdd(totalEstimatedBufferedBytes, frameBytes)
            reservationsSinceRefresh += 1
            WebRtcSendWindowAcquireResult.Acquired
        }
    }

    suspend fun release(streamIndex: Int, frameBytes: Long) {
        if (frameBytes <= 0L || streamIndex !in states.indices) return
        mutex.withLock {
            val state = states[streamIndex]
            state.estimatedBufferedBytes =
                (state.estimatedBufferedBytes - frameBytes).coerceAtLeast(0L)
            totalEstimatedBufferedBytes =
                (totalEstimatedBufferedBytes - frameBytes).coerceAtLeast(0L)
        }
    }

    suspend fun snapshotTotalBuffered(forceRefresh: Boolean = false): Long {
        return mutex.withLock {
            refreshLocked(force = forceRefresh)
            totalEstimatedBufferedBytes
        }
    }

    private fun shouldRefreshLocked(streamIndex: Int, frameBytes: Long): Boolean {
        if (lastRefreshAtMs <= 0L) return true
        if (reservationsSinceRefresh >= maxOf(channels.size * 4, reservationThreshold)) {
            return true
        }
        if (nowMs() - lastRefreshAtMs >= refreshIntervalMs) return true
        val state = states[streamIndex]
        return safeAdd(state.estimatedBufferedBytes, frameBytes) >= tuning.bufferedAmountLimit ||
            safeAdd(totalEstimatedBufferedBytes, frameBytes) >= tuning.totalBufferedAmountLimit
    }

    private fun refreshLocked(force: Boolean) {
        if (!force && reservationsSinceRefresh <= 0) return
        var total = 0L
        states.forEachIndexed { index, state ->
            val estimated = when (channels[index].state) {
                WebRtcDataChannelState.Closed -> 0L
                else -> channels[index].bufferedAmount.coerceAtLeast(0L)
            }
            state.estimatedBufferedBytes = estimated
            total = safeAdd(total, estimated)
        }
        totalEstimatedBufferedBytes = total
        lastRefreshAtMs = nowMs()
        reservationsSinceRefresh = 0
    }

    private fun safeAdd(left: Long, right: Long): Long {
        val sum = left + right
        return if (sum < left) Long.MAX_VALUE else sum
    }
}

private fun isWebDataChannelType(type: String?): Boolean {
    return type.equals("JS", ignoreCase = true)
}

private fun isDesktopTurboDataChannelPair(localType: String?, remoteType: String?): Boolean {
    return localType.equals("JVM", true) && remoteType.equals("JVM", true)
}
