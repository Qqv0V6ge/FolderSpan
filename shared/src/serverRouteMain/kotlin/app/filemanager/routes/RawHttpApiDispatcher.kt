package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.getSocketDevice
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.*
import app.filemanager.service.http.client.normalizedTlsFingerprint
import app.filemanager.service.http.tls.TrustedDeviceCertificateStore
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_BUFFER_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_RANGE_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.http.transfer.HttpFileTransferStatusHeaders
import app.filemanager.service.http.transfer.HttpFileTransferStatusProvider
import app.filemanager.service.http.transfer.HttpTransferRuntimeTuning
import app.filemanager.service.path.DevicePathEntries
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.path.buildProtocolPathEntries
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.file.*
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.ui.theme.toSerializable
import app.filemanager.utils.*
import app.filemanager.utils.serializer.SocketDeviceSerializer
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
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
        return try {
            when {
                request.path == "/ping" -> handlePing(request)
                request.path.startsWith("/api/devices/") -> handleDevice(request)
                request.path.startsWith("/api/paths/") -> handlePath(request)
                request.path.startsWith("/api/bookmarks") -> handleBookmark(request)
                request.path.startsWith("/api/files/") -> handleFile(request)
                request.path.startsWith("/api/share/") -> handleShare(request)
                else -> protobufFailure(404, EmptyDataException())
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            LogKit.e("Raw HTTP API 处理异常: ${error.message}", error)
            protobufFailure(500, error)
        }
    }
}
