package com.folderspan.ui.screen.device

import androidx.compose.ui.unit.dp
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceConversationSummary
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceMessagesScreenTest {
    @Test
    fun conversationListIncludesOnlineAndOfflineHistoryPeers() {
        val summaries = listOf(
            DeviceConversationSummary("offline-peer", 200L, 3L),
            DeviceConversationSummary("both-peer", 100L, 0L),
        )
        val endpoints = setOf(
            endpoint("online-peer", DeviceMessageTransport.Session),
            endpoint("both-peer", DeviceMessageTransport.WebRtc),
        )

        assertEquals(
            listOf("offline-peer", "both-peer", "online-peer"),
            buildDeviceMessagePeerIds(summaries, endpoints),
        )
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
    fun conversationKeepsCurrentEndpointAndFallsBackWithoutASelector() {
        val session = endpoint("peer", DeviceMessageTransport.Session)
        val webRtc = endpoint("peer", DeviceMessageTransport.WebRtc)

        assertEquals(
            webRtc,
            resolveDeviceMessageConversationEndpoint(webRtc, session, listOf(session, webRtc)),
        )
        assertEquals(
            session,
            resolveDeviceMessageConversationEndpoint(webRtc, session, listOf(session)),
        )
        assertEquals(
            webRtc,
            resolveDeviceMessageConversationEndpoint(null, null, listOf(webRtc)),
        )
    }

    @Test
    fun composerCountsUnicodeCharactersInsteadOfUtf8Bytes() {
        assertEquals(3, deviceMessageCharacterCount("A你😀"))
        assertEquals(0, deviceMessageCharacterCount(""))
    }

    @Test
    fun longMessageUsesExpandablePresentation() {
        assertFalse(shouldCollapseDeviceMessageBody("short"))
        assertTrue(shouldCollapseDeviceMessageBody("x".repeat(481)))
    }

    @Test
    fun compactWindowUsesSingleColumnAndReadableBubbleWidth() {
        val layout = calculateDeviceMessageLayout(maxWidth = 599.dp, maxHeight = 800.dp)

        assertEquals(1, deviceMessageConversationColumnCount(599.dp, layout))
        assertEquals(12.dp, layout.horizontalPadding)
        assertEquals(600.dp, layout.conversationContentMaxWidth)
        assertEquals(0.94f, layout.messageBubbleWidthFraction)
        assertEquals(5, layout.composerMaxLines)
    }

    @Test
    fun widerWindowsAddColumnsAndKeepConversationContentBounded() {
        val expanded = calculateDeviceMessageLayout(maxWidth = 1000.dp, maxHeight = 800.dp)
        val large = calculateDeviceMessageLayout(maxWidth = 1600.dp, maxHeight = 1000.dp)

        assertEquals(2, deviceMessageConversationColumnCount(1000.dp, expanded))
        assertEquals(920.dp, expanded.conversationContentMaxWidth)
        assertEquals(3, deviceMessageConversationColumnCount(1600.dp, large))
        assertEquals(1200.dp, large.conversationListMaxWidth)
        assertEquals(960.dp, large.conversationContentMaxWidth)
        assertEquals(720.dp, large.messageBubbleMaxWidth)
    }

    @Test
    fun shortWindowReducesVerticalSpacingAndComposerGrowth() {
        val layout = calculateDeviceMessageLayout(maxWidth = 900.dp, maxHeight = 479.dp)

        assertEquals(8.dp, layout.verticalPadding)
        assertEquals(3, layout.composerMaxLines)
    }

    private fun endpoint(peerId: String, transport: DeviceMessageTransport) =
        DeviceMessageEndpointIdentity(
            peerDeviceId = peerId,
            transport = transport,
            connectionId = "$peerId-${transport.name}",
        )
}
