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
import com.folderspan.service.webrtc.signaling.asTargetDevice
import com.folderspan.service.webrtc.signaling.isValidRoomId
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import strings.AppStrings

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
    fun requestPeerConnection(
        remoteId: String,
        shareNonce: String = "",
        tlsFingerprintSha256: String = "",
    ) {
        val config = currentConfig ?: run {
            _lastError.value = AppStrings.webrtc_join_room_required
            return
        }
        if (remoteId.isBlank()) {
            _lastError.value = AppStrings.ui_remote_device_id_cannot_be_empty
            return
        }
        if (!isPeerAvailable(remoteId)) {
            _lastError.value = AppStrings.ui_the_device_is_offline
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
                    shareNonce = shareNonce.takeIf(String::isNotBlank),
                    tlsFingerprintSha256 = tlsFingerprintSha256.takeIf(String::isNotBlank),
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
            _lastError.value = AppStrings.ui_parameter_connection_incomplete
            _connectionStatus.value = WebRtcConnectionStatus.Error
            return
        }
        if (!isValidRoomId(config.roomId)) {
            _lastError.value = AppStrings.ui_room_id_invalid_base64_url_256_bit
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
        peerSessions[remoteId]?.let(::deactivateDeviceMessageEndpoint)
        pendingOutboundApprovalIds.remove(remoteId)
        pendingInboundApprovalIds.remove(remoteId)
        approvedPeerIds.remove(remoteId)
        peerDeviceAuthTokens.remove(remoteId)
        scope.launch {
            failPendingPeerAccessTokenRequests(remoteId = remoteId, reason = AppStrings.ui_connection_closed)
        }
        scope.launch {
            failFileStreamTransferControlsForPeer(remoteId, AppStrings.ui_connection_closed)
        }
        val session = peerSessions.remove(remoteId) ?: return
        session.manualDisconnect = true
        session.connectRequested = false
        failActiveTransfersForPeer(remoteId, AppStrings.ui_connection_closed)
        closeSessionResources(session, reason = AppStrings.ui_connection_closed)
        publishPeerSessionStates()
    }

    fun approveConnectRequest(remoteId: String, authToken: String) {
        val config = currentConfig ?: return
        val session = ensureSession(remoteId)
        val isConnected = session.isConnected()
        pendingInboundApprovalIds.remove(remoteId)
        pendingOutboundApprovalIds.remove(remoteId)
        approvedPeerIds.add(remoteId)
        if (isConnected) {
            activateDeviceMessageEndpoint(session)
        }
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

    fun rejectConnectRequest(
        remoteId: String,
        message: String = AppStrings.webrtc_connection_request_rejected,
    ) {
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
