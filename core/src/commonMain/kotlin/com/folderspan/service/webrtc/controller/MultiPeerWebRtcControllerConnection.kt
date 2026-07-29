package com.folderspan.service.webrtc.controller

import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.controller.core.MultiPeerWebRtcControllerReceiveCore
import com.folderspan.service.webrtc.controller.core.shouldReuseConnectedSessionForConnectRequest
import com.folderspan.service.webrtc.models.WebRtcConfig
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.signaling.SignalingMessage
import com.folderspan.service.webrtc.signaling.WebRtcApprovalDirection
import com.folderspan.service.webrtc.signaling.WebRtcApprovalState
import com.folderspan.service.webrtc.signaling.asTargetDevice
import com.folderspan.service.webrtc.signaling.isValidRoomId
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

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
        val session = ensureSession(remoteId)
        session.manualDisconnect = false
        val signalingSessionId = activeSignalingSessionId.takeIf { it.isNotBlank() } ?: run {
            _lastError.value = "WebRTC 信令会话尚未建立"
            return
        }
        val approval = approvalStore.createOutbound(
            signalingSessionId = signalingSessionId,
            localPeerId = currentLocalDeviceId,
            remotePeerId = remoteId,
        )
        pendingOutboundApprovalIds += remoteId
        if (!shouldReuseConnectedSessionForConnectRequest(session.isConnected())) {
            session.connectRequested = false
            session.status = WebRtcConnectionStatus.Connecting
            approvedPeerIds.remove(remoteId)
        }
        if (_selectedTransferPeerId.value.isNullOrBlank()) {
            _selectedTransferPeerId.value = remoteId
        }
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "connect-request",
                    requestId = approval.requestId,
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs()
                )
            )
        }
    }

    fun connect(config: WebRtcConfig) {
        val localDeviceId = resolveLocalDeviceId()
        disconnectInternal(clearConfig = true, clearTransfers = true)
        resetSendScope()
        if (
            config.wssUrl.isBlank() ||
            config.roomId.isBlank() ||
            localDeviceId.isBlank()
        ) {
            _lastError.value = "连接参数不完整"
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
        pendingOutboundApprovalIds.remove(remoteId)
        pendingInboundApprovalIds.remove(remoteId)
        approvedPeerIds.remove(remoteId)
        approvalStore.removePeer(remoteId)
        peerDeviceAuthTokens.remove(remoteId)
        scope.launch {
            failPendingPeerAccessTokenRequests(remoteId = remoteId, reason = "连接已关闭")
        }
        scope.launch {
            failFileStreamTransferControlsForPeer(remoteId, "连接已关闭")
        }
        val session = peerSessions.remove(remoteId) ?: return
        session.manualDisconnect = true
        session.connectRequested = false
        failActiveTransfersForPeer(remoteId, "连接已关闭")
        closeSessionResources(session, reason = "连接已关闭")
        publishPeerSessionStates()
    }

    fun approveConnectRequest(remoteId: String, authToken: String) {
        val config = currentConfig ?: return
        val session = ensureSession(remoteId)
        val signalingSessionId = activeSignalingSessionId.takeIf { it.isNotBlank() } ?: return
        val pending = approvalStore.pendingInbound(
            signalingSessionId = signalingSessionId,
            localPeerId = currentLocalDeviceId,
            remotePeerId = remoteId,
        ) ?: return
        if (
            !approvalStore.complete(
                signalingSessionId = signalingSessionId,
                localPeerId = currentLocalDeviceId,
                remotePeerId = remoteId,
                requestId = pending.requestId,
                direction = WebRtcApprovalDirection.Inbound,
                terminalState = WebRtcApprovalState.Approved,
            )
        ) {
            return
        }
        val isConnected = session.isConnected()
        pendingInboundApprovalIds.remove(remoteId)
        pendingOutboundApprovalIds.remove(remoteId)
        approvedPeerIds.add(remoteId)
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "connect-approved",
                    requestId = pending.requestId,
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    authToken = authToken,
                    ts = nowMs()
                )
            )
        }
        if (!isConnected) {
            connectPeerInternal(remoteId)
        }
    }

    fun rejectConnectRequest(remoteId: String, message: String = "连接请求已被拒绝") {
        val config = currentConfig ?: return
        val session = ensureSession(remoteId)
        val signalingSessionId = activeSignalingSessionId.takeIf { it.isNotBlank() } ?: return
        val pending = approvalStore.pendingInbound(
            signalingSessionId = signalingSessionId,
            localPeerId = currentLocalDeviceId,
            remotePeerId = remoteId,
        ) ?: return
        if (
            !approvalStore.complete(
                signalingSessionId = signalingSessionId,
                localPeerId = currentLocalDeviceId,
                remotePeerId = remoteId,
                requestId = pending.requestId,
                direction = WebRtcApprovalDirection.Inbound,
                terminalState = WebRtcApprovalState.Rejected,
            )
        ) {
            return
        }
        val isConnected = session.isConnected()
        pendingInboundApprovalIds.remove(remoteId)
        pendingOutboundApprovalIds.remove(remoteId)
        if (!isConnected) {
            approvedPeerIds.remove(remoteId)
        }
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "connect-rejected",
                    requestId = pending.requestId,
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs(),
                    errorMessage = message
                )
            )
        }
    }

}
