package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.webrtc.signaling.HttpWebRtcSignalingHub
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalSerializationApi::class, ExperimentalEncodingApi::class, ExperimentalTime::class)
class RawHttpApiDispatcher : KoinComponent {
    internal val settings = createSettings()
    internal val database by inject<FileManagerDatabase>()
    internal val deviceState by inject<DeviceState>()
    internal val deviceCertificateState by inject<DeviceCertificateState>()
    internal val mainState by inject<MainState>()
    internal val fileState by inject<FileState>()
    internal val fileShareState by inject<FileShareState>()
    internal val fileBookmarkState by inject<app.filemanager.ui.state.file.FileBookmarkState>()
    internal val rawHttpWebRtcSignalingHub = HttpWebRtcSignalingHub()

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
}
