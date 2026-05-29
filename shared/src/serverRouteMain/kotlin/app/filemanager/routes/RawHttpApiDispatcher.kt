package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.path.DevicePathService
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
            return RawHttpResponse.bytes(204, commonHeaders())
        }
        if (!request.method.equals("POST", ignoreCase = true)) {
            return protobufFailure(405, IllegalArgumentException("Method Not Allowed"))
        }
        if (request.isPlainHttpTransport() && !request.isEncryptedHttpPayload()) {
            return protobufFailure(403, AuthorityException("HTTP 请求必须使用加密载荷"))
        }
        val encryptedRequest = request.isEncryptedHttpPayload()
        val businessRequest = if (encryptedRequest) {
            runCatching { request.withDecryptedHttpPayload() }.getOrElse { error ->
                return protobufFailure(
                    400,
                    ParameterErrorException("HTTP 加密载荷无效: ${error.message.orEmpty()}")
                ).withEncryptedHttpPayload()
            }
        } else {
            request
        }
        return try {
            val response = when {
                businessRequest.path == "/ping" -> handlePing(businessRequest)
                businessRequest.path.startsWith("/api/devices/") -> handleDevice(businessRequest)
                businessRequest.path.startsWith("/api/paths/") -> handlePath(businessRequest)
                businessRequest.path.startsWith("/api/bookmarks") -> handleBookmark(businessRequest)
                businessRequest.path.startsWith("/api/files/") -> handleFile(businessRequest)
                businessRequest.path.startsWith("/api/share/") -> handleShare(businessRequest)
                else -> protobufFailure(404, EmptyDataException())
            }
            if (encryptedRequest) response.withEncryptedHttpPayload() else response
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            LogKit.e("Raw HTTP API 处理异常: ${error.message}", error)
            val failure = protobufFailure(500, error)
            if (encryptedRequest) failure.withEncryptedHttpPayload() else failure
        }
    }
}
