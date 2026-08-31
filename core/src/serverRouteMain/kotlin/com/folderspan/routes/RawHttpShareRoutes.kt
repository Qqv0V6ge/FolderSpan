package com.folderspan.routes

import com.folderspan.utils.FileAccessPermission
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceConnectType.*
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.exception.ParameterErrorException
import com.folderspan.extensions.getFileAndFolder
import com.folderspan.extensions.parsePath
import com.folderspan.extensions.randomString
import com.folderspan.notification.DeviceShareRequestAction
import com.folderspan.service.data.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import com.folderspan.service.http.client.httpsPortOrFallback
import com.folderspan.service.http.server.getLocalIpv4Set
import com.folderspan.service.path.DevicePathEntries
import com.folderspan.service.path.buildProtocolPathEntries
import com.folderspan.service.path.defaultDirectoryListLimiter
import com.folderspan.ui.state.file.FileShareStatus
import com.folderspan.ui.state.file.ShareDeviceToken
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import strings.AppStrings
import kotlin.time.Clock

private const val SHARE_PATH_LIST_MAX_CONCURRENT_REQUESTS = 24
private val sharePathListLimiter = defaultDirectoryListLimiter(
    maxConcurrency = SHARE_PATH_LIST_MAX_CONCURRENT_REQUESTS,
)

internal suspend fun RawHttpApiDispatcher.handleShare(request: RawHttpRequest): RawHttpResponse {
    requireProtobuf(request, allowOctetStream = request.path == "/api/share/stream-upload")?.let { return it }
    return when (request.path) {
        "/api/share/list" -> handleShareList(request)
        "/api/share/read-bytes" -> handleShareReadBytes(request)
        "/api/share/stream-file" -> handleShareStreamFile(request)
        "/api/share/archive-download" -> handleShareArchiveDownload(request)
        "/api/share/create-folder" -> handleShareCreateFolders(request)
        "/api/share/create-file" -> handleShareCreateFiles(request)
        "/api/share/rename" -> handleShareRenames(request)
        "/api/share/delete" -> handleShareDeletes(request)
        "/api/share/stream-upload" -> handleShareStreamUpload(request)
        "/api/share/stream-upload-cancel" -> handleShareStreamUploadCancel(request)
        "/api/share/disconnect" -> handleShareDisconnect(request)
        "/api/share/heartbeat" -> handleShareHeartbeat(request)
        "/api/share/connect" -> handleShareConnect(request)
        else -> protobufFailure(404, EmptyDataException())
    }
}

internal suspend fun RawHttpApiDispatcher.handleShareList(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<ListRequest>()
    val token = request.authToken() ?: return shareFailure(AuthorityException(AppStrings.error_path_access_denied))
    val validation = runCatching {
        validateShareAndGetFiles(token, body.path, request.buildShareTokenFingerprint())
    }.getOrElse { return shareFailure(it.asException()) }
    val fileSimpleInfoList = validation.second
        .filter { file -> validation.first || !file.isHidden }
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
    val children = sharePathListLimiter.withPermit {
        parent.path.getFileAndFolder(FileAccessPermission.Allowed)
    }.getOrElse { error ->
        return shareFailure((error as? Exception) ?: EmptyDataException())
    }.filter { file -> validation.first || !file.isHidden }
    return protobuf(Result.success(buildChildShareEntries(parent, children)).toSerializableResult())
}

internal suspend fun RawHttpApiDispatcher.handleShareReadBytes(request: RawHttpRequest): RawHttpResponse {
    return withTransferStatus {
        val body = request.decodeProtobuf<ReadBytesRequest>()
        val token = request.authToken()
            ?: return@withTransferStatus shareFailure(
                AuthorityException(AppStrings.error_path_access_denied),
                transferStatusHeaders()
            )
        if (body.startOffset < 0L || body.endOffset < 0L || body.path.isEmpty() || body.startOffset > body.endOffset) {
            return@withTransferStatus shareFailure(ParameterErrorException(AppStrings.ui_read_the_parameter_invalid), transferStatusHeaders())
        }
        val requestSize = body.endOffset - body.startOffset
        if (requestSize > MAX_LENGTH.toLong()) {
            return@withTransferStatus shareFailure(ParameterErrorException(AppStrings.ui_single_read_of_large_data), transferStatusHeaders())
        }
        val fileInfo = runCatching {
            resolveSharedFileInfo(token, body.path, request.buildShareTokenFingerprint())
        }.getOrElse { return@withTransferStatus shareFailure(it.asException(), transferStatusHeaders()) }
        if (fileInfo.isDirectory) return@withTransferStatus shareFailure(
            ParameterErrorException(AppStrings.ui_not_supported_reading_directories),
            transferStatusHeaders()
        )
        if (body.endOffset > fileInfo.size) return@withTransferStatus shareFailure(
            ParameterErrorException(AppStrings.ui_read_the_range_beyond_the_file_size),
            transferStatusHeaders()
        )
        val data = withContext(Dispatchers.Default) {
            FileUtils.readFileRange(FileAccessPermission.Allowed, fileInfo.path, body.startOffset, body.endOffset)
        }.getOrElse { error ->
            return@withTransferStatus shareFailure(
                (error as? Exception) ?: Exception(error.message, error),
                transferStatusHeaders()
            )
        }
        if (data.size.toLong() != requestSize) {
            return@withTransferStatus shareFailure(
                IllegalStateException(AppStrings.ui_length_of_the_read_data_does_not_match_the_request_range),
                transferStatusHeaders()
            )
        }
        val headers = commonHeaders() + transferStatusHeaders() + mapOf(
            "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
            "Cache-Control" to "no-cache"
        )
        rawBytes(data, OCTET_STREAM_CONTENT_TYPE, headers)
    }
}

internal suspend fun RawHttpApiDispatcher.handleShareStreamFile(request: RawHttpRequest): RawHttpResponse {
    return withTransferStatus {
        val body = request.decodeProtobuf<ShareStreamFileRequest>()
        val token = request.authToken()
            ?: return@withTransferStatus shareFailure(
                AuthorityException(AppStrings.error_path_access_denied),
                transferStatusHeaders(),
            )
        if (body.path.isBlank() || body.startOffset < 0L || body.endOffset < 0L || body.startOffset > body.endOffset) {
            return@withTransferStatus shareFailure(ParameterErrorException(AppStrings.ui_read_the_parameter_invalid), transferStatusHeaders())
        }
        val requestSize = body.endOffset - body.startOffset
        if (requestSize > SHARE_STREAM_MAX_RANGE_BYTES) {
            return@withTransferStatus shareFailure(ParameterErrorException(AppStrings.ui_single_batch_read_of_large_data), transferStatusHeaders())
        }
        val fileInfo = runCatching {
            resolveSharedFileInfo(token, body.path, request.buildShareTokenFingerprint())
        }.getOrElse { return@withTransferStatus shareFailure(it.asException(), transferStatusHeaders()) }
        if (fileInfo.isDirectory) return@withTransferStatus shareFailure(
            ParameterErrorException(AppStrings.ui_not_supported_reading_directories),
            transferStatusHeaders()
        )
        if (body.endOffset > fileInfo.size) return@withTransferStatus shareFailure(
            ParameterErrorException(AppStrings.ui_read_the_range_beyond_the_file_size),
            transferStatusHeaders()
        )
        val headers = commonHeaders() + transferStatusHeaders() + mapOf(
            "Content-Type" to OCTET_STREAM_CONTENT_TYPE,
            "Cache-Control" to "no-cache"
        )
        if (requestSize == 0L) {
            return@withTransferStatus rawBytes(byteArrayOf(), OCTET_STREAM_CONTENT_TYPE, headers)
        }
        RawHttpResponse.stream(200, headers, contentLength = requestSize) {
            var bytesWritten = 0L
            FileUtils.readFileRangeChunks(FileAccessPermission.Allowed,
                path = fileInfo.path,
                start = body.startOffset,
                end = body.endOffset,
                chunkSize = RAW_FILE_RESPONSE_CHUNK_BYTES.toLong()
            ).collect { chunkResult ->
                val (offset, data) = chunkResult.getOrElse { error -> throw error }
                if (offset != body.startOffset + bytesWritten) throw Exception(AppStrings.ui_read_range_offset_discontinuous)
                write(data)
                bytesWritten += data.size
            }
            if (bytesWritten != requestSize) throw Exception(AppStrings.ui_length_of_the_read_data_does_not_match_the_request_range)
        }
    }
}

internal fun RawHttpApiDispatcher.buildRootShareEntries(files: List<FileSimpleInfo>): DevicePathEntries {
    return buildProtocolPathEntries(
        localProtocol = FileProtocol.Share,
        localDeviceId = settings.getString(SettingsUtils.KEY_DEVICE_ID, ""),
        fileSimpleInfos = files,
    ) { fileSimpleInfo ->
        fileSimpleInfo.name
    }
}

internal fun RawHttpApiDispatcher.buildChildShareEntries(
    parent: FileSimpleInfo,
    children: List<FileSimpleInfo>,
): DevicePathEntries {
    return buildProtocolPathEntries(
        localProtocol = FileProtocol.Share,
        localDeviceId = settings.getString(SettingsUtils.KEY_DEVICE_ID, ""),
        fileSimpleInfos = children,
    ) { fileSimpleInfo ->
        fileSimpleInfo.path.replace(parent.path, "")
    }
}

internal fun RawHttpApiDispatcher.validateShareAndGetFiles(
    token: String,
    path: String,
    fingerprint: ShareTokenFingerprint,
): Pair<Boolean, List<FileSimpleInfo>> {
    val deviceToken = validateShareSession(token, path, fingerprint)
    if (!fileShareState.resolveDeviceShareCapabilities(deviceToken.deviceId).normalized().read) {
        throw AuthorityException(AppStrings.ui_shared_conversation_cannot_read)
    }
    return fileShareState.shareToDevices[deviceToken.deviceId]
        ?: throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
}

internal fun RawHttpApiDispatcher.validateShareSession(
    token: String,
    path: String,
    fingerprint: ShareTokenFingerprint,
): ShareDeviceToken {
    val deviceToken = fileShareState.deviceToken[token]
        ?: throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    if (!deviceToken.fingerprint.matches(fingerprint)) {
        fileShareState.deviceToken.remove(token)
        fileShareState.shareToDevices.remove(deviceToken.deviceId)
        fileShareState.clearDeviceShareCapabilities(deviceToken.deviceId)
        throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    }
    if (!fileShareState.shareToDevices.containsKey(deviceToken.deviceId)) {
        throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    }
    if (path.isEmpty()) throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    return deviceToken
}

internal suspend fun RawHttpApiDispatcher.validatePathAndCheckHiddenFileAccess(
    relativePath: String,
    parentFile: FileSimpleInfo,
    accessPermission: Pair<Boolean, Any>,
): FileSimpleInfo = withContext(Dispatchers.Default) {
    val normalizedRelativePath = if (relativePath.startsWith("/")) relativePath else "/$relativePath"
    if (parentFile.path.startsWith("content://") && !parentFile.isDirectory) {
        if (normalizedRelativePath != "/${parentFile.name}") throw EmptyDataException()
        val fileInfo = FileUtils.getFile(FileAccessPermission.Allowed, parentFile.path).getOrNull() ?: throw EmptyDataException()
        if (!accessPermission.first && fileInfo.isHidden) throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
        return@withContext fileInfo
    }
    val pathSegments = resolveSafeShareRelativeSegments(normalizedRelativePath, parentFile.name)
    val absolutePath = buildValidatedLocalSharePath(parentFile.path, pathSegments)
    val fileInfo = FileUtils.getFile(FileAccessPermission.Allowed, absolutePath).getOrNull() ?: throw EmptyDataException()
    if (!fileInfo.isSymbolicLinkKnown || fileInfo.isSymbolicLink) {
        throw AuthorityException(AppStrings.ui_shared_path_cannot_pass_through_symbolic_links)
    }
    if (!accessPermission.first && fileInfo.isHidden) throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    for (index in pathSegments.indices) {
        val intermediatePathToCheck = buildSafeSharePath(parentFile.path, pathSegments.subList(0, index + 1))
        val intermediateFileInfo = FileUtils.getFile(FileAccessPermission.Allowed, intermediatePathToCheck).getOrNull()
        if (intermediateFileInfo == null || !intermediateFileInfo.isSymbolicLinkKnown || intermediateFileInfo.isSymbolicLink) {
            throw AuthorityException(AppStrings.ui_shared_path_cannot_pass_through_symbolic_links)
        }
        if (
            !accessPermission.first &&
            intermediateFileInfo.isHidden
        ) {
            throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
        }
    }
    fileInfo
}

internal suspend fun RawHttpApiDispatcher.resolveSharedFileInfo(
    token: String,
    requestPath: String,
    fingerprint: ShareTokenFingerprint,
): FileSimpleInfo {
    val validationResult = validateShareAndGetFiles(token, requestPath, fingerprint)
    val fileSimpleInfoList = validationResult.second.filter { file -> validationResult.first || !file.isHidden }
    val rootFileSimpleInfo = fileSimpleInfoList.find { item -> requestPath.matchesShareRoot(item.name) }
        ?: throw EmptyDataException()
    return validatePathAndCheckHiddenFileAccess(requestPath, rootFileSimpleInfo, validationResult)
}

private fun String.matchesShareRoot(rootName: String): Boolean {
    val normalized = if (startsWith("/")) this else "/$this"
    val rootPath = "/$rootName"
    return normalized == rootPath || normalized.startsWith("$rootPath/")
}

internal fun resolveSafeShareRelativeSegments(
    requestPath: String,
    rootName: String,
): List<String> {
    val segments = requestPath.parsePath()
    if (segments.firstOrNull() != rootName) {
        throw EmptyDataException()
    }
    val relativeSegments = segments.drop(1)
    if (!relativeSegments.isSafeShareRelativeSegments()) {
        throw ParameterErrorException(AppStrings.ui_shared_path_invalid)
    }
    return relativeSegments
}

internal fun buildSafeSharePath(
    rootPath: String,
    relativeSegments: List<String>,
): String {
    if (!relativeSegments.isSafeShareRelativeSegments()) {
        throw ParameterErrorException(AppStrings.ui_shared_path_invalid)
    }
    if (relativeSegments.isEmpty()) return rootPath
    val separator = PathUtils.getPathSeparator()
    return rootPath.trimEnd('/', '\\') + separator + relativeSegments.joinToString(separator)
}

internal fun buildValidatedLocalSharePath(
    rootPath: String,
    relativeSegments: List<String>,
): String {
    val targetPath = buildSafeSharePath(rootPath, relativeSegments)
    if (!PathUtils.isPathWithinRoot(FileAccessPermission.Allowed, rootPath, targetPath, allowNonExistentLeaf = false)) {
        throw AuthorityException(AppStrings.ui_shared_path_cannot_pass_through_symbolic_links)
    }
    return targetPath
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

internal fun RawHttpApiDispatcher.handleShareDisconnect(request: RawHttpRequest): RawHttpResponse {
    request.decodeProtobuf<EmptyRequest>()
    val token = request.authToken() ?: return shareFailure(AuthorityException(AppStrings.error_path_access_denied))
    val deviceToken = fileShareState.deviceToken[token]
        ?: return shareFailure(AuthorityException(AppStrings.error_path_access_denied))
    if (!deviceToken.fingerprint.matches(request.buildShareTokenFingerprint())) {
        fileShareState.deviceToken.remove(token)
        fileShareState.shareToDevices.remove(deviceToken.deviceId)
        fileShareState.clearDeviceShareCapabilities(deviceToken.deviceId)
        return shareFailure(AuthorityException(AppStrings.error_path_access_denied))
    }
    deviceState.markShareDisconnected(deviceToken.deviceId)
    return protobuf(Result.success(true).toSerializableResult())
}

internal suspend fun RawHttpApiDispatcher.handleShareHeartbeat(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<ShareRequestPollRequest>()
    val socketDevice = resolveShareCallbackDevice(
        advertisedDevice = body.device,
        remoteHost = request.remoteHost,
        localHosts = getLocalIpv4Set(),
    ).withCopy(shareConnectNonce = body.connectNonce)
    deviceState.rememberShareRequestDevice(socketDevice, body.connectNonce)
    if (body.checkOnly) {
        val connectionResult = deviceState.consumeShareConnectionResult(socketDevice.id)
        if (connectionResult != null) {
            return protobuf(ShareRequestPollResponse(connectionResult.status, connectionResult.message))
        }
        val isConnected = deviceState.hasActiveDeviceConnection(socketDevice.id)
        return protobuf(
            ShareRequestPollResponse(
                status = if (isConnected) FileShareStatus.COMPLETED else FileShareStatus.ERROR,
                message = if (isConnected) AppStrings.ui_connected else AppStrings.ui_not_connected
            )
        )
    }
    val deviceReceiveShare = database.deviceReceiveShareQueries.selectById(socketDevice.id).executeAsOneOrNullAwait()
    val allowUnknownShare = settings.getBoolean(SettingsUtils.KEY_EASY_FILE_SHARE_ALLOW_DEVICE_SHARE, true)
    if (!allowUnknownShare && deviceReceiveShare == null) {
        deviceState.removeShareRequest(socketDevice.id)
        return protobuf(ShareRequestPollResponse(FileShareStatus.REJECTED, AppStrings.ui_the_device_has_been_disconnected_from_the_unknown_device))
    }
    when (deviceReceiveShare?.connectionType ?: WAITING) {
        AUTO_CONNECT -> {
            deviceState.connectShare(socketDevice, DeviceShareRequestAction.AutoSave)
            return protobuf(ShareRequestPollResponse(FileShareStatus.COMPLETED, ""))
        }

        PERMANENTLY_BANNED -> {
            return protobuf(ShareRequestPollResponse(FileShareStatus.REJECTED, AppStrings.ui_other_party_refused_receive))
        }
        else -> Unit
    }
    val connectionResult = deviceState.consumeShareConnectionResult(socketDevice.id)
    if (connectionResult != null) {
        return protobuf(ShareRequestPollResponse(connectionResult.status, connectionResult.message))
    }
    if (deviceState.shares.any { item -> item.id == socketDevice.id }) {
        return protobuf(ShareRequestPollResponse(FileShareStatus.COMPLETED, AppStrings.ui_connected))
    }
    if (!deviceState.shareRequest.containsKey(socketDevice.id)) {
        deviceState.updateShareRequest(
            deviceId = socketDevice.id,
            connectionType = WAITING,
            requestedAt = Clock.System.now().toEpochMilliseconds(),
            deviceName = socketDevice.name
        )
    }
    return protobuf(ShareRequestPollResponse(FileShareStatus.WAITING, AppStrings.ui_wait_for_the_other_partys_agreement))
}

internal fun resolveShareCallbackDevice(
    advertisedDevice: SocketDevice,
    remoteHost: String?,
    localHosts: Set<String>,
): SocketDevice {
    return advertisedDevice.withCopy(
        host = resolveShareCallbackHost(
            advertisedHost = advertisedDevice.host,
            remoteHost = remoteHost,
            localHosts = localHosts,
        ),
        httpsPort = advertisedDevice.httpsPortOrFallback(),
    )
}

internal fun resolveShareCallbackHost(
    advertisedHost: String,
    remoteHost: String?,
    localHosts: Set<String>,
): String {
    val advertised = advertisedHost.trim()
    val remote = remoteHost?.trim().orEmpty()
    val normalizedLocalHosts = localHosts
        .mapTo(mutableSetOf()) { host -> host.normalizedShareHost() }
    val advertisedPointsToReceiver = advertised.isLocalShareHost(normalizedLocalHosts)
    val remotePointsToReceiver = remote.isLocalShareHost(normalizedLocalHosts)
    return if (advertisedPointsToReceiver && remote.isNotBlank() && !remotePointsToReceiver) {
        remote
    } else {
        advertised
    }
}

private fun String.isLocalShareHost(normalizedLocalHosts: Set<String>): Boolean {
    val normalized = normalizedShareHost()
    return normalized in normalizedLocalHosts ||
        normalized == "localhost" ||
        normalized.endsWith(".localhost") ||
        normalized == "0.0.0.0" ||
        normalized == "::" ||
        normalized == "::1" ||
        normalized == "0:0:0:0:0:0:0:0" ||
        normalized == "0:0:0:0:0:0:0:1" ||
        normalized.startsWith("127.")
}

private fun String.normalizedShareHost(): String {
    return trim()
        .removePrefix("[")
        .removeSuffix("]")
        .lowercase()
}

internal fun RawHttpApiDispatcher.handleShareConnect(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<DeviceConnectRequest>()
    val device = body.device
    return if (deviceState.consumeAllowedDeviceShareConnection(device, body.shareNonce) != null) {
        val token = 32.randomString()
        fileShareState.deviceToken[token] = ShareDeviceToken(
            deviceId = device.id,
            fingerprint = request.buildShareTokenFingerprint()
        )
        protobuf(
            ShareConnectResponse(
                connectType = APPROVED,
                token = token,
                capabilities = fileShareState.resolveDeviceShareCapabilities(device.id),
            )
        )
    } else {
        protobuf(ShareConnectResponse(REJECTED, ""))
    }
}

internal fun shareFailure(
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
