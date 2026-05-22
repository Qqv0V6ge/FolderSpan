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
import app.filemanager.ignore.LocalIgnoreFileFilter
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

data class RawHttpRequest(
    val method: String,
    val path: String,
    val protocolVersion: String = "HTTP/1.1",
    val queryParameters: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray = byteArrayOf(),
    val bodyReader: RawHttpRequestBodyReader? = null,
    val remoteHost: String? = null,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    suspend fun discardUnreadBody(): Boolean {
        val reader = bodyReader ?: return true
        return runCatching {
            reader.discard()
            true
        }.getOrDefault(false)
    }
}

interface RawHttpRequestBodyReader {
    val contentLength: Long
    val remainingBytes: Long
    suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int
    suspend fun discard()
}

internal fun RawHttpRequest.shouldKeepAliveConnection(): Boolean {
    val connectionTokens = header("connection")
        ?.split(",")
        ?.map { item -> item.trim().lowercase() }
        .orEmpty()
    if ("close" in connectionTokens) return false
    return if (protocolVersion.equals("HTTP/1.1", ignoreCase = true)) {
        true
    } else {
        "keep-alive" in connectionTokens
    }
}

data class RawHttpResponse(
    val statusCode: Int,
    val reasonPhrase: String,
    val headers: Map<String, String> = emptyMap(),
    val body: RawHttpBody = RawHttpBody.Bytes(byteArrayOf()),
) {
    companion object {
        fun bytes(
            statusCode: Int,
            headers: Map<String, String> = emptyMap(),
            body: ByteArray = byteArrayOf(),
        ): RawHttpResponse = RawHttpResponse(
            statusCode = statusCode,
            reasonPhrase = reasonPhrase(statusCode),
            headers = headers,
            body = RawHttpBody.Bytes(body)
        )

        fun stream(
            statusCode: Int,
            headers: Map<String, String> = emptyMap(),
            contentLength: Long? = null,
            writer: suspend RawHttpResponseBodyWriter.() -> Unit,
        ): RawHttpResponse = RawHttpResponse(
            statusCode = statusCode,
            reasonPhrase = reasonPhrase(statusCode),
            headers = headers,
            body = RawHttpBody.Stream(contentLength, writer)
        )
    }
}

sealed class RawHttpBody {
    data class Bytes(val bytes: ByteArray) : RawHttpBody()
    data class Stream(
        val contentLength: Long?,
        val writer: suspend RawHttpResponseBodyWriter.() -> Unit,
    ) : RawHttpBody()
}

interface RawHttpResponseBodyWriter {
    suspend fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)
    suspend fun flush()
}

@OptIn(ExperimentalSerializationApi::class, ExperimentalEncodingApi::class, ExperimentalTime::class)
class RawHttpApiDispatcher : KoinComponent {
    private val settings = createSettings()
    private val database by inject<FileManagerDatabase>()
    private val deviceState by inject<DeviceState>()
    private val deviceCertificateState by inject<DeviceCertificateState>()
    private val mainState by inject<MainState>()
    private val fileState by inject<FileState>()
    private val fileShareState by inject<FileShareState>()
    private val fileBookmarkState by inject<app.filemanager.ui.state.file.FileBookmarkState>()
    private val ignoreFileFilter by lazy { LocalIgnoreFileFilter(database) }

    private val fileService by lazy {
        DeviceFileService(
            deviceCertificateState,
            maxByteRangeLength = DEVICE_DIRECT_MAX_LENGTH,
            ignoreFileFilter = ignoreFileFilter,
        )
    }
    private val fileCopyService by lazy { DeviceFileCopyService(deviceCertificateState) }
    private val pathService by lazy { DevicePathService(deviceCertificateState, ignoreFileFilter) }
    private val bookmarkService by lazy {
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

    private suspend fun handlePing(request: RawHttpRequest): RawHttpResponse {
        val device = ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), request.body)
        val selfDevice = getSocketDevice()
        if (device.id != selfDevice.id) {
            LogKit.d("收到设备 HTTPS Ping: id=${device.id}, name=${device.name}, host=${device.host}:${device.httpsPort}")
            upsertDiscoveredDevice(device)
        }
        return rawBytes(
            ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), selfDevice),
            contentType = PROTOBUF_CONTENT_TYPE
        )
    }

    private suspend fun upsertDiscoveredDevice(device: SocketDevice) {
        val localConnect = database.deviceConnectQueries
            .queryByIdAndCategory(device.id, DeviceCategory.CLIENT)
            .executeAsOneOrNullAwait()
        val initialConnectType = when (localConnect?.connectionType) {
            null -> app.filemanager.service.data.ConnectType.New
            else -> app.filemanager.service.data.ConnectType.UnConnect
        }
        withContext(Dispatchers.Main) {
            if (deviceState.socketDevices.none { item -> item.id == device.id }) {
                deviceState.socketDevices.add(device.withCopy(connectType = initialConnectType))
            }
        }
    }

    private suspend fun handleDevice(request: RawHttpRequest): RawHttpResponse {
        requireProtobuf(request)?.let { return it }
        return when (request.path) {
            "/api/devices/theme" -> {
                requireAuth(request)?.let { return it }
                val body = request.decodeProtobuf<DeviceThemeRequest>()
                val colorScheme = mainState.currentColorSchemes.value?.let { item ->
                    if (body.isDark) item.dark else item.light
                } ?: getDefaultColorScheme(body.isDark)
                protobuf(DeviceThemeResponse(colorScheme.toSerializable()))
            }

            "/api/devices/heartbeat" -> {
                requireAuth(request)?.let { return it }
                request.decodeProtobuf<DeviceHeartbeatRequest>()
                val token = request.authToken()
                val deviceId = token?.let { item -> deviceCertificateState.getDeviceIdByToken(item) }
                    ?: return protobufFailure(401, AuthorityException("无效的认证令牌"))
                deviceState.remoteDeviceConnections[deviceId] = Clock.System.now().toEpochMilliseconds()
                protobuf(DeviceHeartbeatResponse(serverTimeMillis = Clock.System.now().toEpochMilliseconds()))
            }

            "/api/devices/connect" -> handleDeviceConnect(request)
            else -> protobufFailure(404, EmptyDataException())
        }
    }

    private suspend fun handleDeviceConnect(request: RawHttpRequest): RawHttpResponse {
        val body = request.decodeProtobuf<DeviceConnectRequest>()
        val device = body.device
        val requestFingerprint = request.buildDeviceFingerprint(device.id)
        val autoAuthorizeDeviceConnect = settings.getBoolean(
            SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT,
            false
        )
        val autoAuthorizeRoleId = settings.getLong(SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID, 2L)
        LogKit.i("收到 HTTPS 设备连接请求: id=${device.id}, name=${device.name}, host=${device.host}:${device.httpsPort}")

        val queriedDevice = database.deviceConnectQueries
            .queryByIdAndCategory(device.id, DeviceCategory.SERVER)
            .executeAsOneOrNullAwait()
        val token = 32.randomString()

        if (queriedDevice != null) {
            val response = when (queriedDevice.connectionType) {
                PERMANENTLY_BANNED -> DeviceConnectResponse(REJECTED, "")
                AUTO_CONNECT -> approveAutoConnectedDevice(
                    device = device,
                    token = token,
                    roleId = queriedDevice.roleId,
                    fingerprint = requestFingerprint
                )

                APPROVED, REJECTED -> waitForDeviceApproval(device, token, queriedDevice.roleId, requestFingerprint)
                else -> DeviceConnectResponse(REJECTED, "")
            }
            database.deviceConnectQueries.updateLastConnectionByCategoryAndId(
                device.id,
                DeviceCategory.SERVER
            ).awaitDatabaseReady()
            return protobuf(response)
        }

        if (autoAuthorizeDeviceConnect) {
            val resolvedRoleId = resolveAutoAuthorizeRoleId(autoAuthorizeRoleId)
            if (resolvedRoleId != null) {
                insertUnknownDeviceIfNeeded(device, app.filemanager.service.data.ConnectType.UnConnect)
                database.deviceConnectQueries.insert(
                    device.id,
                    AUTO_CONNECT,
                    DeviceCategory.SERVER,
                    resolvedRoleId
                ).awaitDatabaseReady()
                issueDeviceToken(device, token, resolvedRoleId, requestFingerprint)
                return protobuf(DeviceConnectResponse(APPROVED, token))
            }
        }

        insertUnknownDeviceIfNeeded(device, app.filemanager.service.data.ConnectType.New)
        return protobuf(waitForFirstDeviceApproval(device, token, requestFingerprint))
    }

    private suspend fun approveAutoConnectedDevice(
        device: SocketDevice,
        token: String,
        roleId: Long,
        fingerprint: DeviceTokenFingerprint,
    ): DeviceConnectResponse {
        val tlsFingerprint = device.normalizedTlsFingerprint()
        if (tlsFingerprint.isBlank()) {
            LogKit.w("自动连接设备缺少 TLS 指纹，转人工确认: id=${device.id}")
            return waitForDeviceApproval(device, token, roleId, fingerprint)
        }
        if (!TrustedDeviceCertificateStore.has(device.id)) {
            LogKit.w("自动连接设备缺少已保存 TLS 指纹，转人工确认: id=${device.id}")
            return waitForDeviceApproval(device, token, roleId, fingerprint)
        }
        if (!TrustedDeviceCertificateStore.verify(device.id, tlsFingerprint)) {
            LogKit.w("自动连接设备 TLS 指纹不匹配，拒绝连接: id=${device.id}")
            return DeviceConnectResponse(REJECTED, "")
        }

        issueDeviceToken(device, token, roleId, fingerprint)
        return DeviceConnectResponse(APPROVED, token)
    }

    private fun issueDeviceToken(
        device: SocketDevice,
        token: String,
        roleId: Long,
        fingerprint: DeviceTokenFingerprint,
    ) {
        deviceCertificateState.setDeviceTokenAndPermission(device.id, token, roleId, fingerprint)
        trustDeviceTlsFingerprint(device)
        deviceState.remoteDeviceConnections[device.id] = Clock.System.now().toEpochMilliseconds()
    }

    private fun trustDeviceTlsFingerprint(device: SocketDevice) {
        val tlsFingerprint = device.normalizedTlsFingerprint()
        if (tlsFingerprint.isBlank()) return
        TrustedDeviceCertificateStore.save(device.id, tlsFingerprint)
    }

    private suspend fun waitForDeviceApproval(
        device: SocketDevice,
        token: String,
        roleId: Long,
        fingerprint: DeviceTokenFingerprint,
    ): DeviceConnectResponse {
        deviceState.updateConnectionRequest(
            deviceId = device.id,
            connectionType = WAITING,
            requestedAt = Clock.System.now().toEpochMilliseconds(),
            deviceName = device.name
        )
        withContext(Dispatchers.Main) {
            if (deviceState.socketDevices.none { item -> item.id == device.id }) {
                deviceState.socketDevices.add(device.withCopy(connectType = app.filemanager.service.data.ConnectType.UnConnect))
            }
        }
        return runCatching {
            withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
                while (deviceState.connectionRequest[device.id]!!.first == WAITING) {
                    delay(1000.milliseconds)
                }
                when (deviceState.connectionRequest[device.id]!!.first) {
                    AUTO_CONNECT, APPROVED -> {
                        issueDeviceToken(device, token, roleId, fingerprint)
                        DeviceConnectResponse(APPROVED, token)
                    }

                    else -> throw Exception("Connection rejected")
                }
            }
        }.getOrElse {
            deviceState.removeConnectionRequest(device.id)
            DeviceConnectResponse(REJECTED, "")
        }
    }

    private suspend fun waitForFirstDeviceApproval(
        device: SocketDevice,
        token: String,
        fingerprint: DeviceTokenFingerprint,
    ): DeviceConnectResponse {
        deviceState.updateConnectionRequest(
            deviceId = device.id,
            connectionType = WAITING,
            requestedAt = Clock.System.now().toEpochMilliseconds(),
            deviceName = device.name
        )
        return runCatching {
            withTimeout((CONNECT_TIMEOUT * 1000).milliseconds) {
                while (deviceState.connectionRequest[device.id]!!.first == WAITING) {
                    delay(300.milliseconds)
                }
                val roleId = when (deviceState.connectionRequest[device.id]!!.first) {
                    AUTO_CONNECT, APPROVED -> {
                        database.deviceConnectQueries.queryRoleIdByIdAndCategory(
                            device.id,
                            DeviceCategory.SERVER,
                        ).executeAsOneOrNullAwait() ?: -1L
                    }

                    else -> throw Exception("Connection rejected")
                }
                issueDeviceToken(device, token, roleId, fingerprint)
                DeviceConnectResponse(APPROVED, token)
            }
        }.getOrElse {
            deviceState.removeConnectionRequest(device.id)
            DeviceConnectResponse(REJECTED, "")
        }
    }

    private suspend fun insertUnknownDeviceIfNeeded(
        device: SocketDevice,
        connectType: app.filemanager.service.data.ConnectType,
    ) {
        withContext(Dispatchers.Main) {
            if (deviceState.socketDevices.any { item -> item.id == device.id }) return@withContext
            deviceState.socketDevices.add(device.withCopy(connectType = connectType))
        }
        val deviceData = database.deviceQueries.queryById(device.id).executeAsOneOrNullAwait()
        if (deviceData == null) {
            database.deviceQueries.insert(
                id = device.id,
                name = device.name,
                host = device.host,
                port = device.httpsPort.toLong(),
                type = device.type
            ).awaitDatabaseReady()
        }
    }

    private suspend fun resolveAutoAuthorizeRoleId(preferredRoleId: Long): Long? {
        if (database.deviceRoleQueries.selectById(preferredRoleId).executeAsOneOrNullAwait() != null) {
            return preferredRoleId
        }
        if (preferredRoleId != 2L && database.deviceRoleQueries.selectById(2L).executeAsOneOrNullAwait() != null) {
            return 2L
        }
        return database.deviceRoleQueries.selectAll().executeAsListAwait().firstOrNull()?.id
    }

    private suspend fun handlePath(request: RawHttpRequest): RawHttpResponse {
        requireProtobuf(request)?.let { return it }
        requireAuth(request)?.let { return it }
        val token = request.authToken().orEmpty()
        return when (request.path) {
            "/api/paths/list" -> {
                val body = request.decodeProtobuf<ListRequest>()
                val result = pathService.list(token, body)
                if (result.isSuccess) protobuf(result.toSerializableResult()) else pathFailure(result)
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

    private fun booleanPath(result: Result<Boolean>): RawHttpResponse {
        return if (result.isSuccess) {
            protobuf(result.toSerializableResult())
        } else {
            pathFailure(result)
        }
    }

    private fun pathFailure(result: Result<*>): RawHttpResponse {
        return when (val error = result.exceptionOrNull()) {
            is AuthorityException -> protobufFailure(403, error)
            is IllegalArgumentException -> protobufFailure(400, error)
            else -> protobufFailure(500, error ?: Exception("路径操作失败"))
        }
    }

    private suspend fun handleBookmark(request: RawHttpRequest): RawHttpResponse {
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

    private fun bookmarkMutation(result: Result<Boolean>): RawHttpResponse {
        return if (result.isSuccess) protobuf(result.toSerializableResult()) else bookmarkFailure(result)
    }

    private fun bookmarkFailure(result: Result<*>): RawHttpResponse {
        return when (val error = result.exceptionOrNull()) {
            is AuthorityException -> protobufFailure(403, error)
            else -> protobufFailure(500, error ?: Exception("书签操作失败"))
        }
    }

    private suspend fun handleFile(request: RawHttpRequest): RawHttpResponse {
        val isRawWrite = request.path == "/api/files/write-bytes"
        requireProtobuf(request, allowOctetStream = isRawWrite)?.let { return it }
        requireAuth(request)?.let { return it }
        val token = request.authToken().orEmpty()
        return when (request.path) {
            "/api/files/rename" -> fileBatch(fileService.renames(token, request.decodeProtobuf()))
            "/api/files/create-folder" -> fileBatch(fileService.createFolders(token, request.decodeProtobuf()))
            "/api/files/create-file" -> fileBatch(fileService.createFiles(token, request.decodeProtobuf()))
            "/api/files/delete" -> fileBatch(fileService.deletes(token, request.decodeProtobuf()))
            "/api/files/copy" -> handleCopyPath(request, token)
            "/api/files/copy-control" -> {
                val result = fileCopyService.controlCopy(token, request.decodeProtobuf<CopyPathControlRequest>())
                if (result.isSuccess) protobuf(result.toSerializableResult()) else fileFailure(result)
            }

            "/api/files/write-bytes" -> handleWriteBytes(request, token)
            "/api/files/read-bytes" -> handleReadBytes(request, token)
            "/api/files/stream-file" -> handleDeviceStreamFile(request, token)
            "/api/files/get-file-by-path" -> fileSimple(fileService.getFileByPath(token, request.decodeProtobuf()), "文件不存在")
            "/api/files/get-file-info-by-path" -> fileInfo(fileService.getFileInfoByPath(token, request.decodeProtobuf()), "文件不存在")
            "/api/files/get-file-by-path-and-name" -> fileSimple(fileService.getFileByPathAndName(token, request.decodeProtobuf()), "文件不存在")
            "/api/files/get-file-info-by-path-and-name" -> fileInfo(fileService.getFileInfoByPathAndName(token, request.decodeProtobuf()), "文件不存在")
            "/api/files/read-lines" -> {
                val result = fileService.readFileLines(token, request.decodeProtobuf<ReadFileLinesRequest>())
                if (result.isSuccess) protobuf(result.toSerializableResult()) else fileFailure(result)
            }

            "/api/files/append-content" -> withTransferStatus {
                val result = fileService.appendToFile(token, request.decodeProtobuf<AppendToFileRequest>())
                if (result.isSuccess) {
                    protobuf(result.toSerializableResult(), extraHeaders = deviceTransferStatusHeaders())
                } else {
                    fileFailure(result, extraHeaders = deviceTransferStatusHeaders())
                }
            }

            else -> protobufFailure(404, EmptyDataException())
        }
    }

    private suspend fun handleCopyPath(request: RawHttpRequest, token: String): RawHttpResponse {
        val body = request.decodeProtobuf<CopyPathRequest>()
        return RawHttpResponse.stream(
            statusCode = 200,
            headers = commonHeaders() + ("Content-Type" to OCTET_STREAM_CONTENT_TYPE),
        ) {
            suspend fun emit(progress: CopyPathProgress) {
                val bytes = ProtoBufCodec.encode(progress)
                write(bytes.size.toIntBytes())
                write(bytes)
                flush()
            }
            val result = fileCopyService.copyPath(token, body, ::emit)
            if (result.isFailure) {
                throw result.exceptionOrNull() ?: Exception("复制失败")
            }
        }
    }

    private suspend fun handleWriteBytes(request: RawHttpRequest, token: String): RawHttpResponse {
        return withTransferStatus {
            val metadata = request.header(WRITE_BYTES_STREAM_REQUEST_HEADER)
                ?: return@withTransferStatus fileFailure(
                    Result.failure<Boolean>(IllegalArgumentException("缺少写入元数据")),
                    extraHeaders = deviceTransferStatusHeaders()
                )
            val streamRequest = runCatching {
                ProtoBufCodec.decode<WriteBytesStreamRequest>(Base64.decode(metadata))
            }.getOrElse { error ->
                return@withTransferStatus fileFailure(
                    Result.failure<Boolean>(IllegalArgumentException("写入元数据无效", error)),
                    extraHeaders = deviceTransferStatusHeaders()
                )
            }
            val prepared = fileService.prepareWriteBytes(token, streamRequest).getOrElse { error ->
                return@withTransferStatus fileFailure(
                    Result.failure<Boolean>(error),
                    extraHeaders = deviceTransferStatusHeaders()
                )
            }
            val bodyReader = request.bodyReader
            val result = if (bodyReader != null) {
                if (bodyReader.contentLength != prepared.blockLength) {
                    return@withTransferStatus fileFailure(
                        Result.failure<Boolean>(IllegalArgumentException("数据大小与声明的块长度不匹配")),
                        extraHeaders = deviceTransferStatusHeaders()
                    )
                }
                FileUtils.writeByteStream(
                    path = prepared.path,
                    fileSize = prepared.fileSize,
                    startOffset = prepared.blockOffset,
                    expectedBytes = prepared.blockLength,
                    bufferSize = rawRequestBodyBufferBytes(prepared.blockLength),
                    readNext = { buffer, length ->
                        bodyReader.read(buffer, 0, length)
                    },
                    onBytesWritten = { _, _ -> },
                )
            } else {
                if (request.body.size.toLong() != prepared.blockLength) {
                    return@withTransferStatus fileFailure(
                        Result.failure<Boolean>(IllegalArgumentException("数据大小与声明的块长度不匹配")),
                        extraHeaders = deviceTransferStatusHeaders()
                    )
                }
                FileUtils.writeBytes(
                    path = prepared.path,
                    fileSize = prepared.fileSize,
                    data = request.body,
                    offset = prepared.blockOffset
                )
            }
            if (result.isSuccess) protobuf(result.toSerializableResult(), extraHeaders = deviceTransferStatusHeaders())
            else fileFailure(result, extraHeaders = deviceTransferStatusHeaders())
        }
    }

    private suspend fun handleReadBytes(request: RawHttpRequest, token: String): RawHttpResponse {
        return withTransferStatus {
            val body = request.decodeProtobuf<ReadBytesRequest>()
            val prepared = fileService.prepareReadBytes(token, body).getOrElse { error ->
                return@withTransferStatus fileFailure(
                    Result.failure<ByteArray>(error),
                    extraHeaders = deviceTransferStatusHeaders()
                )
            }
            val headers = commonHeaders() + deviceTransferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache"
            )
            if (prepared.requestSize == 0L) {
                return@withTransferStatus rawBytes(byteArrayOf(), OCTET_STREAM_CONTENT_TYPE, headers)
            }
            RawHttpResponse.stream(200, headers, contentLength = prepared.requestSize) {
                var bytesWritten = 0L
                FileUtils.readFileRangeChunks(
                    path = prepared.path,
                    start = prepared.startOffset,
                    end = prepared.endOffset,
                    chunkSize = RAW_FILE_RESPONSE_CHUNK_BYTES.toLong(),
                ).collect { chunkResult ->
                    val (offset, data) = chunkResult.getOrElse { error -> throw error }
                    if (offset != prepared.startOffset + bytesWritten) throw Exception("读取范围偏移不连续")
                    write(data)
                    bytesWritten += data.size
                }
                if (bytesWritten != prepared.requestSize) throw Exception("读取的数据长度与请求范围不匹配")
            }
        }
    }

    private suspend fun handleDeviceStreamFile(request: RawHttpRequest, token: String): RawHttpResponse {
        return withTransferStatus {
            val body = request.decodeProtobuf<DeviceStreamFileRequest>()
            val prepared = fileService.prepareStreamFile(
                authToken = token,
                request = body,
                maxRangeLength = DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong(),
            ).getOrElse { error ->
                return@withTransferStatus fileFailure(
                    Result.failure<ByteArray>(error),
                    extraHeaders = deviceStreamTransferStatusHeaders()
                )
            }
            val headers = commonHeaders() + deviceStreamTransferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache"
            )
            if (prepared.requestSize == 0L) {
                return@withTransferStatus rawBytes(byteArrayOf(), OCTET_STREAM_CONTENT_TYPE, headers)
            }
            RawHttpResponse.stream(200, headers, contentLength = prepared.requestSize) {
                var bytesWritten = 0L
                FileUtils.readFileRangeChunks(
                    path = prepared.path,
                    start = prepared.startOffset,
                    end = prepared.endOffset,
                    chunkSize = DEVICE_DIRECT_STREAM_BUFFER_BYTES.toLong(),
                ).collect { chunkResult ->
                    val (offset, data) = chunkResult.getOrElse { error -> throw error }
                    if (offset != prepared.startOffset + bytesWritten) throw Exception("读取范围偏移不连续")
                    write(data)
                    bytesWritten += data.size
                }
                if (bytesWritten != prepared.requestSize) throw Exception("读取的数据长度与请求范围不匹配")
            }
        }
    }

    private fun fileBatch(result: Result<List<Result<Boolean>>>): RawHttpResponse {
        return if (result.isSuccess) {
            protobuf(
                Result.success(
                    result.getOrDefault(emptyList()).map { item -> item.toSerializableResult() }
                ).toSerializableResult()
            )
        } else {
            fileFailure(result)
        }
    }

    private fun fileSimple(result: Result<FileSimpleInfo>, notFoundMessage: String): RawHttpResponse {
        return if (result.isSuccess) protobuf(result.toSerializableResult()) else when (val error = result.exceptionOrNull()) {
            is AuthorityException -> protobufFailure(403, error)
            is IllegalArgumentException -> protobufFailure(400, error)
            else -> protobufFailure(404, error ?: Exception(notFoundMessage))
        }
    }

    private fun fileInfo(result: Result<FileInfo>, notFoundMessage: String): RawHttpResponse {
        return if (result.isSuccess) protobuf(result.toSerializableResult()) else when (val error = result.exceptionOrNull()) {
            is AuthorityException -> protobufFailure(403, error)
            is IllegalArgumentException -> protobufFailure(400, error)
            else -> protobufFailure(404, error ?: Exception(notFoundMessage))
        }
    }

    private fun fileFailure(
        result: Result<*>,
        extraHeaders: Map<String, String> = emptyMap(),
    ): RawHttpResponse {
        return when (val error = result.exceptionOrNull()) {
            is AuthorityException -> protobufFailure(403, error, extraHeaders)
            is IllegalArgumentException -> protobufFailure(400, error, extraHeaders)
            else -> protobufFailure(500, error ?: Exception("文件操作失败"), extraHeaders)
        }
    }

    private suspend fun handleShare(request: RawHttpRequest): RawHttpResponse {
        requireProtobuf(request)?.let { return it }
        return when (request.path) {
            "/api/share/list" -> handleShareList(request)
            "/api/share/read-bytes" -> handleShareReadBytes(request)
            "/api/share/stream-file" -> handleShareStreamFile(request)
            "/api/share/disconnect" -> handleShareDisconnect(request)
            "/api/share/heartbeat" -> handleShareHeartbeat(request)
            "/api/share/connect" -> handleShareConnect(request)
            else -> protobufFailure(404, EmptyDataException())
        }
    }

    private suspend fun handleShareList(request: RawHttpRequest): RawHttpResponse {
        val body = request.decodeProtobuf<ListRequest>()
        val token = request.authToken() ?: return shareFailure(AuthorityException("没有权限访问该路径"))
        val validation = runCatching {
            validateShareAndGetFiles(token, body.path, request.buildShareTokenFingerprint())
        }.getOrElse { return shareFailure(it.asException()) }
        val fileSimpleInfoList = validation.second
            .filter { file -> if (validation.first) true else !file.isHidden }
            .let { files -> filterIgnoredFiles(files) }
        if (body.path == "/") {
            val entries = buildRootShareEntries(fileSimpleInfoList)
            return protobuf(Result.success(entries).toSerializableResult())
        }
        val parent = runCatching {
            validatePathAndCheckHiddenFileAccess(
                body.path,
                fileSimpleInfoList.find { item -> body.path.matchesShareRoot(item.name) } ?: throw EmptyDataException(),
                validation,
            )
        }.getOrElse { return shareFailure(it.asException()) }
        val children = parent.path.getFileAndFolder().getOrElse { error ->
            return shareFailure((error as? Exception) ?: EmptyDataException())
        }.filter { file -> if (validation.first) true else !file.isHidden }
        val visibleChildren = ignoreFileFilter.filterChildren(parent.path, children)
        return protobuf(Result.success(buildChildShareEntries(parent, visibleChildren)).toSerializableResult())
    }

    private suspend fun handleShareReadBytes(request: RawHttpRequest): RawHttpResponse {
        return withTransferStatus {
            val body = request.decodeProtobuf<ReadBytesRequest>()
            val token = request.authToken()
                ?: return@withTransferStatus shareFailure(
                    AuthorityException("没有权限访问该路径"),
                    transferStatusHeaders()
                )
            if (body.startOffset < 0L || body.endOffset < 0L || body.path.isEmpty() || body.startOffset > body.endOffset) {
                return@withTransferStatus shareFailure(ParameterErrorException("读取参数无效"), transferStatusHeaders())
            }
            val requestSize = body.endOffset - body.startOffset
            if (requestSize > MAX_LENGTH.toLong()) {
                return@withTransferStatus shareFailure(ParameterErrorException("单次读取数据过大"), transferStatusHeaders())
            }
            val fileInfo = runCatching {
                resolveSharedFileInfo(token, body.path, request.buildShareTokenFingerprint())
            }.getOrElse { return@withTransferStatus shareFailure(it.asException(), transferStatusHeaders()) }
            val headers = commonHeaders() + transferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache"
            )
            if (requestSize == 0L) {
                return@withTransferStatus rawBytes(byteArrayOf(), OCTET_STREAM_CONTENT_TYPE, headers)
            }
            RawHttpResponse.stream(200, headers, contentLength = requestSize) {
                var bytesWritten = 0L
                FileUtils.readFileRangeChunks(
                    path = fileInfo.path,
                    start = body.startOffset,
                    end = body.endOffset,
                    chunkSize = RAW_FILE_RESPONSE_CHUNK_BYTES.toLong()
                ).collect { chunkResult ->
                    val (offset, data) = chunkResult.getOrElse { error -> throw error }
                    if (offset != body.startOffset + bytesWritten) throw Exception("读取范围偏移不连续")
                    write(data)
                    bytesWritten += data.size
                }
                if (bytesWritten != requestSize) throw Exception("读取的数据长度与请求范围不匹配")
            }
        }
    }

    private suspend fun handleShareStreamFile(request: RawHttpRequest): RawHttpResponse {
        return withTransferStatus {
            val body = request.decodeProtobuf<ShareStreamFileRequest>()
            val token = request.authToken()
                ?: return@withTransferStatus shareFailure(AuthorityException("没有权限访问该路径"), transferStatusHeaders())
            if (body.path.isBlank() || body.startOffset < 0L || body.endOffset < 0L || body.startOffset > body.endOffset) {
                return@withTransferStatus shareFailure(ParameterErrorException("读取参数无效"), transferStatusHeaders())
            }
            val requestSize = body.endOffset - body.startOffset
            if (requestSize > SHARE_STREAM_MAX_RANGE_BYTES) {
                return@withTransferStatus shareFailure(ParameterErrorException("单次流式读取过大"), transferStatusHeaders())
            }
            val fileInfo = runCatching {
                resolveSharedFileInfo(token, body.path, request.buildShareTokenFingerprint())
            }.getOrElse { return@withTransferStatus shareFailure(it.asException(), transferStatusHeaders()) }
            if (fileInfo.isDirectory) return@withTransferStatus shareFailure(ParameterErrorException("不支持读取目录"), transferStatusHeaders())
            if (body.endOffset > fileInfo.size) return@withTransferStatus shareFailure(ParameterErrorException("读取范围超过文件大小"), transferStatusHeaders())
            val headers = commonHeaders() + transferStatusHeaders() + mapOf(
                "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
                "Cache-Control" to "no-cache"
            )
            if (requestSize == 0L) {
                return@withTransferStatus rawBytes(byteArrayOf(), OCTET_STREAM_CONTENT_TYPE, headers)
            }
            RawHttpResponse.stream(200, headers, contentLength = requestSize) {
                var bytesWritten = 0L
                FileUtils.readFileRangeChunks(
                    path = fileInfo.path,
                    start = body.startOffset,
                    end = body.endOffset,
                    chunkSize = RAW_FILE_RESPONSE_CHUNK_BYTES.toLong()
                ).collect { chunkResult ->
                    val (offset, data) = chunkResult.getOrElse { error -> throw error }
                    if (offset != body.startOffset + bytesWritten) throw Exception("读取范围偏移不连续")
                    write(data)
                    bytesWritten += data.size
                }
                if (bytesWritten != requestSize) throw Exception("读取的数据长度与请求范围不匹配")
            }
        }
    }

    private fun buildRootShareEntries(files: List<FileSimpleInfo>): DevicePathEntries {
        return buildProtocolPathEntries(
            localProtocol = FileProtocol.Share,
            localDeviceId = settings.getString("deviceId", ""),
            fileSimpleInfos = files,
        ) { fileSimpleInfo ->
            fileSimpleInfo.name
        }
    }

    private fun buildChildShareEntries(
        parent: FileSimpleInfo,
        children: List<FileSimpleInfo>,
    ): DevicePathEntries {
        return buildProtocolPathEntries(
            localProtocol = FileProtocol.Share,
            localDeviceId = settings.getString("deviceId", ""),
            fileSimpleInfos = children,
        ) { fileSimpleInfo ->
            fileSimpleInfo.path.replace(parent.path, "")
        }
    }

    private fun validateShareAndGetFiles(
        token: String,
        path: String,
        fingerprint: ShareTokenFingerprint,
    ): Pair<Boolean, List<FileSimpleInfo>> {
        val deviceToken = validateShareSession(token, path, fingerprint)
        return fileShareState.shareToDevices[deviceToken.deviceId]
            ?: throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
    }

    private fun validateShareSession(
        token: String,
        path: String,
        fingerprint: ShareTokenFingerprint,
    ): ShareDeviceToken {
        val deviceToken = fileShareState.deviceToken[token]
            ?: throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
        if (!deviceToken.fingerprint.matches(fingerprint)) {
            fileShareState.deviceToken.remove(token)
            fileShareState.shareToDevices.remove(deviceToken.deviceId)
            throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
        }
        if (!fileShareState.shareToDevices.containsKey(deviceToken.deviceId)) {
            throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
        }
        if (path.isEmpty()) throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
        return deviceToken
    }

    private suspend fun filterIgnoredFiles(files: List<FileSimpleInfo>): List<FileSimpleInfo> {
        val visibleFiles = ArrayList<FileSimpleInfo>(files.size)
        for (file in files) {
            if (!ignoreFileFilter.isIgnored(file.path, file.isDirectory)) {
                visibleFiles.add(file)
            }
        }
        return visibleFiles
    }

    private suspend fun validatePathAndCheckHiddenFileAccess(
        relativePath: String,
        parentFile: FileSimpleInfo,
        accessPermission: Pair<Boolean, Any>,
    ): FileSimpleInfo = withContext(Dispatchers.Default) {
        val normalizedRelativePath = if (relativePath.startsWith("/")) relativePath else "/$relativePath"
        if (parentFile.path.startsWith("content://") && !parentFile.isDirectory) {
            if (normalizedRelativePath != "/${parentFile.name}") throw EmptyDataException()
            val fileInfo = FileUtils.getFile(parentFile.path).getOrNull() ?: throw EmptyDataException()
            if (!accessPermission.first && fileInfo.isHidden) throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
            ignoreFileFilter.ensureNotIgnored(fileInfo.path, fileInfo.isDirectory).getOrElse { error -> throw error }
            return@withContext fileInfo
        }
        val pathSegments = resolveSafeShareRelativeSegments(normalizedRelativePath, parentFile.name)
        val absolutePath = buildSafeSharePath(parentFile.path, pathSegments)
        val fileInfo = FileUtils.getFile(absolutePath).getOrNull() ?: throw EmptyDataException()
        if (!accessPermission.first && fileInfo.isHidden) throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
        ignoreFileFilter.ensureNotIgnored(fileInfo.path, fileInfo.isDirectory).getOrElse { error -> throw error }
        for (index in pathSegments.indices) {
            val intermediatePathToCheck = buildSafeSharePath(parentFile.path, pathSegments.subList(0, index + 1))
            val intermediateFileInfo = FileUtils.getFile(intermediatePathToCheck).getOrNull()
            if (
                intermediateFileInfo != null &&
                (
                    (!accessPermission.first && intermediateFileInfo.isHidden) ||
                        ignoreFileFilter.isIgnored(intermediateFileInfo.path, intermediateFileInfo.isDirectory)
                    )
            ) {
                throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
            }
        }
        fileInfo
    }

    private suspend fun resolveSharedFileInfo(
        token: String,
        requestPath: String,
        fingerprint: ShareTokenFingerprint,
    ): FileSimpleInfo {
        val validationResult = validateShareAndGetFiles(token, requestPath, fingerprint)
        val fileSimpleInfoList = validationResult.second.filter { file -> if (validationResult.first) true else !file.isHidden }
        val rootFileSimpleInfo = fileSimpleInfoList.find { item -> requestPath.matchesShareRoot(item.name) }
            ?: throw EmptyDataException()
        return validatePathAndCheckHiddenFileAccess(requestPath, rootFileSimpleInfo, validationResult)
    }

    private fun String.matchesShareRoot(rootName: String): Boolean {
        val normalized = if (startsWith("/")) this else "/$this"
        val rootPath = "/$rootName"
        return normalized == rootPath || normalized.startsWith("$rootPath/")
    }

    private fun resolveSafeShareRelativeSegments(
        requestPath: String,
        rootName: String,
    ): List<String> {
        val segments = requestPath.parsePath()
        if (segments.firstOrNull() != rootName) {
            throw EmptyDataException()
        }
        val relativeSegments = segments.drop(1)
        if (!relativeSegments.isSafeShareRelativeSegments()) {
            throw ParameterErrorException("共享路径无效")
        }
        return relativeSegments
    }

    private fun buildSafeSharePath(
        rootPath: String,
        relativeSegments: List<String>,
    ): String {
        if (!relativeSegments.isSafeShareRelativeSegments()) {
            throw ParameterErrorException("共享路径无效")
        }
        if (relativeSegments.isEmpty()) return rootPath
        val separator = PathUtils.getPathSeparator()
        return rootPath.trimEnd('/', '\\') + separator + relativeSegments.joinToString(separator)
    }

    private fun List<String>.isSafeShareRelativeSegments(): Boolean {
        return none { segment ->
            segment == "." ||
                segment == ".." ||
                segment.contains('\u0000') ||
                segment.contains('/') ||
                segment.contains('\\')
        }
    }

    private suspend fun handleShareDisconnect(request: RawHttpRequest): RawHttpResponse {
        request.decodeProtobuf<EmptyRequest>()
        val token = request.authToken() ?: return shareFailure(AuthorityException("没有权限访问该路径"))
        val deviceToken = fileShareState.deviceToken[token]
            ?: return shareFailure(AuthorityException("没有权限访问该路径"))
        if (!deviceToken.fingerprint.matches(request.buildShareTokenFingerprint())) {
            fileShareState.deviceToken.remove(token)
            fileShareState.shareToDevices.remove(deviceToken.deviceId)
            return shareFailure(AuthorityException("没有权限访问该路径"))
        }
        deviceState.markShareDisconnected(deviceToken.deviceId)
        return protobuf(Result.success(true).toSerializableResult())
    }

    private suspend fun handleShareHeartbeat(request: RawHttpRequest): RawHttpResponse {
        val body = request.decodeProtobuf<ShareRequestPollRequest>()
        val socketDevice = body.device
        if (body.checkOnly) {
            val isConnected = deviceState.shares.any { item -> item.id == socketDevice.id }
            return protobuf(
                ShareRequestPollResponse(
                    status = if (isConnected) FileShareStatus.COMPLETED else FileShareStatus.ERROR,
                    message = if (isConnected) "已连接" else "未连接"
                )
            )
        }
        val deviceReceiveShare = database.deviceReceiveShareQueries.selectById(socketDevice.id).executeAsOneOrNullAwait()
        val allowUnknownShare = settings.getBoolean(SettingsUtils.KEY_EASY_FILE_SHARE_ALLOW_DEVICE_SHARE, true)
        if (!allowUnknownShare && deviceReceiveShare == null) {
            deviceState.removeShareRequest(socketDevice.id)
            return protobuf(ShareRequestPollResponse(FileShareStatus.REJECTED, "对方已关闭陌生设备连接"))
        }
        when (deviceReceiveShare?.connectionType ?: WAITING) {
            AUTO_CONNECT -> {
                deviceState.connectShare(socketDevice, DeviceShareRequestAction.AutoSave)
                return protobuf(ShareRequestPollResponse(FileShareStatus.COMPLETED, ""))
            }

            PERMANENTLY_BANNED -> return protobuf(ShareRequestPollResponse(FileShareStatus.ERROR, "拒绝访问"))
            else -> Unit
        }
        val status = deviceState.shareConnectionStates.remove(socketDevice.id)
        if (status != null) return protobuf(ShareRequestPollResponse(status, ""))
        if (deviceState.shares.any { item -> item.id == socketDevice.id }) {
            return protobuf(ShareRequestPollResponse(FileShareStatus.COMPLETED, "已连接"))
        }
        if (!deviceState.shareRequest.containsKey(socketDevice.id)) {
            deviceState.updateShareRequest(
                deviceId = socketDevice.id,
                connectionType = WAITING,
                requestedAt = Clock.System.now().toEpochMilliseconds(),
                deviceName = socketDevice.name
            )
        }
        return protobuf(ShareRequestPollResponse(FileShareStatus.WAITING, "等待对方同意"))
    }

    private fun handleShareConnect(request: RawHttpRequest): RawHttpResponse {
        val body = request.decodeProtobuf<DeviceConnectRequest>()
        val device = body.device
        return if (deviceState.allowDeviceShareConnection.contains(device.id)) {
            val token = 32.randomString()
            fileShareState.deviceToken[token] = ShareDeviceToken(
                deviceId = device.id,
                fingerprint = request.buildShareTokenFingerprint()
            )
            protobuf(Pair(APPROVED, token))
        } else {
            protobuf(Pair(REJECTED, ""))
        }
    }

    private fun shareFailure(
        error: Exception,
        extraHeaders: Map<String, String> = emptyMap(),
    ): RawHttpResponse {
        val status = when (error) {
            is AuthorityException -> 403
            is EmptyDataException -> 404
            is ParameterErrorException -> 400
            is IllegalArgumentException -> 400
            else -> 500
        }
        return protobufFailure(status, error, extraHeaders)
    }

    private fun requireAuth(request: RawHttpRequest): RawHttpResponse? {
        val token = request.authToken()
        if (token.isNullOrEmpty()) {
            return protobufFailure(401, AuthorityException("缺少认证令牌"))
        }
        val deviceId = deviceCertificateState.getDeviceIdByToken(token)
            ?: return protobufFailure(401, AuthorityException("无效的认证令牌"))
        val fingerprint = request.buildDeviceFingerprint(deviceId)
        if (!deviceCertificateState.isTokenValid(token, fingerprint)) {
            return protobufFailure(401, AuthorityException("无效的认证令牌"))
        }
        return null
    }

    private fun requireProtobuf(
        request: RawHttpRequest,
        allowOctetStream: Boolean = false,
    ): RawHttpResponse? {
        val contentType = request.header("content-type").orEmpty().lowercase()
        val isProtobuf = PROTOBUF_CONTENT_TYPES.any { item -> contentType.contains(item) }
        val isOctet = allowOctetStream && contentType.contains(OCTET_STREAM_CONTENT_TYPE)
        return if (isProtobuf || isOctet) null
        else protobufFailure(415, ParameterErrorException("Content-Type must be application/protobuf"))
    }

    private suspend fun withTransferStatus(block: suspend () -> RawHttpResponse): RawHttpResponse {
        return HttpFileTransferStatusProvider.trackRequest { block() }
    }

    private suspend fun deviceTransferStatusHeaders(): Map<String, String> {
        return transferStatusHeaders(DEVICE_DIRECT_MAX_LENGTH)
    }

    private suspend fun deviceStreamTransferStatusHeaders(): Map<String, String> {
        return transferStatusHeaders(DEVICE_DIRECT_STREAM_RANGE_BYTES)
    }

    private suspend fun transferStatusHeaders(maxChunkBytes: Int = MAX_LENGTH): Map<String, String> {
        return HttpFileTransferStatusHeaders.encode(
            HttpFileTransferStatusProvider.snapshot(maxChunkBytes = maxChunkBytes)
        )
    }

    private fun rawRequestBodyBufferBytes(expectedBytes: Long): Int {
        if (expectedBytes <= 0L) return 1
        val runtimePlan = HttpTransferRuntimeTuning.plan(
            maxChunkBytes = RAW_REQUEST_BODY_STREAM_BUFFER_BYTES,
            maxParallelRequests = 1,
        )
        return minOf(
            expectedBytes,
            RAW_REQUEST_BODY_STREAM_BUFFER_BYTES.toLong(),
            runtimePlan.recommendedChunkBytes.toLong(),
        ).coerceAtLeast(1L).toInt()
    }

    private inline fun <reified T> RawHttpRequest.decodeProtobuf(): T = ProtoBufCodec.decode(body)

    private fun RawHttpRequest.authToken(): String? {
        val authorization = header("authorization")?.trim() ?: return null
        if (!authorization.startsWith("Bearer ", ignoreCase = true)) return null
        return authorization.substringAfter(' ').trim().takeIf { item -> item.isNotEmpty() }
    }

    private fun RawHttpRequest.buildDeviceFingerprint(deviceId: String): DeviceTokenFingerprint {
        val clientIp = remoteHost
        val userAgent = header("user-agent")
        return DeviceTokenFingerprint(deviceId, clientIp, userAgent)
    }

    private fun RawHttpRequest.buildShareTokenFingerprint(): ShareTokenFingerprint {
        val clientIp = remoteHost
        val userAgent = header("user-agent")
        return ShareTokenFingerprint(clientIp, userAgent)
    }

    private inline fun <reified T> protobuf(
        value: T,
        statusCode: Int = 200,
        extraHeaders: Map<String, String> = emptyMap(),
    ): RawHttpResponse {
        return rawBytes(
            ProtoBufCodec.encode(value),
            contentType = PROTOBUF_CONTENT_TYPE,
            headers = commonHeaders() + extraHeaders
        ).copy(statusCode = statusCode, reasonPhrase = reasonPhrase(statusCode))
    }

    private fun protobufFailure(
        statusCode: Int,
        error: Throwable,
        extraHeaders: Map<String, String> = emptyMap(),
    ): RawHttpResponse {
        return rawBytes(
            ProtoBufCodec.encode(SerializableResult.failure<Unit>(error)),
            contentType = PROTOBUF_CONTENT_TYPE,
            headers = commonHeaders() + extraHeaders
        ).copy(statusCode = statusCode, reasonPhrase = reasonPhrase(statusCode))
    }

    private fun rawBytes(
        bytes: ByteArray,
        contentType: String,
        headers: Map<String, String> = commonHeaders(),
    ): RawHttpResponse {
        return RawHttpResponse.bytes(
            200,
            headers = headers + ("Content-Type" to contentType),
            body = bytes
        )
    }

    private fun commonHeaders(): Map<String, String> {
        return mapOf(
            "Server" to "FileManager-RawTLS",
            "Access-Control-Allow-Headers" to "Authorization, Content-Type, $WRITE_BYTES_STREAM_REQUEST_HEADER",
            "Access-Control-Allow-Methods" to "POST, OPTIONS"
        )
    }

    private fun ByteArray.toIntBytes(): ByteArray {
        val value = size
        return byteArrayOf(
            (value ushr 24).toByte(),
            (value ushr 16).toByte(),
            (value ushr 8).toByte(),
            value.toByte()
        )
    }

    private fun Int.toIntBytes(): ByteArray {
        return byteArrayOf(
            (this ushr 24).toByte(),
            (this ushr 16).toByte(),
            (this ushr 8).toByte(),
            this.toByte()
        )
    }

    private fun Throwable.asException(): Exception = this as? Exception ?: Exception(message, this)

    companion object {
        private const val PROTOBUF_CONTENT_TYPE = "application/x-protobuf"
        private val PROTOBUF_CONTENT_TYPES = setOf(PROTOBUF_CONTENT_TYPE, "application/protobuf")
        private const val OCTET_STREAM_CONTENT_TYPE = "application/octet-stream"
        private const val RAW_FILE_RESPONSE_CHUNK_BYTES = 1024 * 1024
        private const val RAW_REQUEST_BODY_STREAM_BUFFER_BYTES = 64 * 1024
        private const val SHARE_STREAM_MAX_RANGE_BYTES = 64L * 1024L * 1024L
    }
}

private fun reasonPhrase(statusCode: Int): String = when (statusCode) {
    200 -> "OK"
    204 -> "No Content"
    400 -> "Bad Request"
    401 -> "Unauthorized"
    403 -> "Forbidden"
    404 -> "Not Found"
    405 -> "Method Not Allowed"
    415 -> "Unsupported Media Type"
    500 -> "Internal Server Error"
    else -> "Status"
}
