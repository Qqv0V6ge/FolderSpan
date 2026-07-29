package com.folderspan.service.webrtc.signaling

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.secureRandomToken

enum class WebRtcApprovalDirection {
    Inbound,
    Outbound,
}

enum class WebRtcApprovalState {
    Pending,
    Approved,
    Rejected,
    Expired,
}

data class CorrelatedWebRtcApproval(
    val signalingSessionId: String,
    val localPeerId: String,
    val remotePeerId: String,
    val requestId: String,
    val direction: WebRtcApprovalDirection,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val state: WebRtcApprovalState,
)

class CorrelatedWebRtcApprovalStore(
    private val nowMs: () -> Long,
    private val lifetimeMs: Long = DEFAULT_LIFETIME_MS,
    private val maxRecords: Int = DEFAULT_MAX_RECORDS,
) {
    private val records = linkedMapOf<ApprovalKey, CorrelatedWebRtcApproval>()

    fun createOutbound(
        signalingSessionId: String,
        localPeerId: String,
        remotePeerId: String,
    ): CorrelatedWebRtcApproval {
        return create(
            signalingSessionId = signalingSessionId,
            localPeerId = localPeerId,
            remotePeerId = remotePeerId,
            requestId = secureRandomToken(16),
            direction = WebRtcApprovalDirection.Outbound,
        )
    }

    fun registerInbound(
        signalingSessionId: String,
        localPeerId: String,
        remotePeerId: String,
        requestId: String,
    ): CorrelatedWebRtcApproval {
        if (requestId.length < MIN_REQUEST_ID_CHARACTERS) {
            throw SecurityBoundaryException("INVALID_APPROVAL_REQUEST", "Approval request id is too short")
        }
        return create(
            signalingSessionId = signalingSessionId,
            localPeerId = localPeerId,
            remotePeerId = remotePeerId,
            requestId = requestId,
            direction = WebRtcApprovalDirection.Inbound,
        )
    }

    fun pendingInbound(
        signalingSessionId: String,
        localPeerId: String,
        remotePeerId: String,
    ): CorrelatedWebRtcApproval? {
        expireRecords()
        return records.values.lastOrNull { record ->
            record.signalingSessionId == signalingSessionId &&
                record.localPeerId == localPeerId &&
                record.remotePeerId == remotePeerId &&
                record.direction == WebRtcApprovalDirection.Inbound &&
                record.state == WebRtcApprovalState.Pending
        }
    }

    fun complete(
        signalingSessionId: String,
        localPeerId: String,
        remotePeerId: String,
        requestId: String,
        direction: WebRtcApprovalDirection,
        terminalState: WebRtcApprovalState,
    ): Boolean {
        require(terminalState == WebRtcApprovalState.Approved || terminalState == WebRtcApprovalState.Rejected)
        expireRecords()
        val key = ApprovalKey(signalingSessionId, localPeerId, remotePeerId, requestId, direction)
        val current = records[key] ?: return false
        if (current.state != WebRtcApprovalState.Pending || current.expiresAtMs <= nowMs()) return false
        records[key] = current.copy(state = terminalState)
        return true
    }

    fun removePeer(remotePeerId: String) {
        records.entries.removeAll { entry -> entry.value.remotePeerId == remotePeerId }
    }

    fun clear() {
        records.clear()
    }

    internal fun snapshot(): List<CorrelatedWebRtcApproval> {
        expireRecords()
        return records.values.toList()
    }

    private fun create(
        signalingSessionId: String,
        localPeerId: String,
        remotePeerId: String,
        requestId: String,
        direction: WebRtcApprovalDirection,
    ): CorrelatedWebRtcApproval {
        require(signalingSessionId.isNotBlank())
        require(localPeerId.isNotBlank())
        require(remotePeerId.isNotBlank())
        expireRecords()
        if (records.size >= maxRecords) {
            records.entries.removeAll { entry -> entry.value.state != WebRtcApprovalState.Pending }
        }
        if (records.size >= maxRecords) {
            throw SecurityBoundaryException("APPROVAL_LIMIT", "Pending WebRTC approval limit exceeded")
        }
        val key = ApprovalKey(signalingSessionId, localPeerId, remotePeerId, requestId, direction)
        if (records[key]?.state == WebRtcApprovalState.Pending) {
            throw SecurityBoundaryException("DUPLICATE_APPROVAL", "Approval request is already pending")
        }
        val now = nowMs()
        val record = CorrelatedWebRtcApproval(
            signalingSessionId = signalingSessionId,
            localPeerId = localPeerId,
            remotePeerId = remotePeerId,
            requestId = requestId,
            direction = direction,
            createdAtMs = now,
            expiresAtMs = now + lifetimeMs,
            state = WebRtcApprovalState.Pending,
        )
        records[key] = record
        return record
    }

    private fun expireRecords() {
        val now = nowMs()
        records.entries.forEach { entry ->
            if (entry.value.state == WebRtcApprovalState.Pending && entry.value.expiresAtMs <= now) {
                entry.setValue(entry.value.copy(state = WebRtcApprovalState.Expired))
            }
        }
    }

    private data class ApprovalKey(
        val signalingSessionId: String,
        val localPeerId: String,
        val remotePeerId: String,
        val requestId: String,
        val direction: WebRtcApprovalDirection,
    )

    companion object {
        private const val MIN_REQUEST_ID_CHARACTERS = 22
        private const val DEFAULT_LIFETIME_MS = 2 * 60_000L
        private const val DEFAULT_MAX_RECORDS = 64
    }
}
