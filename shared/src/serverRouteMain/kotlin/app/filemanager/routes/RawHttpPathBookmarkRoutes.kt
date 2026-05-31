@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class, kotlin.time.ExperimentalTime::class)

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

internal suspend fun RawHttpApiDispatcher.handlePath(request: RawHttpRequest): RawHttpResponse {
    requireProtobuf(request)?.let { return it }
    requireAuth(request)?.let { return it }
    val token = request.authToken().orEmpty()
    return when (request.path) {
        "/api/paths/list" -> {
            withTransferStatus {
                val body = request.decodeProtobuf<ListRequest>()
                val result = pathService.list(token, body)
                val statusHeaders = transferStatusHeaders()
                if (result.isSuccess) {
                    protobuf(result.toSerializableResult(), extraHeaders = statusHeaders)
                } else {
                    pathFailure(result, statusHeaders)
                }
            }
        }

        "/api/paths/rootPaths" -> {
            request.decodeProtobuf<EmptyRequest>()
            val result = pathService.rootPaths(token)
            if (result.isSuccess) {
                protobuf(result.toSerializableResult())
            } else {
                protobufFailure(401, result.exceptionOrNull() ?: AuthorityException("无效的认证令牌"))
            }
        }

        "/api/paths/exists" -> booleanPath(pathService.exists(token, request.decodeProtobuf<PathExistsRequest>()))
        "/api/paths/create-directory" -> booleanPath(pathService.createDirectory(token, request.decodeProtobuf<CreateDirectoryRequest>()))
        "/api/paths/delete-directory" -> booleanPath(pathService.deleteDirectory(token, request.decodeProtobuf<DeleteDirectoryRequest>()))
        else -> protobufFailure(404, EmptyDataException())
    }
}

internal fun RawHttpApiDispatcher.booleanPath(result: Result<Boolean>): RawHttpResponse {
    return if (result.isSuccess) {
        protobuf(result.toSerializableResult())
    } else {
        pathFailure(result)
    }
}

internal fun RawHttpApiDispatcher.pathFailure(
    result: Result<*>,
    extraHeaders: Map<String, String> = emptyMap(),
): RawHttpResponse {
    return when (val error = result.exceptionOrNull()) {
        is AuthorityException -> protobufFailure(403, error, extraHeaders)
        is IllegalArgumentException -> protobufFailure(400, error, extraHeaders)
        else -> protobufFailure(500, error ?: Exception("路径操作失败"), extraHeaders)
    }
}

internal suspend fun RawHttpApiDispatcher.handleBookmark(request: RawHttpRequest): RawHttpResponse {
    requireProtobuf(request)?.let { return it }
    requireAuth(request)?.let { return it }
    val token = request.authToken().orEmpty()
    return when (request.path) {
        "/api/bookmarks/list" -> {
            request.decodeProtobuf<EmptyRequest>()
            val result = bookmarkService.getBookmarks(token)
            if (result.isSuccess) protobuf(result.getOrDefault(emptyList())) else bookmarkFailure(result)
        }

        "/api/bookmarks" -> {
            val result = bookmarkService.createBookmark(token, request.decodeProtobuf<CreateBookmarkRequest>())
            bookmarkMutation(result)
        }

        "/api/bookmarks/update" -> {
            val result = bookmarkService.updateBookmark(token, request.decodeProtobuf<UpdateBookmarkRequest>())
            bookmarkMutation(result)
        }

        "/api/bookmarks/delete" -> {
            val result = bookmarkService.deleteBookmark(token, request.decodeProtobuf<DeleteBookmarkRequest>())
            bookmarkMutation(result)
        }

        else -> protobufFailure(404, EmptyDataException())
    }
}

internal fun RawHttpApiDispatcher.bookmarkMutation(result: Result<Boolean>): RawHttpResponse {
    return if (result.isSuccess) protobuf(result.toSerializableResult()) else bookmarkFailure(result)
}

internal fun RawHttpApiDispatcher.bookmarkFailure(result: Result<*>): RawHttpResponse {
    return when (val error = result.exceptionOrNull()) {
        is AuthorityException -> protobufFailure(403, error)
        else -> protobufFailure(500, error ?: Exception("书签操作失败"))
    }
}
