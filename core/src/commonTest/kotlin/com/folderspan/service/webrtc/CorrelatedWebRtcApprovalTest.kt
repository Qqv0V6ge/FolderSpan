package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.controller.approvePendingInboundWebRtcApproval
import com.folderspan.service.webrtc.controller.rejectPendingInboundWebRtcApproval
import com.folderspan.service.webrtc.signaling.CorrelatedWebRtcApprovalStore
import com.folderspan.service.webrtc.signaling.WebRtcApprovalDirection
import com.folderspan.service.webrtc.signaling.WebRtcApprovalState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CorrelatedWebRtcApprovalTest {
    @Test
    fun unsolicitedWrongPeerSessionAndRequestAreRejected() {
        var now = 1_000L
        val store = CorrelatedWebRtcApprovalStore(nowMs = { now })
        val pending = store.createOutbound("session-a", "local", "remote")

        assertFalse(
            store.complete(
                "session-a",
                "local",
                "attacker",
                pending.requestId,
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Approved,
            ),
        )
        assertFalse(
            store.complete(
                "session-b",
                "local",
                "remote",
                pending.requestId,
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Approved,
            ),
        )
        assertFalse(
            store.complete(
                "session-a",
                "local",
                "remote",
                "wrong-request-id-0000000000",
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Approved,
            ),
        )
        assertTrue(
            store.complete(
                "session-a",
                "local",
                "remote",
                pending.requestId,
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Approved,
            ),
        )
        assertFalse(
            store.complete(
                "session-a",
                "local",
                "remote",
                pending.requestId,
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Approved,
            ),
        )
        assertEquals(WebRtcApprovalState.Approved, store.snapshot().single().state)
    }

    @Test
    fun expiredApprovalAndApprovalAfterRejectionAreRejected() {
        var now = 1_000L
        val expiring = CorrelatedWebRtcApprovalStore(nowMs = { now }, lifetimeMs = 10L)
        val expired = expiring.createOutbound("session", "local", "remote")
        now = 1_011L

        assertFalse(
            expiring.complete(
                "session",
                "local",
                "remote",
                expired.requestId,
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Approved,
            ),
        )
        assertEquals(WebRtcApprovalState.Expired, expiring.snapshot().single().state)

        now = 2_000L
        val rejected = expiring.createOutbound("new-session", "local", "remote")
        assertTrue(
            expiring.complete(
                "new-session",
                "local",
                "remote",
                rejected.requestId,
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Rejected,
            ),
        )
        assertFalse(
            expiring.complete(
                "new-session",
                "local",
                "remote",
                rejected.requestId,
                WebRtcApprovalDirection.Outbound,
                WebRtcApprovalState.Approved,
            ),
        )
    }

    @Test
    fun approvalFromDepartedSignalingSessionCannotReplayAfterReconnect() {
        val store = CorrelatedWebRtcApprovalStore(nowMs = { 1_000L })
        val departed = store.createOutbound("session-before-reconnect", "local", "remote")
        store.clear()
        store.createOutbound("session-after-reconnect", "local", "remote")

        assertFalse(
            store.complete(
                signalingSessionId = "session-after-reconnect",
                localPeerId = "local",
                remotePeerId = "remote",
                requestId = departed.requestId,
                direction = WebRtcApprovalDirection.Outbound,
                terminalState = WebRtcApprovalState.Approved,
            ),
        )
    }

    @Test
    fun staleRejectCannotCompleteCurrentInboundApproval() {
        val store = CorrelatedWebRtcApprovalStore(nowMs = { 1_000L })
        val currentRequestId = "current-request-id-000001"
        store.registerInbound(
            signalingSessionId = "session",
            localPeerId = "local",
            remotePeerId = "remote",
            requestId = currentRequestId,
        )

        assertNull(
            rejectPendingInboundWebRtcApproval(
                approvalStore = store,
                signalingSessionId = "session",
                localPeerId = "local",
                remotePeerId = "remote",
                expectedRequestId = "stale-request-id-000001",
            ),
        )
        assertEquals(
            currentRequestId,
            store.pendingInbound("session", "local", "remote")?.requestId,
        )
        assertEquals(
            currentRequestId,
            rejectPendingInboundWebRtcApproval(
                approvalStore = store,
                signalingSessionId = "session",
                localPeerId = "local",
                remotePeerId = "remote",
                expectedRequestId = currentRequestId,
            ),
        )
        assertNull(store.pendingInbound("session", "local", "remote"))
    }

    @Test
    fun staleApprovalCannotCompleteCurrentInboundApproval() {
        val store = CorrelatedWebRtcApprovalStore(nowMs = { 1_000L })
        val currentRequestId = "current-request-id-000002"
        store.registerInbound(
            signalingSessionId = "session",
            localPeerId = "local",
            remotePeerId = "remote",
            requestId = currentRequestId,
        )

        assertNull(
            approvePendingInboundWebRtcApproval(
                approvalStore = store,
                signalingSessionId = "session",
                localPeerId = "local",
                remotePeerId = "remote",
                expectedRequestId = "stale-request-id-000002",
            ),
        )
        assertEquals(
            currentRequestId,
            store.pendingInbound("session", "local", "remote")?.requestId,
        )
        assertEquals(
            currentRequestId,
            approvePendingInboundWebRtcApproval(
                approvalStore = store,
                signalingSessionId = "session",
                localPeerId = "local",
                remotePeerId = "remote",
                expectedRequestId = currentRequestId,
            ),
        )
        assertEquals(WebRtcApprovalState.Approved, store.snapshot().single().state)
    }
}
