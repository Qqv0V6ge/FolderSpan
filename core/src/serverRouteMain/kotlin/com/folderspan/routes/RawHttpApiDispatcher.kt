package com.folderspan.routes

import com.folderspan.createSettings
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.exception.EmptyDataException
import com.folderspan.exception.ParameterErrorException
import com.folderspan.security.DeviceConnectChallengeRegistry
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.signaling.HttpWebRtcSignalingHub
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.MainState
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class RawHttpApiDispatcher : KoinComponent {
    internal val settings = createSettings()
    internal val database by inject<FolderSpanDatabase>()
    internal val deviceState by inject<DeviceState>()
    internal val deviceCertificateState by inject<DeviceCertificateState>()
    internal val mainState by inject<MainState>()
    internal val fileState by inject<FileState>()
    internal val fileShareState by inject<FileShareState>()
    internal val fileBookmarkState by inject<com.folderspan.ui.state.file.FileBookmarkState>()
    internal val rawHttpWebRtcSignalingHub = HttpWebRtcSignalingHub()
    internal val deviceConnectChallenges = DeviceConnectChallengeRegistry()
    internal val deviceConnectPendingApprovals = DeviceConnectPendingApprovalAdmission()

    internal val fileService by lazy {
        DeviceFileService(
            deviceCertificateState,
            maxByteRangeLength = DEVICE_DIRECT_MAX_LENGTH,
        )
    }
    internal val fileCopyService by lazy { DeviceFileCopyService(deviceCertificateState) }
    internal val pathService by lazy { DevicePathService(deviceCertificateState) }
    internal val bookmarkService by lazy {
        DeviceBookmarkService(deviceCertificateState) {
            fileBookmarkState.load()
        }
    }

    suspend fun dispatch(request: RawHttpRequest): RawHttpResponse {
        if (request.path == "/api/devices/connect") {
            return dispatchDeviceConnect(request)
        }
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            val headers = if (request.path.startsWith("/api/webrtc/signaling/")) {
                if (isRejectedWebRtcSignalingCorsOrigin(request)) {
                    return RawHttpResponse.bytes(403, headers = webRtcSignalingHeaders())
                }
                webRtcSignalingHeaders(request)
            } else {
                commonHeaders()
            }
            return RawHttpResponse.bytes(204, headers)
        }
        if (request.path.startsWith("/api/webrtc/signaling/")) {
            if (isRejectedWebRtcSignalingCorsOrigin(request)) {
                return RawHttpResponse.bytes(403, headers = webRtcSignalingHeaders())
            }
            return handleWebRtcSignaling(request)
        }
        if (!request.method.equals("POST", ignoreCase = true)) {
            return protobufFailure(405, IllegalArgumentException("Method Not Allowed"))
        }
        if (request.isEncryptedHttpPayload()) {
            return protobufFailure(400, ParameterErrorException("设备 API 不再支持 HTTP 加密载荷"))
        }
        return try {
            val response = when {
                request.path == "/ping" -> handlePing(request)
                request.path.startsWith("/api/devices/") -> handleDevice(request)
                request.path.startsWith("/api/paths/") -> handlePath(request)
                request.path.startsWith("/api/bookmarks") -> handleBookmark(request)
                request.path.startsWith("/api/files/") -> handleFile(request)
                request.path.startsWith("/api/share/") -> handleShare(request)
                else -> protobufFailure(404, EmptyDataException())
            }
            response
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            LogKit.e("Raw HTTP API 处理异常: ${error.message}", error)
            protobufFailure(500, error)
        }
    }

    private suspend fun dispatchDeviceConnect(request: RawHttpRequest): RawHttpResponse {
        if (isRejectedDeviceConnectCorsOrigin(request)) {
            return RawHttpResponse.bytes(403, headers = deviceConnectCorsHeaders())
        }
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return RawHttpResponse.bytes(204, headers = deviceConnectCorsHeaders(request))
        }
        if (!request.method.equals("POST", ignoreCase = true)) {
            return protobufFailure(405, IllegalArgumentException("Method Not Allowed"))
                .withDeviceConnectCorsHeaders(request)
        }
        if (request.isEncryptedHttpPayload()) {
            return protobufFailure(400, ParameterErrorException("设备 API 不再支持 HTTP 加密载荷"))
                .withDeviceConnectCorsHeaders(request)
        }
        return try {
            handleDevice(request).withDeviceConnectCorsHeaders(request)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            LogKit.e("设备连接 API 处理异常: ${error.message}", error)
            protobufFailure(500, error).withDeviceConnectCorsHeaders(request)
        }
    }
}
