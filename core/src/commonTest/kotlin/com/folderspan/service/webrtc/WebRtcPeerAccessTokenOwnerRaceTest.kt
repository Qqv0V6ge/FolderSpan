package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.controller.core.WebRtcPeerAccessTokenLease
import com.folderspan.service.webrtc.controller.core.WebRtcPeerAccessTokenOwner
import com.folderspan.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.service.webrtc.signaling.SignalingDevice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebRtcPeerAccessTokenOwnerRaceTest {
    @Test
    fun delayedOldOwnerCleanupAndRpcSuccessCannotAffectReplacementSession() = runTest {
        val controller = PeerAccessTokenRaceController(this)
        val remoteId = "remote"
        val oldOwner = controller.attachAuthorizedSession(remoteId, "remote-session-old")
        controller.prepareResponse(oldOwner)

        val oldRequest = async {
            controller.requestAccessToken(remoteId)
        }
        controller.awaitRequestStarted(oldOwner)

        val replacementOwner =
            controller.attachAuthorizedSession(remoteId, "remote-session-replacement")
        controller.prepareResponse(replacementOwner)
        val replacementRequest = async {
            controller.requestAccessToken(remoteId)
        }
        controller.awaitRequestStarted(replacementOwner)

        controller.failOwner(oldOwner)
        controller.completeResponse(replacementOwner, "replacement-token")
        assertEquals("replacement-token", replacementRequest.await().getOrThrow().token)

        controller.completeResponse(oldOwner, "stale-token")
        assertTrue(oldRequest.await().isFailure)
        assertEquals(
            mapOf(replacementOwner to "replacement-token"),
            controller.cachedTokens(),
        )
    }

    @Test
    fun delayedOldContextCleanupCannotCancelNewContextWaiter() = runTest {
        val controller = PeerAccessTokenRaceController(this)
        val remoteId = "remote"
        val oldOwner = controller.attachAuthorizedSession(remoteId, "remote-session")
        controller.prepareResponse(oldOwner)

        val oldRequest = async {
            controller.requestAccessToken(remoteId)
        }
        controller.awaitRequestStarted(oldOwner)

        val retiredContextEpoch = controller.rotateAccessTokenContext(remoteId)
        val newOwner = controller.currentOwner(remoteId)
        controller.prepareResponse(newOwner)
        val newRequest = async {
            controller.requestAccessToken(remoteId)
        }
        controller.awaitRequestStarted(newOwner)

        controller.failContext(retiredContextEpoch)
        controller.completeResponse(newOwner, "new-context-token")
        assertEquals("new-context-token", newRequest.await().getOrThrow().token)

        controller.completeResponse(oldOwner, "stale-context-token")
        assertTrue(oldRequest.await().isFailure)
        assertEquals(
            mapOf(newOwner to "new-context-token"),
            controller.cachedTokens(),
        )
    }
}

private class PeerAccessTokenRaceController(
    scope: CoroutineScope,
) : MultiPeerWebRtcControllerDeviceRpc(scope = scope) {
    private val responses =
        mutableMapOf<WebRtcPeerAccessTokenOwner, CompletableDeferred<Result<String>>>()
    private val started =
        mutableMapOf<WebRtcPeerAccessTokenOwner, CompletableDeferred<Unit>>()

    init {
        currentLocalDeviceId = "local"
        activeSignalingSessionId = "local-signaling-session"
    }

    fun attachAuthorizedSession(
        remoteId: String,
        remoteSignalingSessionId: String,
    ): WebRtcPeerAccessTokenOwner {
        val channel = OpenTestDataChannel()
        val session = PeerSession(SignalingDevice(id = remoteId)).also { candidate ->
            candidate.remoteSignalingSessionId = remoteSignalingSessionId
            candidate.status = WebRtcConnectionStatus.Connected
            candidate.controlChannel = channel
            check(
                candidate.registerActiveChannel(
                    expectedGeneration = candidate.generation,
                    channel = channel,
                )
            )
        }
        peerSessions[remoteId] = session
        check(bindPeerAuthorization(session))
        return session.peerAccessTokenOwner()
    }

    fun currentOwner(remoteId: String): WebRtcPeerAccessTokenOwner {
        return peerSessions.getValue(remoteId).peerAccessTokenOwner()
    }

    fun prepareResponse(owner: WebRtcPeerAccessTokenOwner) {
        responses[owner] = CompletableDeferred()
        started[owner] = CompletableDeferred()
    }

    suspend fun awaitRequestStarted(owner: WebRtcPeerAccessTokenOwner) {
        started.getValue(owner).await()
    }

    fun completeResponse(owner: WebRtcPeerAccessTokenOwner, token: String) {
        check(responses.getValue(owner).complete(Result.success(token)))
    }

    suspend fun requestAccessToken(
        remoteId: String,
    ): Result<WebRtcPeerAccessTokenLease> {
        return awaitPeerAccessToken(remoteId)
    }

    suspend fun failOwner(owner: WebRtcPeerAccessTokenOwner) {
        failPendingPeerAccessTokenRequests(
            reason = "old owner retired",
            owner = owner,
        )
    }

    suspend fun failContext(contextEpoch: Long) {
        failPendingPeerAccessTokenRequests(
            reason = "old context retired",
            contextEpoch = contextEpoch,
        )
    }

    fun rotateAccessTokenContext(remoteId: String): Long {
        val retiredContextEpoch = retirePeerAccessTokenContext("test context rotation")
        check(bindPeerAuthorization(peerSessions.getValue(remoteId)))
        return retiredContextEpoch
    }

    suspend fun cachedTokens(): Map<WebRtcPeerAccessTokenOwner, String> {
        return pendingPeerAccessTokenRequestMutex.withLock {
            peerDeviceAuthTokens.toMap()
        }
    }

    internal override suspend fun requestPeerAccessTokenOverDataChannel(
        session: PeerSession,
    ): Result<String> {
        val owner = session.peerAccessTokenOwner()
        started.getValue(owner).complete(Unit)
        return responses.getValue(owner).await()
    }
}

private class OpenTestDataChannel : WebRtcDataChannel {
    override val label: String = "control"
    override val state: WebRtcDataChannelState = WebRtcDataChannelState.Open
    override val bufferedAmount: Long = 0L
    override val onOpen: Flow<Unit> = emptyFlow()
    override val onClose: Flow<Unit> = emptyFlow()
    override val onMessage: Flow<ByteArray> = emptyFlow()

    override fun send(data: ByteArray): Boolean = true

    override fun close() = Unit
}
