package com.folderspan.ui.screen.device

import strings.AppStrings

import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceConversationSummary
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.test.ChineseLocalizationTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceMessagesScreenTest : ChineseLocalizationTest() {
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
        assertEquals(3, deviceMessageCharacterCount(AppStrings.ui_test_device_messages_screen_you))
        assertEquals(0, deviceMessageCharacterCount(""))
    }

    @Test
    fun longMessageUsesExpandablePresentation() {
        assertFalse(shouldCollapseDeviceMessageBody("short"))
        assertTrue(shouldCollapseDeviceMessageBody("x".repeat(481)))
    }

    private fun endpoint(peerId: String, transport: DeviceMessageTransport) =
        DeviceMessageEndpointIdentity(
            peerDeviceId = peerId,
            transport = transport,
            connectionId = "$peerId-${transport.name}",
        )
}
