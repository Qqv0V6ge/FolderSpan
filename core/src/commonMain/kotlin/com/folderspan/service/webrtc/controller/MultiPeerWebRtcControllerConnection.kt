package com.folderspan.service.webrtc.controller

import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.controller.core.MultiPeerWebRtcControllerReceiveCore
import com.folderspan.service.webrtc.controller.core.WebRtcConnectRequestOwner
import com.folderspan.service.webrtc.controller.core.WebRtcSessionBoundAccessToken
import com.folderspan.service.webrtc.controller.core.shouldReuseConnectedSessionForConnectRequest
import com.folderspan.service.webrtc.models.WebRtcConfig
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WEB_RTC_MAX_PEER_ACCESS_TOKEN_BYTES
import com.folderspan.service.webrtc.signaling.CorrelatedWebRtcApprovalStore
import com.folderspan.service.webrtc.signaling.SignalingMessage
import com.folderspan.service.webrtc.signaling.WebRtcApprovalDirection
import com.folderspan.service.webrtc.signaling.WebRtcApprovalState
import com.folderspan.service.webrtc.signaling.asTargetDevice
import com.folderspan.service.webrtc.signaling.isValidRoomId
import com.folderspan.service.webrtc.signaling.isSecureWebRtcSignalingUrl
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private fun completePendingInboundWebRtcApproval(
    approvalStore: CorrelatedWebRtcApprovalStore,
    signalingSessionId: String,
    localPeerId: String,
    remotePeerId: String,
    expectedRequestId: String,
    terminalState: WebRtcApprovalState,
): String? {
    val pending = approvalStore.pendingInbound(
        signalingSessionId = signalingSessionId,
        localPeerId = localPeerId,
        remotePeerId = remotePeerId,
    ) ?: return null
    if (pending.requestId != expectedRequestId) return null
    if (
        !approvalStore.complete(
            signalingSessionId = signalingSessionId,
            localPeerId = localPeerId,
            remotePeerId = remotePeerId,
            requestId = pending.requestId,
            direction = WebRtcApprovalDirection.Inbound,
            terminalState = terminalState,
        )
    ) {
        return null
    }
    return pending.requestId
}

internal fun approvePendingInboundWebRtcApproval(
    approvalStore: CorrelatedWebRtcApprovalStore,
    signalingSessionId: String,
    localPeerId: String,
    remotePeerId: String,
    expectedRequestId: String,
): String? = completePendingInboundWebRtcApproval(
    approvalStore = approvalStore,
    signalingSessionId = signalingSessionId,
    localPeerId = localPeerId,
    remotePeerId = remotePeerId,
    expectedRequestId = expectedRequestId,
    terminalState = WebRtcApprovalState.Approved,
)

internal fun rejectPendingInboundWebRtcApproval(
    approvalStore: CorrelatedWebRtcApprovalStore,
    signalingSessionId: String,
    localPeerId: String,
    remotePeerId: String,
    expectedRequestId: String,
): String? = completePendingInboundWebRtcApproval(
    approvalStore = approvalStore,
    signalingSessionId = signalingSessionId,
    localPeerId = localPeerId,
    remotePeerId = remotePeerId,
    expectedRequestId = expectedRequestId,
    terminalState = WebRtcApprovalState.Rejected,
)

enum class WebRtcConnectRequestRejection(
    val wasRejected: Boolean,
    val shouldRevokeAuthorization: Boolean,
) {
    NotRejected(
        wasRejected = false,
        shouldRevokeAuthorization = false,
    ),
    RejectedPreservingConnectedSession(
        wasRejected = true,
        shouldRevokeAuthorization = false,
    ),
    RejectedRevokingAuthorization(
        wasRejected = true,
        shouldRevokeAuthorization = true,
    ),
}

internal fun resolveWebRtcConnectRequestRejection(
    isConnected: Boolean,
): WebRtcConnectRequestRejection {
    return if (isConnected) {
        WebRtcConnectRequestRejection.RejectedPreservingConnectedSession
    } else {
        WebRtcConnectRequestRejection.RejectedRevokingAuthorization
    }
}

abstract class MultiPeerWebRtcControllerConnection(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerReceiveCore(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    fun requestPeerConnection(remoteId: String) {
        val config = currentConfig ?: run {
            _lastError.value = "请先加入房间"
            return
        }
        if (remoteId.isBlank()) {
            _lastError.value = "远端 Device ID 不能为空"
            return
        }
        if (!isPeerAvailable(remoteId)) {
            _lastError.value = "目标设备已离线"
            return
        }
        val signalingContext = captureSignalingContext() ?: run {
            _lastError.value = "WebRTC 信令会话尚未建立"
            return
        }
        val session = ensureSessionForSignalingContext(
            remoteId = remoteId,
            expectedSignalingContext = signalingContext,
        ) ?: run {
            _lastError.value = "WebRTC 信令会话已替换"
            return
        }
        session.manualDisconnect = false
        val signalingSessionId =
            signalingContext.localSignalingSessionId.takeIf { it.isNotBlank() } ?: run {
            _lastError.value = "WebRTC 信令会话尚未建立"
            return
        }
        val approval = withDataPlaneAuthorizationOperation {
            if (
                !isSignalingContextCurrent(signalingContext) ||
                peerSessions[remoteId] !== session
            ) {
                null
            } else {
                approvalStore.createOutbound(
                    signalingSessionId = signalingSessionId,
                    localPeerId = currentLocalDeviceId,
                    remotePeerId = remoteId,
                ).also {
                    pendingOutboundApprovalIds += remoteId
                }
            }
        } ?: run {
            _lastError.value = "WebRTC 信令会话已替换"
            return
        }
        if (
            !shouldReuseConnectedSessionForConnectRequest(
                session.isConnected() && isPeerSessionAuthorized(session)
            )
        ) {
            session.connectRequested = false
            session.status = WebRtcConnectionStatus.Connecting
            revokePeerAuthorization(
                remoteId = remoteId,
                reason = "新的连接请求已使原访问令牌授权失效",
                ownerSession = session,
            )
        }
        if (_selectedTransferPeerId.value.isNullOrBlank()) {
            _selectedTransferPeerId.value = remoteId
        }
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                message = SignalingMessage(
                    type = "connect-request",
                    requestId = approval.requestId,
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs()
                ),
                expectedSignalingContext = signalingContext,
            )
        }
    }

    fun connect(config: WebRtcConfig) {
        val localDeviceId = resolveLocalDeviceId()
        disconnectInternal(clearConfig = true, clearTransfers = true)
        resetSendScope()
        if (
            !isSecureWebRtcSignalingUrl(config.wssUrl) ||
            config.roomId.isBlank() ||
            localDeviceId.isBlank()
        ) {
            _lastError.value = if (!isSecureWebRtcSignalingUrl(config.wssUrl)) {
                "WebRTC 信令地址必须使用 wss://"
            } else {
                "连接参数不完整"
            }
            _connectionStatus.value = WebRtcConnectionStatus.Error
            return
        }
        if (!isValidRoomId(config.roomId)) {
            _lastError.value = "Room ID 无效（需 base64url 256-bit）"
            _connectionStatus.value = WebRtcConnectionStatus.Error
            return
        }
        currentConfig = config
        currentLocalDeviceId = localDeviceId
        _activeRoomConfig.value = config

        LogKit.i(
            "WebRTC room connect: wss=${config.wssUrl} room=${config.roomId} " +
                "local=$localDeviceId " +
                "ice=${config.iceServers.flatMap { it.urls }} unreliable=${config.unreliableMode}"
        )

        _connectionStatus.value = WebRtcConnectionStatus.Connecting
        connectSignaling(config)
    }

    fun disconnect() {
        disconnectInternal(clearConfig = true, clearTransfers = true)
    }

    fun connectPeer(remoteId: String) {
        connectPeerInternal(remoteId)
    }

    fun disconnectPeer(remoteId: String) {
        val session = withDataPlaneAuthorizationOperation {
            peerSessions.remove(remoteId).also {
                pendingOutboundApprovalIds.remove(remoteId)
                pendingInboundApprovalIds.remove(remoteId)
                approvalStore.removePeer(remoteId)
            }
        }
        val generation = session?.generation
        val sessionInstanceId = session?.sessionInstanceId
        revokePeerAuthorization(
            remoteId = remoteId,
            reason = "连接已关闭",
            ownerSession = session,
        )
        session ?: return
        session.manualDisconnect = true
        session.connectRequested = false
        failActiveTransfersForPeer(
            peerId = remoteId,
            reason = "连接已关闭",
            generation = generation,
            sessionInstanceId = sessionInstanceId,
        )
        closeSessionResources(session, reason = "连接已关闭")
        publishPeerSessionStates()
    }

    fun approveConnectRequest(
        owner: WebRtcConnectRequestOwner,
        authToken: String,
    ): Boolean {
        val config = currentConfig ?: return false
        val signalingContext = captureSignalingContext() ?: return false
        if (
            authToken.isBlank() ||
            authToken.encodeToByteArray().size > WEB_RTC_MAX_PEER_ACCESS_TOKEN_BYTES
        ) {
            _lastError.value = "无法批准连接：访问令牌无效"
            return false
        }
        if (
            owner.signalingContextEpoch != signalingContext.contextEpoch ||
            owner.localSignalingSessionId != signalingContext.localSignalingSessionId
        ) {
            return false
        }
        val session = withDataPlaneAuthorizationOperation {
            if (
                !isSignalingContextCurrent(signalingContext) ||
                owner.signalingContextEpoch != signalingContext.contextEpoch ||
                owner.localSignalingSessionId !=
                    signalingContext.localSignalingSessionId
            ) {
                return@withDataPlaneAuthorizationOperation null
            }
            val currentSession = peerSessions[owner.remoteId]
                ?: return@withDataPlaneAuthorizationOperation null
            if (
                currentSession.remoteSignalingSessionId !=
                owner.remoteSignalingSessionId
            ) {
                return@withDataPlaneAuthorizationOperation null
            }
            approvePendingInboundWebRtcApproval(
                approvalStore = approvalStore,
                signalingSessionId = owner.localSignalingSessionId,
                localPeerId = currentLocalDeviceId,
                remotePeerId = owner.remoteId,
                expectedRequestId = owner.requestId,
            ) ?: return@withDataPlaneAuthorizationOperation null
            pendingInboundApprovalIds.remove(owner.remoteId)
            pendingOutboundApprovalIds.remove(owner.remoteId)
            currentSession
        } ?: return false
        val approvedRequestId = owner.requestId
        val remoteId = owner.remoteId
        val previousPeerConnection = session.peerConnection
        if (
            !bindPeerAuthorization(
                session = session,
                expectedSignalingContext = signalingContext,
            )
        ) {
            return false
        }
        setupPeerConnection(session)
        val tokenOwner = session.peerAccessTokenOwner()
        if (
            session.peerConnection == null ||
            (
                previousPeerConnection != null &&
                    session.peerConnection === previousPeerConnection
                ) ||
            !isCurrentPeerAccessTokenOwner(
                session,
                tokenOwner,
                requireConnectedAndAuthorized = false,
            )
        ) {
            revokePeerAuthorization(
                remoteId = remoteId,
                reason = "无法为已批准会话建立安全连接",
                ownerSession = session,
            )
            return false
        }
        if (!issuePeerAccessTokenForOwner(session, tokenOwner, authToken)) {
            revokePeerAuthorization(
                remoteId = remoteId,
                reason = "对端访问令牌签发期间授权上下文已变化",
                ownerSession = session,
                expectedOwner = tokenOwner,
            )
            return false
        }
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                message = SignalingMessage(
                    type = "connect-approved",
                    requestId = approvedRequestId,
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs()
                ),
                expectedSignalingContext = signalingContext,
            )
        }
        connectPeerInternal(
            session = session,
            expectedSignalingContext = signalingContext,
        )
        return true
    }

    fun rejectConnectRequest(
        owner: WebRtcConnectRequestOwner,
        message: String = "连接请求已被拒绝",
    ): WebRtcConnectRequestRejection {
        val config = currentConfig ?: return WebRtcConnectRequestRejection.NotRejected
        val signalingContext =
            captureSignalingContext() ?: return WebRtcConnectRequestRejection.NotRejected
        if (
            owner.signalingContextEpoch != signalingContext.contextEpoch ||
            owner.localSignalingSessionId != signalingContext.localSignalingSessionId
        ) {
            return WebRtcConnectRequestRejection.NotRejected
        }
        val session = withDataPlaneAuthorizationOperation {
            if (
                !isSignalingContextCurrent(signalingContext) ||
                owner.signalingContextEpoch != signalingContext.contextEpoch ||
                owner.localSignalingSessionId !=
                    signalingContext.localSignalingSessionId
            ) {
                return@withDataPlaneAuthorizationOperation null
            }
            val currentSession = peerSessions[owner.remoteId]
                ?: return@withDataPlaneAuthorizationOperation null
            if (
                currentSession.remoteSignalingSessionId !=
                owner.remoteSignalingSessionId
            ) {
                return@withDataPlaneAuthorizationOperation null
            }
            rejectPendingInboundWebRtcApproval(
                approvalStore = approvalStore,
                signalingSessionId = owner.localSignalingSessionId,
                localPeerId = currentLocalDeviceId,
                remotePeerId = owner.remoteId,
                expectedRequestId = owner.requestId,
            ) ?: return@withDataPlaneAuthorizationOperation null
            pendingInboundApprovalIds.remove(owner.remoteId)
            currentSession
        } ?: return WebRtcConnectRequestRejection.NotRejected
        val rejectedRequestId = owner.requestId
        val remoteId = owner.remoteId
        val rejection = resolveWebRtcConnectRequestRejection(
            isConnected = session.isConnected() && isPeerSessionAuthorized(session)
        )
        if (rejection.shouldRevokeAuthorization) {
            withDataPlaneAuthorizationOperation {
                if (
                    isSignalingContextCurrent(signalingContext) &&
                    peerSessions[remoteId] === session
                ) {
                    pendingOutboundApprovalIds.remove(remoteId)
                }
            }
            revokePeerAuthorization(
                remoteId = remoteId,
                reason = "本地已拒绝连接请求",
                ownerSession = session,
            )
        }
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                message = SignalingMessage(
                    type = "connect-rejected",
                    requestId = rejectedRequestId,
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs(),
                    errorMessage = message
                ),
                expectedSignalingContext = signalingContext,
            )
        }
        return rejection
    }

}
