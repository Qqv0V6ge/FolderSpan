package com.folderspan.ui.screen.device

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceConversationSummary
import com.folderspan.service.message.DeviceHistoryPeriod
import com.folderspan.service.message.DeviceHistoryRange
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.utils.WindowSizeClass
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceMessagesScreenTest : ChineseLocalizationTest() {
    @Test
    fun dynamicThemeKeepsMessageTextAndActionsReadableOnSentMessages() {
        val day = lightColorScheme(
            secondaryContainer = Color(0xFF6E7488), surfaceContainerLowest = Color.White,
            onSurface = Color(0xFF1A1B20), primary = Color(0xFF2A4174),
        )
        val night = darkColorScheme(
            secondaryContainer = Color(0xFF8A90A5), surfaceContainerLowest = Color(0xFF0C0D12),
            onSurface = Color(0xFFFCFAFF), primary = Color(0xFFB7CAFF),
        )
        for (scheme in listOf(day, night)) {
            val background = scheme.conversationContainer().luminance()
            for (foreground in listOf(scheme.onSurface, scheme.onSurfaceVariant, scheme.primary, scheme.error)) {
                val value = foreground.luminance()
                assertTrue((maxOf(background, value) + 0.05f) / (minOf(background, value) + 0.05f) >= 4.5f)
            }
        }
    }

    @Test
    fun deviceRowsOnlySplitWhenBothColumnsCanShowStatusAndTime() {
        assertEquals(1, conversationListColumns(WindowSizeClass.Compact))
        assertEquals(1, conversationListColumns(WindowSizeClass.Medium))
        assertEquals(1, conversationListColumns(WindowSizeClass.Expanded))
        assertEquals(2, conversationListColumns(WindowSizeClass.Large))
        assertEquals(2, conversationListColumns(WindowSizeClass.ExtraLarge))
    }

    @Test
    fun historyPanelUsesTheWidthRemainingForTheConversation() {
        assertEquals(0.dp, conversationPanelWidth(390.dp, 844.dp))
        assertEquals(0.dp, conversationPanelWidth(839.dp, 325.dp))
        assertEquals(304.dp, conversationPanelWidth(840.dp, 325.dp))
        assertEquals(352.dp, conversationPanelWidth(1200.dp, 720.dp))
        assertEquals(400.dp, conversationPanelWidth(1600.dp, 900.dp))
    }

    @Test
    fun conversationListIncludesOnlineAndOfflineHistoryPeers() {
        val summaries = listOf(
            DeviceConversationSummary("offline-peer", 200L, 3L),
            DeviceConversationSummary("both-peer", 100L, 0L),
        )
        val online = setOf("online-peer", "both-peer", "nearby")
        val peers = buildDeviceMessagePeerIds(summaries, online)
        assertEquals(
            listOf("both-peer", "nearby", "online-peer", "offline-peer"),
            ConversationFilter().selectPeers(peers, online, emptyMap(), summaries.associateBy { it.peerDeviceId }, emptyMap()),
        )
    }

    @Test
    fun deviceFiltersCombineLivePresenceUnreadPlatformNameIdAndLocalMatches() {
        val peers = listOf("p1", "p2", "p3")
        val devices = mapOf("p1" to ConversationDevice("A Studio", DeviceType.JVM), "p2" to ConversationDevice("Android", DeviceType.Android))
        val summaries = listOf(DeviceConversationSummary("p1", 200, 0), DeviceConversationSummary("p2", 100, 3))
            .associateBy { it.peerDeviceId }
        fun select(filter: ConversationFilter, keyword: String = "") =
            filter.copy(query = keyword).selectPeers(peers, setOf("p2", "p3"), devices, summaries, mapOf("p3" to 1L).filterKeys { keyword == "photo" })

        val all = ConversationFilter()
        assertEquals(listOf("p2", "p3", "p1"), select(all))
        assertEquals(listOf("p3"), select(all, "P3"))
        assertEquals(listOf("p3"), select(all, "photo"))
        assertEquals(listOf("p1"), select(all.copy(online = false), "stuDio"))
        val unread = all.copy(online = true, unread = true, platform = DeviceType.Android)
        assertEquals(listOf("p2"), select(unread))
        assertTrue(select(unread.copy(platform = DeviceType.JVM)).isEmpty())
        assertTrue(select(unread.copy(online = false)).isEmpty())
        assertEquals(listOf("p2", "p3", "p1"), select(all.copy(sort = ConversationSort.Unread)))
        assertEquals(listOf("p2", "p3", "p1"), select(all.copy(sort = ConversationSort.Name)))
    }

    @Test
    fun historyRangesIncludeTodayFromLocalMidnightAcrossMonthBoundaries() {
        val today = LocalDate(2024, 3, 1)
        val zone = TimeZone.of("+08:00")
        val period = DeviceHistoryPeriod.Today
        assertEquals(Instant.parse("2024-02-29T16:00:00Z").toEpochMilliseconds(), period.sinceMillis(zone, today))
        assertEquals(Instant.parse("2024-03-01T16:00:00Z").toEpochMilliseconds(), period.sinceMillis(zone, LocalDate(2024, 3, 2)))
        assertEquals(Instant.parse("2024-02-23T16:00:00Z").toEpochMilliseconds(), DeviceHistoryPeriod.Last7Days.sinceMillis(zone, today))
        assertEquals(Instant.parse("2024-01-31T16:00:00Z").toEpochMilliseconds(), DeviceHistoryPeriod.Last30Days.sinceMillis(zone, today))
    }

    @Test
    fun customRangeUsesLocalMinutesAndRejectsReversedTimes() {
        val zone = TimeZone.of("+08:00")
        val minute = LocalDateTime(2024, 2, 29, 0, 1)
        val start = Instant.parse("2024-02-28T16:01:00Z").toEpochMilliseconds()
        assertEquals(start..(start + 59_999), DeviceHistoryRange(minute, minute).millis(zone))
        val midnight = LocalDateTime(2024, 2, 29, 0, 0)
        assertEquals(null, DeviceHistoryRange(minute, midnight).millis(zone))
    }

    @Test
    fun composerRequiresOnlineEndpointAndValidUtf8Length() {
        assertFalse(canSendDeviceMessage("hello", 5, endpointOnline = false, operationInProgress = false))
        assertFalse(canSendDeviceMessage("   ", 3, endpointOnline = true, operationInProgress = false))
        assertFalse(
            canSendDeviceMessage(
                "x",
                DEVICE_MESSAGE_MAX_BODY_BYTES + 1,
                endpointOnline = true,
                operationInProgress = false,
            ),
        )
        assertTrue(
            canSendDeviceMessage(
                "x",
                DEVICE_MESSAGE_MAX_BODY_BYTES,
                endpointOnline = true,
                operationInProgress = false,
            ),
        )
    }

    @Test
    fun composerMeasuresMultibyteInputAtTheExactLimitAndRejectsDoubleSubmission() {
        val body = "😀".repeat(DEVICE_MESSAGE_MAX_BODY_BYTES / 4)
        val bytes = body.encodeToByteArray().size
        assertTrue(canSendDeviceMessage(body, bytes, endpointOnline = true, operationInProgress = false))
        assertFalse(canSendDeviceMessage(body + "x", bytes + 1, endpointOnline = true, operationInProgress = false))
        assertFalse(canSendDeviceMessage(body, bytes, endpointOnline = true, operationInProgress = true))
    }

    @Test
    fun conversationKeepsCurrentEndpointAndFallsBackWithoutASelector() {
        val firstSession = endpoint("peer", DeviceMessageTransport.Session, "first")
        val replacementSession = endpoint("peer", DeviceMessageTransport.Session, "replacement")

        assertEquals(
            firstSession,
            resolveDeviceMessageConversationEndpoint(
                firstSession,
                replacementSession,
                listOf(firstSession, replacementSession),
            ),
        )
        assertEquals(
            replacementSession,
            resolveDeviceMessageConversationEndpoint(firstSession, replacementSession, listOf(replacementSession)),
        )
        assertEquals(
            firstSession,
            resolveDeviceMessageConversationEndpoint(null, null, listOf(firstSession)),
        )
    }

    @Test
    fun longMessageUsesExpandablePresentation() {
        assertFalse(shouldCollapseDeviceMessageBody("short"))
        assertTrue(shouldCollapseDeviceMessageBody("x".repeat(481)))
    }

    private fun endpoint(
        peerId: String,
        transport: DeviceMessageTransport,
        connectionId: String = "$peerId-${transport.name}",
    ) =
        DeviceMessageEndpointIdentity(
            peerDeviceId = peerId,
            transport = transport,
            connectionId = connectionId,
        )
}
