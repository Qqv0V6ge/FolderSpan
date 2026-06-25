package app.filemanager.service.webrtc

import app.filemanager.service.webrtc.models.WebRtcDataChannelState
import app.filemanager.service.webrtc.transfer.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRtcTransferHelpersTest {
    @Test
    fun sanitizeTransportCapabilitiesClampsUnsafeValues() {
        val sanitized = sanitizeWebRtcTransportCapabilities(
            WebRtcTransportCapabilities(
                version = 0,
                platformType = "",
                profileLabel = "",
                maxStreams = 999,
                maxChunkPayloadBytes = 1,
                maxStreamQueueCapacity = 999,
                maxBufferedAmountLimit = 1L,
                maxTotalBufferedAmountLimit = Long.MAX_VALUE,
                bufferedAmountDelayMs = 0L,
                maxFrameBytes = 1
            )
        )

        assertEquals(1, sanitized.version)
        assertEquals("unknown", sanitized.platformType)
        assertEquals("unknown", sanitized.profileLabel)
        assertEquals(WEB_RTC_MAX_PARALLEL_STREAMS, sanitized.maxStreams)
        assertEquals(WEB_RTC_MIN_DATA_CHANNEL_CHUNK_BYTES, sanitized.maxChunkPayloadBytes)
        assertEquals(WEB_RTC_MAX_DATA_CHANNEL_QUEUE_CAPACITY, sanitized.maxStreamQueueCapacity)
        assertTrue(sanitized.maxBufferedAmountLimit >= sanitized.maxChunkPayloadBytes)
        assertTrue(sanitized.maxTotalBufferedAmountLimit >= sanitized.maxBufferedAmountLimit)
        assertEquals(1L, sanitized.bufferedAmountDelayMs)
        assertEquals(WEB_RTC_MIN_TRANSPORT_FRAME_BYTES, sanitized.maxFrameBytes)
    }

    @Test
    fun negotiatedTransferPlanUsesSafestCommonValues() {
        val local = WebRtcTransportCapabilities(
            platformType = "JVM",
            profileLabel = "desktop-turbo",
            maxStreams = 12,
            maxChunkPayloadBytes = 240 * 1024,
            maxStreamQueueCapacity = 12,
            maxBufferedAmountLimit = 8L * 1024L * 1024L,
            maxTotalBufferedAmountLimit = 64L * 1024L * 1024L,
            bufferedAmountDelayMs = 1L,
            maxFrameBytes = WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
        )
        val remote = WebRtcTransportCapabilities(
            platformType = "Android",
            profileLabel = "native",
            maxStreams = 6,
            maxChunkPayloadBytes = 128 * 1024,
            maxStreamQueueCapacity = 4,
            maxBufferedAmountLimit = 2L * 1024L * 1024L,
            maxTotalBufferedAmountLimit = 10L * 1024L * 1024L,
            bufferedAmountDelayMs = 3L,
            maxFrameBytes = 192 * 1024
        )

        val plan = buildNegotiatedWebRtcTransferPlan(
            localCapabilities = local,
            remoteCapabilities = remote,
            deliveryMode = WebRtcStreamDeliveryMode(
                ordered = false,
                maxRetransmits = null,
                label = "reliable-unordered"
            ),
            source = "capability"
        )

        assertEquals(6, plan.streamCount)
        assertEquals(4, plan.streamQueueCapacity)
        assertEquals(128 * 1024L, plan.tuning.chunkSize)
        assertEquals(2L * 1024L * 1024L, plan.tuning.bufferedAmountLimit)
        assertEquals(10L * 1024L * 1024L, plan.tuning.totalBufferedAmountLimit)
        assertEquals(3L, plan.tuning.bufferedAmountDelayMs)
        assertEquals(192 * 1024, plan.frameLimitBytes)
    }

    @Test
    fun fallbackTransferPlanUsesWebProfileWhenPeerIsWeb() {
        val plan = buildFallbackWebRtcTransferPlan(
            localType = "JVM",
            remoteType = "JS",
            deliveryMode = WebRtcStreamDeliveryMode(
                ordered = false,
                maxRetransmits = null,
                label = "reliable-unordered"
            )
        )

        assertEquals("web", plan.profileLabel)
        assertEquals(4, plan.streamCount)
        assertEquals(4, plan.streamQueueCapacity)
        assertEquals(96 * 1024L, plan.tuning.chunkSize)
    }

    @Test
    fun chunkPayloadSizeReservesStripedFrameOverhead() {
        val tuning = WebRtcTransferChannelTuning(
            chunkSize = 256 * 1024L,
            bufferedAmountLimit = 4L * 1024L * 1024L,
            totalBufferedAmountLimit = 16L * 1024L * 1024L,
            bufferedAmountDelayMs = 2L
        )

        val actual = resolveWebRtcChunkPayloadSize(
            tuning = tuning,
            transferId = "transfer-123456",
            striped = true,
            frameLimitBytes = 64 * 1024
        )

        assertTrue(actual < 64 * 1024)
        assertTrue(actual > 0)
    }

    @Test
    fun adaptTransferPlanForConcurrencySplitsSharedBudget() {
        val original = WebRtcNegotiatedTransferPlan(
            profileLabel = "desktop-turbo",
            streamCount = 12,
            streamQueueCapacity = 12,
            tuning = WebRtcTransferChannelTuning(
                chunkSize = 248 * 1024L,
                bufferedAmountLimit = 12L * 1024L * 1024L,
                totalBufferedAmountLimit = 60L * 1024L * 1024L,
                bufferedAmountDelayMs = 1L
            ),
            frameLimitBytes = WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES,
            deliveryMode = WebRtcStreamDeliveryMode(
                ordered = false,
                maxRetransmits = null,
                label = "reliable-unordered"
            ),
            localCapabilities = WebRtcTransportCapabilities(
                platformType = "JVM",
                profileLabel = "desktop-turbo",
                maxStreams = 12,
                maxChunkPayloadBytes = 248 * 1024,
                maxStreamQueueCapacity = 12,
                maxBufferedAmountLimit = 12L * 1024L * 1024L,
                maxTotalBufferedAmountLimit = 60L * 1024L * 1024L,
                bufferedAmountDelayMs = 1L,
                maxFrameBytes = WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES
            ),
            remoteCapabilities = null,
            source = "capability"
        )

        val adapted = adaptWebRtcTransferPlanForConcurrency(
            plan = original,
            activeTransferCount = 3
        )

        assertEquals(4, adapted.streamCount)
        assertEquals(4, adapted.streamQueueCapacity)
        assertEquals(original.tuning.chunkSize, adapted.tuning.chunkSize)
        assertEquals(4L * 1024L * 1024L, adapted.tuning.bufferedAmountLimit)
        assertEquals(20L * 1024L * 1024L, adapted.tuning.totalBufferedAmountLimit)
        assertEquals(original.frameLimitBytes, adapted.frameLimitBytes)
    }

    @Test
    fun adaptTransferPlanForConcurrencyKeepsSingleTransferPlanUntouched() {
        val original = buildFallbackWebRtcTransferPlan(
            localType = "JVM",
            remoteType = "Android",
            deliveryMode = WebRtcStreamDeliveryMode(
                ordered = false,
                maxRetransmits = null,
                label = "reliable-unordered"
            )
        )

        val adapted = adaptWebRtcTransferPlanForConcurrency(
            plan = original,
            activeTransferCount = 1
        )

        assertEquals(original, adapted)
    }

    @Test
    fun persistentPayloadChannelCanBeReusedWhileOpen() {
        assertTrue(isWebRtcPersistentPayloadChannelLabel(WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL))
        assertFalse(
            shouldRecreateWebRtcPersistentPayloadChannel(
                label = WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL,
                state = WebRtcDataChannelState.Open
            )
        )
        assertFalse(
            shouldRecreateWebRtcPersistentPayloadChannel(
                label = WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL,
                state = WebRtcDataChannelState.Connecting
            )
        )
    }

    @Test
    fun persistentPayloadChannelRequiresRecreateAfterClosureOrLabelMismatch() {
        assertTrue(
            shouldRecreateWebRtcPersistentPayloadChannel(
                label = WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL,
                state = WebRtcDataChannelState.Closed
            )
        )
        assertTrue(
            shouldRecreateWebRtcPersistentPayloadChannel(
                label = WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL,
                state = WebRtcDataChannelState.Closing
            )
        )
        assertTrue(
            shouldRecreateWebRtcPersistentPayloadChannel(
                label = "file:transfer-1:0",
                state = WebRtcDataChannelState.Open
            )
        )
        assertTrue(
            shouldRecreateWebRtcPersistentPayloadChannel(
                label = null,
                state = null
            )
        )
    }

    @Test
    fun transferIdleTimeoutTrackerResetsWindowWhenProgressAdvances() {
        val tracker = TransferIdleTimeoutTracker(timeoutMs = 1_000L)

        assertTrue(tracker.onSlice(progress = 0L, elapsedMs = 400L, paused = false))
        assertEquals(600L, tracker.remainingMs())

        assertTrue(tracker.onSlice(progress = 128L, elapsedMs = 400L, paused = false))
        assertEquals(1_000L, tracker.remainingMs())

        assertTrue(tracker.onSlice(progress = 128L, elapsedMs = 700L, paused = false))
        assertEquals(300L, tracker.remainingMs())

        assertFalse(tracker.onSlice(progress = 128L, elapsedMs = 301L, paused = false))
        assertEquals(0L, tracker.remainingMs())
    }

    @Test
    fun transferIdleTimeoutTrackerDoesNotConsumeBudgetWhilePaused() {
        val tracker = TransferIdleTimeoutTracker(timeoutMs = 500L)

        assertTrue(tracker.onSlice(progress = 0L, elapsedMs = 450L, paused = true))
        assertEquals(500L, tracker.remainingMs())

        assertTrue(tracker.onSlice(progress = 0L, elapsedMs = 300L, paused = false))
        assertEquals(200L, tracker.remainingMs())
    }
}
