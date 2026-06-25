package app.filemanager.service.webrtc.controller

import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import app.filemanager.service.webrtc.controller.core.MultiPeerWebRtcControllerReceiveCore
import app.filemanager.service.webrtc.controller.core.shouldReuseConnectedSessionForConnectRequest
import app.filemanager.service.webrtc.models.WebRtcConfig
import app.filemanager.service.webrtc.models.WebRtcConnectionStatus
import app.filemanager.service.webrtc.signaling.SignalingMessage
import app.filemanager.service.webrtc.signaling.asTargetDevice
import app.filemanager.service.webrtc.signaling.isValidRoomId
import app.filemanager.utils.LogKit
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
        val isConnected = session.isConnected()
        pendingInboundApprovalIds.remove(remoteId)
        pendingOutboundApprovalIds.remove(remoteId)
        approvedPeerIds.add(remoteId)
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "connect-approved",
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
