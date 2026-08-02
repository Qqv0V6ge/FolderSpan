package com.folderspan.service.webrtc.controller.core

import com.folderspan.service.webrtc.WebRtcRoomConnectionProbeClient
import com.folderspan.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import com.folderspan.service.webrtc.models.WebRtcConfig
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcEnvelope
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcMethod
import com.folderspan.service.webrtc.models.WebRtcPeerConnection
import com.folderspan.service.webrtc.models.encodeWebRtcDeviceRpcEnvelope
import com.folderspan.service.webrtc.signaling.SignalingDevice
import com.folderspan.service.webrtc.signaling.SignalingMessage
import com.folderspan.service.webrtc.transfer.WebRtcTransportCapabilities
import com.folderspan.test.runSuspendTest
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import sun.misc.Unsafe

class WebRtcSignalingContextAndTransportOwnershipJvmTest {
    @Test
    fun staleSnapshotCannotEnsureBindConnectOrSendAfterHttpSessionRotation() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val signaling = ContextRecordingSignalingClient()
        val controller = SignalingContextOwnershipTestController(scope, signaling)
        try {
            val staleContext = controller.currentSignalingContext()

            controller.activateHttpSession(
                sessionId = HTTP_REPLACEMENT_SESSION_ID,
                expectedClient = signaling,
            )

            assertFalse(controller.isCurrent(staleContext))
            assertFalse(
                controller.ensureRemoteWithContext(
                    remoteId = "http-stale-ensure",
                    remoteSessionId = REMOTE_SESSION_ID,
                    context = staleContext,
                )
            )
            assertNull(controller.session("http-stale-ensure"))

            val staleBindCandidate = controller.installBareSession(
                remoteId = "http-stale-bind",
                remoteSessionId = REMOTE_SESSION_ID,
            )
            assertFalse(controller.bindWithContext(staleBindCandidate, staleContext))
            assertFalse(controller.isAuthorized(staleBindCandidate))

            val connectCandidate = controller.installBareSession(
                remoteId = "http-stale-connect",
                remoteSessionId = REMOTE_SESSION_ID,
            )
            assertTrue(controller.bindWithContext(connectCandidate, context = null))
            assertTrue(controller.isAuthorized(connectCandidate))

            controller.connectWithContext(connectCandidate, staleContext)

            assertFalse(connectCandidate.connectRequested)
            assertNull(connectCandidate.peerConnection)

            controller.sendWithContext(
                message = testSignal("http-stale-send"),
                context = staleContext,
            )
            assertTrue(signaling.sent.isEmpty())

            controller.sendWithContext(
                message = testSignal("http-current-send"),
                context = controller.currentSignalingContext(),
            )
            assertEquals(listOf("http-current-send"), signaling.sent.map { it.to?.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleSnapshotCannotTargetReplacementWssClient() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val retiredClient = ContextRecordingSignalingClient()
        val replacementClient = ContextRecordingSignalingClient()
        val controller = SignalingContextOwnershipTestController(scope, retiredClient)
        try {
            val staleContext = controller.currentSignalingContext()

            controller.replaceWssContext(
                sessionId = WSS_REPLACEMENT_SESSION_ID,
                client = replacementClient,
            )

            assertFalse(controller.isCurrent(staleContext))
            assertFalse(
                controller.ensureRemoteWithContext(
                    remoteId = "wss-stale-ensure",
                    remoteSessionId = REMOTE_SESSION_ID,
                    context = staleContext,
                )
            )

            val staleBindCandidate = controller.installBareSession(
                remoteId = "wss-stale-bind",
                remoteSessionId = REMOTE_SESSION_ID,
            )
            assertFalse(controller.bindWithContext(staleBindCandidate, staleContext))

            val connectCandidate = controller.installBareSession(
                remoteId = "wss-stale-connect",
                remoteSessionId = REMOTE_SESSION_ID,
            )
            assertTrue(controller.bindWithContext(connectCandidate, context = null))
            controller.connectWithContext(connectCandidate, staleContext)
            assertFalse(connectCandidate.connectRequested)

            controller.sendWithContext(
                message = testSignal("wss-stale-send"),
                context = staleContext,
            )

            assertTrue(retiredClient.sent.isEmpty())
            assertTrue(replacementClient.sent.isEmpty())

            controller.sendWithContext(
                message = testSignal("wss-current-send"),
                context = controller.currentSignalingContext(),
            )

            assertTrue(retiredClient.sent.isEmpty())
            assertEquals(
                listOf("wss-current-send"),
                replacementClient.sent.map { it.to?.id },
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun connectRequestEventBecomesStaleAfterSignalingContextRotation() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val initialClient = ContextRecordingSignalingClient()
        val replacementClient = ContextRecordingSignalingClient()
        val controller = SignalingContextOwnershipTestController(scope, initialClient)
        try {
            val oldContext = controller.currentSignalingContext()
            val eventDeferred = scope.async(start = CoroutineStart.UNDISPATCHED) {
                controller.connectRequests.first()
            }
            controller.receiveSignal(
                SignalingMessage(
                    type = "connect-request",
                    requestId = "context-event-request-000001",
                    roomId = ROOM_ID,
                    senderSessionId = REMOTE_SESSION_ID,
                    from = SignalingDevice(
                        id = "context-event-peer",
                        name = "context-event-peer",
                    ),
                    to = SignalingDevice(id = "local"),
                )
            )
            val event = withTimeout(5_000L) {
                eventDeferred.await()
            }

            assertEquals(oldContext.contextEpoch, event.owner.signalingContextEpoch)
            assertEquals(
                oldContext.localSignalingSessionId,
                event.owner.localSignalingSessionId,
            )
            assertEquals(REMOTE_SESSION_ID, event.owner.remoteSignalingSessionId)
            assertTrue(controller.isConnectRequestCurrent(event))

            controller.replaceWssContext(
                sessionId = WSS_REPLACEMENT_SESSION_ID,
                client = replacementClient,
            )

            assertFalse(
                controller.isConnectRequestCurrent(event),
                "旧 signaling context 的连接请求事件在上下文轮换后必须失效",
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleRemoteSessionOwnerCannotApproveReplacementThatReusesRequestId() =
        runSuspendTest {
            val scope = CoroutineScope(SupervisorJob())
            val controller = SignalingContextOwnershipTestController(
                scope = scope,
                initialClient = ContextRecordingSignalingClient(),
            )
            val remoteId = "approval-owner-reuse-peer"
            val requestId = "approval-owner-reuse-request-000001"
            try {
                val staleEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = remoteId,
                    remoteSessionId = REMOTE_SESSION_ID,
                    requestId = requestId,
                )
                val replacementEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = remoteId,
                    remoteSessionId = REMOTE_REPLACEMENT_SESSION_ID,
                    requestId = requestId,
                )

                assertFalse(controller.isConnectRequestCurrent(staleEvent))
                assertTrue(controller.isConnectRequestCurrent(replacementEvent))
                assertFalse(
                    controller.approveConnectRequestForEvent(
                        event = staleEvent,
                        authToken = "stale-owner-must-not-authorize-replacement",
                    ),
                    "会话 A 的旧审批 owner 不得批准复用 requestId 的会话 B",
                )

                val replacement = assertNotNull(controller.session(remoteId))
                assertEquals(
                    REMOTE_REPLACEMENT_SESSION_ID,
                    replacement.remoteSignalingSessionId,
                )
                assertFalse(controller.isAuthorized(replacement))
                assertTrue(
                    controller.isConnectRequestCurrent(replacementEvent),
                    "旧 owner 的批准失败后必须保留会话 B 的 pending approval",
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun staleRemoteSessionOwnerCannotRejectReplacementThatReusesRequestId() =
        runSuspendTest {
            val scope = CoroutineScope(SupervisorJob())
            val controller = SignalingContextOwnershipTestController(
                scope = scope,
                initialClient = ContextRecordingSignalingClient(),
            )
            val remoteId = "rejection-owner-reuse-peer"
            val requestId = "rejection-owner-reuse-request-000001"
            try {
                val staleEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = remoteId,
                    remoteSessionId = REMOTE_SESSION_ID,
                    requestId = requestId,
                )
                val replacementEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = remoteId,
                    remoteSessionId = REMOTE_REPLACEMENT_SESSION_ID,
                    requestId = requestId,
                )

                assertFalse(controller.isConnectRequestCurrent(staleEvent))
                assertTrue(controller.isConnectRequestCurrent(replacementEvent))
                assertFalse(
                    controller.rejectConnectRequestForEvent(staleEvent),
                    "会话 A 的旧拒绝 owner 不得拒绝复用 requestId 的会话 B",
                )

                val replacement = assertNotNull(controller.session(remoteId))
                assertEquals(
                    REMOTE_REPLACEMENT_SESSION_ID,
                    replacement.remoteSignalingSessionId,
                )
                assertFalse(controller.isAuthorized(replacement))
                assertTrue(
                    controller.isConnectRequestCurrent(replacementEvent),
                    "旧 owner 的拒绝失败后必须保留会话 B 的 pending approval",
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun staleConnectRequestCannotOverwriteOrClearReplacementPendingApproval() =
        runSuspendTest {
            val scope = CoroutineScope(SupervisorJob())
            val controller = SignalingContextOwnershipTestController(
                scope = scope,
                initialClient = ContextRecordingSignalingClient(),
            )
            val remoteId = "concurrent-request-registration-peer"
            val staleRequestId = "concurrent-stale-request-000001"
            val replacementRequestId = "concurrent-current-request-000002"
            val staleEnsurePublished = CountDownLatch(1)
            val releaseStaleEnsure = CountDownLatch(1)
            val collectorFailure = AtomicReference<Throwable?>(null)
            val staleRequestFailure = AtomicReference<Throwable?>(null)
            var injectedStaleSession = false
            val blockingCollector = scope.launch(
                context = Dispatchers.Unconfined,
                start = CoroutineStart.UNDISPATCHED,
            ) {
                runCatching {
                    controller.peerSessionStates.first { states ->
                        if (states.none { state -> state.peer.id == remoteId }) {
                            false
                        } else if (!injectedStaleSession) {
                            controller.installBareSession(
                                remoteId = remoteId,
                                remoteSessionId = REMOTE_SESSION_ID,
                            ).status = WebRtcConnectionStatus.Connecting
                            injectedStaleSession = true
                            false
                        } else if (
                            states.any { state ->
                                state.peer.id == remoteId &&
                                    state.status == WebRtcConnectionStatus.Connecting
                            } &&
                            controller.session(remoteId)?.remoteSignalingSessionId ==
                            REMOTE_SESSION_ID
                        ) {
                            staleEnsurePublished.countDown()
                            check(releaseStaleEnsure.await(10, TimeUnit.SECONDS)) {
                                "测试未释放旧 connect-request ensure"
                            }
                            true
                        } else {
                            false
                        }
                    }
                }.onFailure(collectorFailure::set)
            }
            val staleRequestThread = thread(
                start = true,
                name = "stale-connect-request-registration",
            ) {
                runCatching {
                    controller.receiveSignal(
                        SignalingMessage(
                            type = "connect-request",
                            requestId = staleRequestId,
                            roomId = ROOM_ID,
                            senderSessionId = REMOTE_SESSION_ID,
                            from = SignalingDevice(id = remoteId, name = remoteId),
                            to = SignalingDevice(id = "local"),
                        )
                    )
                }.onFailure(staleRequestFailure::set)
            }
            try {
                assertTrue(
                    staleEnsurePublished.await(5, TimeUnit.SECONDS),
                    "旧请求未在 session 已安装、approval 未注册的窗口停住",
                )

                val replacementEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = remoteId,
                    remoteSessionId = REMOTE_REPLACEMENT_SESSION_ID,
                    requestId = replacementRequestId,
                )
                val replacementSession = assertNotNull(controller.session(remoteId))
                assertEquals(
                    REMOTE_REPLACEMENT_SESSION_ID,
                    replacementSession.remoteSignalingSessionId,
                )
                assertTrue(controller.isConnectRequestCurrent(replacementEvent))

                releaseStaleEnsure.countDown()
                staleRequestThread.join(5_000L)
                assertFalse(staleRequestThread.isAlive, "旧 connect-request 线程未结束")
                withTimeout(5_000L) {
                    blockingCollector.join()
                }
                collectorFailure.get()?.let {
                    throw AssertionError("阻塞 peer state collector 执行失败", it)
                }
                staleRequestFailure.get()?.let {
                    throw AssertionError("旧 connect-request 执行失败", it)
                }

                assertSame(replacementSession, controller.session(remoteId))
                assertFalse(controller.isAuthorized(replacementSession))
                assertTrue(
                    controller.isConnectRequestCurrent(replacementEvent),
                    "旧请求恢复后不得覆盖或清除 replacement pending approval",
                )
            } finally {
                releaseStaleEnsure.countDown()
                staleRequestThread.join(5_000L)
                scope.cancel()
            }
        }

    @Test
    fun staleGenerationOrSourceChannelCannotReplaceCurrentTransportCapabilities() =
        runSuspendTest {
            val scope = CoroutineScope(SupervisorJob())
            val controller = SignalingContextOwnershipTestController(
                scope = scope,
                initialClient = ContextRecordingSignalingClient(),
            )
            try {
                val oldChannel = ContextTestDataChannel(label = "control-old")
                val currentChannel = ContextTestDataChannel(label = "control-current")
                val session = controller.installAuthorizedTransportSession(
                    remoteId = "transport-owner",
                    remoteSessionId = REMOTE_SESSION_ID,
                    generation = 7,
                    channel = oldChannel,
                )

                controller.deliverTransportCapabilities(
                    session = session,
                    generation = 7,
                    channel = oldChannel,
                    capabilities = transportCapabilities("generation-7"),
                )
                assertEquals(
                    "generation-7",
                    controller.remoteTransportProfile(session),
                )

                controller.replacePrimaryChannel(
                    session = session,
                    generation = 8,
                    channel = currentChannel,
                )
                controller.deliverTransportCapabilities(
                    session = session,
                    generation = 8,
                    channel = currentChannel,
                    capabilities = transportCapabilities("generation-8-current"),
                )
                assertEquals(
                    "generation-8-current",
                    controller.remoteTransportProfile(session),
                )

                controller.deliverTransportCapabilities(
                    session = session,
                    generation = 7,
                    channel = oldChannel,
                    capabilities = transportCapabilities("stale-generation"),
                )
                controller.deliverTransportCapabilities(
                    session = session,
                    generation = 8,
                    channel = oldChannel,
                    capabilities = transportCapabilities("stale-channel"),
                )

                assertEquals(
                    "generation-8-current",
                    controller.remoteTransportProfile(session),
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun queuedDeviceRpcFramesCannotCrossPeerAuthorizationOwnerRotation() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = SignalingContextOwnershipTestController(
            scope = scope,
            initialClient = ContextRecordingSignalingClient(),
        )
        val channel = GatedInboundDataChannel(label = "control")
        try {
            val session = controller.installAuthorizedDetachedSession(
                remoteId = "queued-owner-rotation",
                remoteSessionId = REMOTE_SESSION_ID,
            )
            val retiredOwner = session.peerAccessTokenOwner()
            controller.attachInboundControlChannel(session, channel)
            channel.openSilently()

            channel.enqueue(
                controller.deviceRpcFrame(
                    WebRtcDeviceRpcEnvelope(
                        requestId = "queued-access-token-request-0001",
                        method = WebRtcDeviceRpcMethod.AccessToken,
                        isResponse = false,
                    )
                )
            )
            channel.enqueue(
                controller.deviceRpcFrame(
                    WebRtcDeviceRpcEnvelope(
                        requestId = "queued-root-path-request-000001",
                        method = WebRtcDeviceRpcMethod.RootPaths,
                        isResponse = false,
                        authToken = "new-owner-access-token",
                    )
                )
            )
            channel.awaitDequeued()

            val currentOwner = controller.rotateAuthorizationOwner(session)
            assertFalse(retiredOwner == currentOwner)
            assertTrue(
                controller.issueAccessTokenForOwner(
                    session = session,
                    owner = currentOwner,
                    token = "new-owner-access-token",
                )
            )

            channel.releaseOne()
            channel.awaitProcessed()
            channel.awaitDequeued()
            channel.releaseOne()
            channel.awaitProcessed()

            assertTrue(
                channel.sentFrames.isEmpty(),
                "旧 owner 队列中的 AccessToken/Request 不应在新授权纪元产生响应",
            )
            assertEquals(
                "new-owner-access-token",
                controller.consumeAccessTokenDelivery(currentOwner),
                "旧 AccessToken 请求不得消费新 owner 的一次性交付",
            )
        } finally {
            channel.releaseAll()
            scope.cancel()
        }
    }

    @Test
    fun repeatedApprovalReplacesConnectedTransportAndOldQueueCannotConsumeNewDelivery() =
        runSuspendTest {
            val scope = CoroutineScope(SupervisorJob())
            val controller = SignalingContextOwnershipTestController(
                scope = scope,
                initialClient = ContextRecordingSignalingClient(),
            )
            val oldChannel = GatedInboundDataChannel(label = "control")
            val oldPeerConnection = uninitializedPeerConnection()
            var session: MultiPeerWebRtcControllerCore.PeerSession? = null
            try {
                session = controller.installAuthorizedConnectedTransport(
                    remoteId = "repeat-approval-peer",
                    remoteSessionId = REMOTE_SESSION_ID,
                    peerConnection = oldPeerConnection,
                    channel = oldChannel,
                )
                val oldGeneration = session.generation
                val oldOwner = session.peerAccessTokenOwner()
                assertTrue(
                    controller.issueAccessTokenForOwner(
                        session = session,
                        owner = oldOwner,
                        token = "old-approval-access-token",
                    )
                )

                oldChannel.enqueue(
                    controller.deviceRpcFrame(
                        WebRtcDeviceRpcEnvelope(
                            requestId = "queued-repeat-access-token-0001",
                            method = WebRtcDeviceRpcMethod.AccessToken,
                            isResponse = false,
                        )
                    )
                )
                oldChannel.awaitDequeued()

                val requestId = "repeat-approval-request-000001"
                val requestEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = session.remoteId,
                    remoteSessionId = REMOTE_SESSION_ID,
                    requestId = requestId,
                )

                assertTrue(
                    controller.approveConnectRequest(
                        owner = requestEvent.owner,
                        authToken = "new-approval-access-token",
                    )
                )

                val replacementPeerConnection = assertNotNull(session.peerConnection)
                val replacementOwner = session.peerAccessTokenOwner()
                assertNotSame(oldPeerConnection, replacementPeerConnection)
                assertTrue(session.generation > oldGeneration)
                assertFalse(oldOwner == replacementOwner)
                assertEquals(WebRtcDataChannelState.Closed, oldChannel.state)
                assertNull(session.primaryChannel())

                oldChannel.releaseOne()
                oldChannel.awaitProcessed()

                assertTrue(
                    oldChannel.sentFrames.isEmpty(),
                    "旧 channel 排队的 AccessToken 不得在重复批准后产生响应",
                )
                assertEquals(
                    "new-approval-access-token",
                    controller.consumeAccessTokenDelivery(replacementOwner),
                    "旧 channel 排队请求不得消费重复批准签发的新 delivery",
                )
            } finally {
                oldChannel.releaseAll()
                session?.let(controller::retireSessionTransport)
                scope.cancel()
            }
        }

    @Test
    fun repeatedApprovalFailsClosedDuringSuspendedReceiveCleanupAndRetrySucceeds() =
        runSuspendTest {
            val scope = CoroutineScope(SupervisorJob())
            val signaling = ContextRecordingSignalingClient()
            val controller = SignalingContextOwnershipTestController(
                scope = scope,
                initialClient = signaling,
            )
            val oldChannel = GatedInboundDataChannel(label = "control-old")
            val oldPeerConnection = uninitializedPeerConnection()
            val cleanupEntered = CountDownLatch(1)
            val releaseCleanup = CountDownLatch(1)
            val retirementFailure = AtomicReference<Throwable?>(null)
            var retirementThread: Thread? = null
            var sessionForCleanup: MultiPeerWebRtcControllerCore.PeerSession? = null
            try {
                val session = controller.installAuthorizedConnectedTransport(
                    remoteId = "repeat-approval-cleanup-peer",
                    remoteSessionId = REMOTE_SESSION_ID,
                    peerConnection = oldPeerConnection,
                    channel = oldChannel,
                )
                sessionForCleanup = session
                controller.installPendingReceiveCleanup(
                    session = session,
                    transferId = "stale-receive-cleanup-transfer",
                    writer = SuspendedReceiveCleanupWriter(
                        cleanupEntered = cleanupEntered,
                        releaseCleanup = releaseCleanup,
                    ),
                )
                val initialGeneration = session.generation

                val activeRetirementThread = thread(
                    start = true,
                    name = "stale-receive-cleanup-retirement",
                ) {
                    runCatching {
                        controller.retireSessionTransport(session)
                    }.onFailure(retirementFailure::set)
                }
                retirementThread = activeRetirementThread
                assertTrue(
                    cleanupEntered.await(5, TimeUnit.SECONDS),
                    "旧 receive state cleanup 未进入受控挂起点",
                )
                assertEquals(initialGeneration + 1, session.generation)
                assertTrue(session.receiveStateGeneration < session.generation)

                val blockedRequestId = "repeat-cleanup-blocked-000001"
                val blockedRequestEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = session.remoteId,
                    remoteSessionId = REMOTE_SESSION_ID,
                    requestId = blockedRequestId,
                )
                assertFalse(
                    controller.approveConnectRequest(
                        owner = blockedRequestEvent.owner,
                        authToken = "blocked-cleanup-access-token",
                    )
                )
                assertTrue(session.generation >= initialGeneration + 2)
                assertNull(session.peerConnection)
                assertNull(session.controlChannel)
                assertFalse(controller.isAuthorized(session))
                assertTrue(
                    session.receiveStateGeneration < session.generation,
                    "阻塞期间必须保持 receive gate 关闭",
                )
                assertEquals(
                    "旧接收状态仍在清理，请重试连接",
                    controller.lastErrorText(),
                )
                assertTrue(
                    signaling.sent.none { message ->
                        message.type == "connect-approved" || message.type == "offer"
                    },
                    "旧 receive cleanup 挂起时不得发送批准或 offer",
                )

                releaseCleanup.countDown()
                activeRetirementThread.join(5_000L)
                assertFalse(activeRetirementThread.isAlive, "旧 receive cleanup 线程未结束")
                retirementFailure.get()?.let {
                    throw AssertionError("旧 receive cleanup 线程执行失败", it)
                }
                assertEquals(session.generation, session.receiveStateGeneration)

                val retryRequestId = "repeat-cleanup-retry-000002"
                val retryRequestEvent = controller.receiveConnectRequestAndAwaitEvent(
                    scope = scope,
                    remoteId = session.remoteId,
                    remoteSessionId = REMOTE_SESSION_ID,
                    requestId = retryRequestId,
                )
                assertTrue(
                    controller.approveConnectRequest(
                        owner = retryRequestEvent.owner,
                        authToken = "fresh-cleanup-access-token",
                    ),
                    "旧 cleanup 完成后，新的关联 request/approval 应建立 fresh PC",
                )
                val freshPeerConnection = assertNotNull(session.peerConnection)
                assertNotSame(oldPeerConnection, freshPeerConnection)
                assertTrue(controller.isAuthorized(session))
                assertEquals(session.generation, session.receiveStateGeneration)
            } finally {
                releaseCleanup.countDown()
                retirementThread?.join(5_000L)
                sessionForCleanup?.let(controller::retireSessionTransport)
                scope.cancel()
            }
        }

    @Test
    fun staleRequestPeerConnectionCannotInsertOrReuseSessionAfterContextRotation() {
        listOf(false, true).forEach { installReplacement ->
            val scope = CoroutineScope(SupervisorJob())
            val initialClient = ContextRecordingSignalingClient()
            val replacementClient = ContextRecordingSignalingClient()
            val controller = SignalingContextOwnershipTestController(scope, initialClient)
            val remoteId = if (installReplacement) {
                "request-race-reuse"
            } else {
                "request-race-insert"
            }
            val peers = BlockingSecondTraversalPeerList(
                SignalingDevice(
                    id = remoteId,
                    name = "stale-context-discovery",
                )
            )
            val failure = AtomicReference<Throwable?>(null)
            controller.setAvailablePeers(peers)
            val requester = thread(
                start = true,
                name = "stale-request-peer-connection-$remoteId",
            ) {
                runCatching {
                    controller.requestPeerConnection(remoteId)
                }.onFailure(failure::set)
            }
            try {
                assertTrue(
                    peers.awaitSecondTraversal(),
                    "未进入快照捕获后的 session discovery 竞态窗口",
                )
                controller.replaceWssContext(
                    sessionId = "replacement-context-session-$remoteId",
                    client = replacementClient,
                )
                val replacement = if (installReplacement) {
                    controller.installReplacementSession(
                        remoteId = remoteId,
                        remoteSessionId = "replacement-remote-session-000001",
                    )
                } else {
                    null
                }

                peers.releaseSecondTraversal()
                requester.join(5_000L)

                assertFalse(requester.isAlive, "requestPeerConnection 竞态线程未结束")
                failure.get()?.let { throw AssertionError("requestPeerConnection 执行失败", it) }
                if (replacement == null) {
                    assertNull(
                        controller.session(remoteId),
                        "旧快照请求不得向新上下文的 peerSessions 插入会话",
                    )
                } else {
                    assertSame(replacement, controller.session(remoteId))
                    assertTrue(
                        replacement.manualDisconnect,
                        "旧快照请求不得复用并改写新上下文的 replacement session",
                    )
                    assertEquals("replacement-session", replacement.peer.name)
                }
                assertTrue(initialClient.sent.isEmpty())
                assertTrue(replacementClient.sent.isEmpty())
            } finally {
                peers.releaseSecondTraversal()
                requester.join(5_000L)
                scope.cancel()
            }
        }
    }

    private fun testSignal(remoteId: String): SignalingMessage {
        return SignalingMessage(
            type = "connect-request",
            roomId = ROOM_ID,
            requestId = "request-$remoteId-000001",
            from = SignalingDevice(id = "local"),
            to = SignalingDevice(id = remoteId),
        )
    }

    private fun transportCapabilities(profile: String): WebRtcTransportCapabilities {
        return WebRtcTransportCapabilities(
            platformType = "JVM",
            profileLabel = profile,
            maxStreams = 2,
            maxChunkPayloadBytes = 64 * 1024,
            maxStreamQueueCapacity = 8,
            maxBufferedAmountLimit = 512L * 1024L,
            maxTotalBufferedAmountLimit = 1024L * 1024L,
            bufferedAmountDelayMs = 2L,
            maxFrameBytes = 128 * 1024,
        )
    }

    private companion object {
        const val ROOM_ID = "context-ownership-room"
        const val INITIAL_SESSION_ID = "local-signaling-session-initial-0001"
        const val HTTP_REPLACEMENT_SESSION_ID = "local-http-session-replacement-0001"
        const val WSS_REPLACEMENT_SESSION_ID = "local-wss-session-replacement-00001"
        const val REMOTE_SESSION_ID = "remote-signaling-session-owner-000001"
        const val REMOTE_REPLACEMENT_SESSION_ID =
            "remote-signaling-session-owner-replacement-000002"
    }
}

private class SignalingContextOwnershipTestController(
    scope: CoroutineScope,
    initialClient: WebRtcRoomConnectionProbeClient,
) : MultiPeerWebRtcControllerDeviceRpc(scope = scope) {
    init {
        currentConfig = WebRtcConfig(
            wssUrl = "wss://signal.example.test",
            roomId = "context-ownership-room",
            iceServers = emptyList(),
            unreliableMode = false,
        )
        currentLocalDeviceId = "local"
        activeSignalingSessionId = "local-signaling-session-initial-0001"
        signalingClient = initialClient
    }

    fun currentSignalingContext(): WebRtcSignalingContextSnapshot {
        return checkNotNull(captureSignalingContext())
    }

    fun isCurrent(context: WebRtcSignalingContextSnapshot): Boolean {
        return isSignalingContextCurrent(context)
    }

    fun activateHttpSession(
        sessionId: String,
        expectedClient: WebRtcRoomConnectionProbeClient,
    ) {
        controllerMethod(
            name = "activateHttpSignalingSession",
            parameterCount = 2,
        ).invoke(this, sessionId, expectedClient)
    }

    fun replaceWssContext(
        sessionId: String,
        client: WebRtcRoomConnectionProbeClient,
    ) {
        withDataPlaneAuthorizationOperation {
            retirePeerAccessTokenContext("WSS 测试上下文已替换")
            activeSignalingSessionId = sessionId
            signalingClient = client
        }
    }

    fun ensureRemoteWithContext(
        remoteId: String,
        remoteSessionId: String,
        context: WebRtcSignalingContextSnapshot,
    ): Boolean {
        return controllerMethod(
            name = "ensureSessionForRemoteSignalingIdentity",
            parameterCount = 3,
        ).invoke(
            this,
            SignalingDevice(id = remoteId, name = remoteId),
            remoteSessionId,
            context,
        ) != null
    }

    fun installBareSession(
        remoteId: String,
        remoteSessionId: String,
    ): PeerSession {
        return withDataPlaneAuthorizationOperation {
            PeerSession(SignalingDevice(id = remoteId, name = remoteId)).also { session ->
                session.remoteSignalingSessionId = remoteSessionId
                peerSessions[remoteId] = session
            }
        }
    }

    fun bindWithContext(
        session: PeerSession,
        context: WebRtcSignalingContextSnapshot?,
    ): Boolean {
        return bindPeerAuthorization(
            session = session,
            expectedSignalingContext = context,
        )
    }

    fun isAuthorized(session: PeerSession): Boolean = isPeerSessionAuthorized(session)

    fun session(remoteId: String): PeerSession? {
        return withDataPlaneAuthorizationOperation {
            peerSessions[remoteId]
        }
    }

    fun connectWithContext(
        session: PeerSession,
        context: WebRtcSignalingContextSnapshot,
    ) {
        connectPeerInternal(
            session = session,
            expectedSignalingContext = context,
        )
    }

    suspend fun sendWithContext(
        message: SignalingMessage,
        context: WebRtcSignalingContextSnapshot,
    ) {
        sendSignaling(
            message = message,
            expectedSignalingContext = context,
        )
    }

    fun installAuthorizedTransportSession(
        remoteId: String,
        remoteSessionId: String,
        generation: Int,
        channel: WebRtcDataChannel,
    ): PeerSession {
        val session = installBareSession(
            remoteId = remoteId,
            remoteSessionId = remoteSessionId,
        )
        session.withConnectionLifecycleOperation {
            session.generation = generation
            session.receiveStateGeneration = generation
            session.controlChannel = channel
            session.activeChannels.add(channel)
            session.activeChannelGenerations[channel] = generation
            session.status = WebRtcConnectionStatus.Connected
        }
        check(bindPeerAuthorization(session))
        return session
    }

    fun installAuthorizedDetachedSession(
        remoteId: String,
        remoteSessionId: String,
    ): PeerSession {
        val session = installBareSession(
            remoteId = remoteId,
            remoteSessionId = remoteSessionId,
        )
        check(bindPeerAuthorization(session))
        return session
    }

    fun installAuthorizedConnectedTransport(
        remoteId: String,
        remoteSessionId: String,
        peerConnection: WebRtcPeerConnection,
        channel: GatedInboundDataChannel,
    ): PeerSession {
        val session = installAuthorizedDetachedSession(
            remoteId = remoteId,
            remoteSessionId = remoteSessionId,
        )
        val generation = session.generation
        check(
            session.installPeerConnection(
                expectedGeneration = generation,
                connection = peerConnection,
            )
        )
        attachInboundControlChannel(session, channel)
        channel.openSilently()
        session.status = WebRtcConnectionStatus.Connected
        session.connectRequested = true
        return session
    }

    fun attachInboundControlChannel(
        session: PeerSession,
        channel: WebRtcDataChannel,
    ) {
        attachDataChannel(
            session = session,
            channel = channel,
            generation = session.generation,
            origin = ChannelOrigin.Remote,
        )
    }

    fun deviceRpcFrame(envelope: WebRtcDeviceRpcEnvelope): ByteArray {
        return wrapFrame(
            frameDeviceRpc,
            encodeWebRtcDeviceRpcEnvelope(envelope),
        )
    }

    fun rotateAuthorizationOwner(session: PeerSession): WebRtcPeerAccessTokenOwner {
        check(bindPeerAuthorization(session))
        return session.peerAccessTokenOwner()
    }

    fun issueAccessTokenForOwner(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        token: String,
    ): Boolean {
        return issuePeerAccessTokenForOwner(
            session = session,
            owner = owner,
            token = token,
        )
    }

    fun consumeAccessTokenDelivery(owner: WebRtcPeerAccessTokenOwner): String? {
        return peerAccessTokenDeliveries.consume(owner)
    }

    fun lastErrorText(): String? = _lastError.value

    fun isConnectRequestCurrent(event: WebRtcConnectRequestEvent): Boolean {
        return isConnectRequestEventCurrent(event)
    }

    suspend fun receiveConnectRequestAndAwaitEvent(
        scope: CoroutineScope,
        remoteId: String,
        remoteSessionId: String,
        requestId: String,
    ): WebRtcConnectRequestEvent {
        val eventDeferred = scope.async(start = CoroutineStart.UNDISPATCHED) {
            connectRequests.first()
        }
        receiveSignal(
            SignalingMessage(
                type = "connect-request",
                requestId = requestId,
                roomId = "context-ownership-room",
                senderSessionId = remoteSessionId,
                from = SignalingDevice(
                    id = remoteId,
                    name = remoteId,
                ),
                to = SignalingDevice(id = "local"),
            )
        )
        return withTimeout(5_000L) {
            eventDeferred.await()
        }
    }

    fun approveConnectRequestForEvent(
        event: WebRtcConnectRequestEvent,
        authToken: String,
    ): Boolean {
        return approveConnectRequest(
            owner = event.owner,
            authToken = authToken,
        )
    }

    fun rejectConnectRequestForEvent(event: WebRtcConnectRequestEvent): Boolean {
        return rejectConnectRequest(
            owner = event.owner,
        ).wasRejected
    }

    suspend fun installPendingReceiveCleanup(
        session: PeerSession,
        transferId: String,
        writer: IncomingFileChunkWriter,
    ) {
        val target = prepareIncomingFileTarget(
            finalPath = "/virtual/$transferId.bin",
            totalBytes = 1L,
            transferId = transferId,
            writer = writer,
        )
        session.receiveMutex.withLock {
            session.pendingIncomingFileTargets[transferId] = target
        }
    }

    fun receiveSignal(message: SignalingMessage) {
        handleSignal(message)
    }

    fun retireSessionTransport(session: PeerSession) {
        closeSessionPeerConnection(session)
    }

    fun setAvailablePeers(peers: List<SignalingDevice>) {
        _availablePeers.value = peers
    }

    fun installReplacementSession(
        remoteId: String,
        remoteSessionId: String,
    ): PeerSession {
        return withDataPlaneAuthorizationOperation {
            PeerSession(
                SignalingDevice(
                    id = remoteId,
                    name = "replacement-session",
                )
            ).also { session ->
                session.remoteSignalingSessionId = remoteSessionId
                session.manualDisconnect = true
                peerSessions[remoteId] = session
            }
        }
    }

    fun replacePrimaryChannel(
        session: PeerSession,
        generation: Int,
        channel: WebRtcDataChannel,
    ) {
        session.withConnectionLifecycleOperation {
            session.generation = generation
            session.receiveStateGeneration = generation
            session.controlChannel = channel
            session.activeChannels.add(channel)
            session.activeChannelGenerations[channel] = generation
        }
    }

    suspend fun deliverTransportCapabilities(
        session: PeerSession,
        generation: Int,
        channel: WebRtcDataChannel,
        capabilities: WebRtcTransportCapabilities,
    ) {
        handleIncomingData(
            session = session,
            payload = wrapFrame(
                frameTransport,
                json.encodeToString(
                    WebRtcTransportCapabilities.serializer(),
                    capabilities,
                ).encodeToByteArray(),
            ),
            generation = generation,
            role = ChannelRole.Control,
            label = channel.label,
            streamInfo = null,
            sourceChannel = channel,
            ingressPeerAccessTokenOwner = session.peerAccessTokenOwner(),
        )
    }

    fun remoteTransportProfile(session: PeerSession): String? {
        return session.remoteTransportCapabilities?.profileLabel
    }

    private fun controllerMethod(
        name: String,
        parameterCount: Int,
    ): Method {
        var currentType: Class<*>? = javaClass
        while (currentType != null) {
            val method = currentType.declaredMethods.firstOrNull { candidate ->
                candidate.name == name && candidate.parameterCount == parameterCount
            }
            if (method != null) {
                method.isAccessible = true
                return method
            }
            currentType = currentType.superclass
        }
        error("Controller method not found: $name/$parameterCount")
    }
}

private class ContextRecordingSignalingClient : WebRtcRoomConnectionProbeClient {
    private val opened = MutableSharedFlow<Unit>()
    private val closed = MutableSharedFlow<Unit>()
    private val failures = MutableSharedFlow<Throwable>()
    private val inbound = MutableSharedFlow<SignalingMessage>()

    val sent = mutableListOf<SignalingMessage>()

    override val messages: Flow<SignalingMessage> = inbound
    override val openedEvents: Flow<Unit> = opened
    override val closedEvents: Flow<Unit> = closed
    override val failureEvents: Flow<Throwable> = failures

    override fun connect(scope: CoroutineScope) = Unit

    override suspend fun send(message: SignalingMessage) {
        sent += message
    }

    override suspend fun close() = Unit
}

private class ContextTestDataChannel(
    override val label: String,
) : WebRtcDataChannel {
    private val opened = MutableSharedFlow<Unit>()
    private val closed = MutableSharedFlow<Unit>()
    private val messages = MutableSharedFlow<ByteArray>()

    override var state: WebRtcDataChannelState = WebRtcDataChannelState.Open
    override val bufferedAmount: Long = 0L
    override val onOpen: Flow<Unit> = opened
    override val onClose: Flow<Unit> = closed
    override val onMessage: Flow<ByteArray> = messages

    override fun send(data: ByteArray): Boolean {
        return state == WebRtcDataChannelState.Open
    }

    override fun close() {
        state = WebRtcDataChannelState.Closed
        closed.tryEmit(Unit)
    }
}

private class GatedInboundDataChannel(
    override val label: String,
) : WebRtcDataChannel {
    private val opened = MutableSharedFlow<Unit>()
    private val closed = MutableSharedFlow<Unit>()
    private val inbound = Channel<ByteArray>(Channel.UNLIMITED)
    private val dequeued = Channel<Unit>(Channel.UNLIMITED)
    private val releases = Channel<Unit>(Channel.UNLIMITED)
    private val processed = Channel<Unit>(Channel.UNLIMITED)

    val sentFrames = mutableListOf<ByteArray>()

    override var state: WebRtcDataChannelState = WebRtcDataChannelState.Connecting
    override val bufferedAmount: Long = 0L
    override val onOpen: Flow<Unit> = opened
    override val onClose: Flow<Unit> = closed
    override val onMessage: Flow<ByteArray> = flow {
        for (data in inbound) {
            dequeued.send(Unit)
            releases.receive()
            emit(data)
            processed.send(Unit)
        }
    }

    fun openSilently() {
        state = WebRtcDataChannelState.Open
    }

    suspend fun enqueue(data: ByteArray) {
        inbound.send(data.copyOf())
    }

    suspend fun awaitDequeued() {
        dequeued.receive()
    }

    suspend fun releaseOne() {
        releases.send(Unit)
    }

    suspend fun awaitProcessed() {
        processed.receive()
    }

    fun releaseAll() {
        repeat(4) {
            releases.trySend(Unit)
        }
    }

    override fun send(data: ByteArray): Boolean {
        if (state != WebRtcDataChannelState.Open) return false
        sentFrames += data.copyOf()
        return true
    }

    override fun close() {
        state = WebRtcDataChannelState.Closed
        closed.tryEmit(Unit)
    }
}

private class BlockingSecondTraversalPeerList(
    private val peer: SignalingDevice,
) : AbstractList<SignalingDevice>() {
    private val traversalCount = AtomicInteger(0)
    private val secondTraversalEntered = CountDownLatch(1)
    private val secondTraversalRelease = CountDownLatch(1)

    override val size: Int = 1

    override fun get(index: Int): SignalingDevice {
        check(index == 0)
        return peer
    }

    override fun iterator(): Iterator<SignalingDevice> {
        val traversal = traversalCount.incrementAndGet()
        var consumed = false
        return object : Iterator<SignalingDevice> {
            override fun hasNext(): Boolean = !consumed

            override fun next(): SignalingDevice {
                check(!consumed)
                consumed = true
                if (traversal == 2) {
                    secondTraversalEntered.countDown()
                    check(secondTraversalRelease.await(10, TimeUnit.SECONDS)) {
                        "等待释放第二次设备列表遍历超时"
                    }
                }
                return peer
            }
        }
    }

    fun awaitSecondTraversal(): Boolean {
        return secondTraversalEntered.await(5, TimeUnit.SECONDS)
    }

    fun releaseSecondTraversal() {
        secondTraversalRelease.countDown()
    }
}

private class SuspendedReceiveCleanupWriter(
    private val cleanupEntered: CountDownLatch,
    private val releaseCleanup: CountDownLatch,
) : IncomingFileChunkWriter {
    override suspend fun writeChunk(
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean> = Result.success(true)

    override fun cleanup(path: String) {
        cleanupEntered.countDown()
        check(releaseCleanup.await(10, TimeUnit.SECONDS)) {
            "测试未释放 receive cleanup"
        }
    }
}

private fun uninitializedPeerConnection(): WebRtcPeerConnection {
    val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply {
        isAccessible = true
    }
    val unsafe = field.get(null) as Unsafe
    return unsafe.allocateInstance(WebRtcPeerConnection::class.java) as WebRtcPeerConnection
}
