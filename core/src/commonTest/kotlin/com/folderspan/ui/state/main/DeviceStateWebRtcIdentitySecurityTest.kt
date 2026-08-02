package com.folderspan.ui.state.main

import com.folderspan.data.main.device.DeviceConnectType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DeviceStateWebRtcIdentitySecurityTest {
    @Test
    fun storedAutoConnectPolicyStillRequiresManualApproval() {
        assertEquals(
            WebRtcConnectDecision.Waiting,
            resolveStoredWebRtcConnectDecision(DeviceConnectType.AUTO_CONNECT),
        )
        assertEquals(
            WebRtcConnectDecision.Reject,
            resolveStoredWebRtcConnectDecision(DeviceConnectType.PERMANENTLY_BANNED),
        )
    }

    @Test
    fun peerControllerOwnershipFailsClosedForMissingOrCollidingIds() {
        assertEquals(
            WebRtcPeerControllerOwnership.Room,
            resolveWebRtcPeerControllerOwnership("peer", setOf("peer"), emptySet()),
        )
        assertEquals(
            WebRtcPeerControllerOwnership.Browser,
            resolveWebRtcPeerControllerOwnership("peer", emptySet(), setOf("peer")),
        )
        assertFailsWith<IllegalArgumentException> {
            resolveWebRtcPeerControllerOwnership("peer", emptySet(), emptySet())
        }
        assertFailsWith<IllegalArgumentException> {
            resolveWebRtcPeerControllerOwnership("peer", setOf("peer"), setOf("peer"))
        }
        assertEquals(
            setOf("peer"),
            findCrossControllerWebRtcPeerIdCollisions(
                roomPeerIds = setOf("peer", "room-only"),
                browserPeerIds = setOf("peer", "browser-only"),
            ),
        )
    }

    @Test
    fun shareRequestAdmissionIsGloballyBoundedButAllowsExistingIdsToPoll() {
        val retained = setOf("one", "two")
        assertEquals(true, canAdmitShareRequestId("one", retained, maxEntries = 2))
        assertEquals(false, canAdmitShareRequestId("three", retained, maxEntries = 2))
        assertEquals(true, canAdmitShareRequestId("three", retained, maxEntries = 3))
    }
}
