package com.folderspan.routes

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
import com.folderspan.security.DestinationOperation
import com.folderspan.security.ContainedDestination
import com.folderspan.security.NoFollowPolicy
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.platformDestinationContainment
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.security.readChunks
import com.folderspan.security.readRange
import com.folderspan.service.data.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import com.folderspan.service.http.client.httpsPortOrFallback
import com.folderspan.service.http.server.getLocalIpv4Set
import com.folderspan.service.http.tls.TrustedDeviceCertificateStore
import com.folderspan.service.path.DevicePathEntries
import com.folderspan.service.path.buildProtocolPathEntries
import com.folderspan.service.path.defaultDirectoryListLimiter
import com.folderspan.ui.state.file.FileShareStatus
import com.folderspan.ui.state.file.ShareDeviceToken
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Clock

private const val SHARE_PATH_LIST_MAX_CONCURRENT_REQUESTS = 24
private val sharePathListLimiter = defaultDirectoryListLimiter(
    maxConcurrency = SHARE_PATH_LIST_MAX_CONCURRENT_REQUESTS,
)

internal suspend fun RawHttpApiDispatcher.handleShare(request: RawHttpRequest): RawHttpResponse {
    requireProtobuf(request)?.let { return it }
    return when (request.path) {
        "/api/share/list" -> handleShareList(request)
        "/api/share/read-bytes" -> handleShareReadBytes(request)
        "/api/share/stream-file" -> handleShareStreamFile(request)
        "/api/share/archive-download" -> handleShareArchiveDownload(request)
        "/api/share/disconnect" -> handleShareDisconnect(request)
        "/api/share/heartbeat" -> handleShareHeartbeat(request)
        "/api/share/connect" -> handleShareConnect(request)
        else -> protobufFailure(404, EmptyDataException())
    }
}

internal suspend fun RawHttpApiDispatcher.handleShareList(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<ListRequest>()
    val token = request.authToken() ?: return shareFailure(AuthorityException("没有权限访问该路径"))
    val fingerprint = request.buildShareTokenFingerprint()
    val validation = runCatching {
        validateShareAndGetFiles(token, body.path, fingerprint)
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
    val children = runCatching {
        sharePathListLimiter.withPermit {
            revalidateSharedFileInfo(token, body.path, fingerprint, parent)
                .path
                .getFileAndFolder()
                .getOrThrow()
        }
    }.getOrElse { error ->
        return shareFailure(error.asException())
    }.filter { file -> validation.first || !file.isHidden }
    return protobuf(Result.success(buildChildShareEntries(parent, children)).toSerializableResult())
}

internal suspend fun RawHttpApiDispatcher.handleShareReadBytes(request: RawHttpRequest): RawHttpResponse {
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
        val fingerprint = request.buildShareTokenFingerprint()
        val fileInfo = runCatching {
            resolveSharedFileInfo(token, body.path, fingerprint)
        }.getOrElse { return@withTransferStatus shareFailure(it.asException(), transferStatusHeaders()) }
        if (fileInfo.isDirectory) return@withTransferStatus shareFailure(
            ParameterErrorException("不支持读取目录"),
            transferStatusHeaders()
        )
        if (body.endOffset > fileInfo.size) return@withTransferStatus shareFailure(
            ParameterErrorException("读取范围超过文件大小"),
            transferStatusHeaders()
        )
        val revalidatedFileInfo = runCatching {
            revalidateSharedFileInfo(token, body.path, fingerprint, fileInfo)
        }.getOrElse { return@withTransferStatus shareFailure(it.asException(), transferStatusHeaders()) }
        val data = withContext(Dispatchers.Default) {
            val secureDestination = resolveSharedReadDestination(token, body.path, fingerprint)
            if (secureDestination != null) {
                platformHandleBoundLocalPathAccess().readRange(
                    destination = secureDestination,
                    start = body.startOffset,
                    end = body.endOffset,
                )
            } else {
                FileUtils.readFileRange(revalidatedFileInfo.path, body.startOffset, body.endOffset)
            }
        }.getOrElse { error ->
            return@withTransferStatus shareFailure(
                (error as? Exception) ?: Exception(error.message, error),
                transferStatusHeaders()
            )
        }
        if (data.size.toLong() != requestSize) {
            return@withTransferStatus shareFailure(
                IllegalStateException("读取的数据长度与请求范围不匹配"),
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
            ?: return@withTransferStatus shareFailure(AuthorityException("没有权限访问该路径"), transferStatusHeaders())
        if (body.path.isBlank() || body.startOffset < 0L || body.endOffset < 0L || body.startOffset > body.endOffset) {
            return@withTransferStatus shareFailure(ParameterErrorException("读取参数无效"), transferStatusHeaders())
        }
        val requestSize = body.endOffset - body.startOffset
        if (requestSize > SHARE_STREAM_MAX_RANGE_BYTES) {
            return@withTransferStatus shareFailure(ParameterErrorException("单次流式读取过大"), transferStatusHeaders())
        }
        val fingerprint = request.buildShareTokenFingerprint()
        val fileInfo = runCatching {
            resolveSharedFileInfo(token, body.path, fingerprint)
        }.getOrElse { return@withTransferStatus shareFailure(it.asException(), transferStatusHeaders()) }
        if (fileInfo.isDirectory) return@withTransferStatus shareFailure(
            ParameterErrorException("不支持读取目录"),
            transferStatusHeaders()
        )
        if (body.endOffset > fileInfo.size) return@withTransferStatus shareFailure(
            ParameterErrorException("读取范围超过文件大小"),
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
            val revalidatedFileInfo = revalidateSharedFileInfo(token, body.path, fingerprint, fileInfo)
            var bytesWritten = 0L
            val secureDestination = resolveSharedReadDestination(token, body.path, fingerprint)
            val chunks = if (secureDestination != null) {
                platformHandleBoundLocalPathAccess().readChunks(
                    destination = secureDestination,
                    start = body.startOffset,
                    end = body.endOffset,
                    chunkSize = RAW_FILE_RESPONSE_CHUNK_BYTES,
                )
            } else {
                FileUtils.readFileRangeChunks(
                    path = revalidatedFileInfo.path,
                    start = body.startOffset,
                    end = body.endOffset,
                    chunkSize = RAW_FILE_RESPONSE_CHUNK_BYTES.toLong(),
                )
            }
            chunks.collect { chunkResult ->
                val (offset, data) = chunkResult.getOrElse { error -> throw error }
                if (offset != body.startOffset + bytesWritten) throw Exception("读取范围偏移不连续")
                write(data)
                bytesWritten += data.size
            }
            if (bytesWritten != requestSize) throw Exception("读取的数据长度与请求范围不匹配")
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
    return fileShareState.shareToDevices[deviceToken.deviceId]
        ?: throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
}

internal fun RawHttpApiDispatcher.validateShareSession(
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

internal suspend fun RawHttpApiDispatcher.validatePathAndCheckHiddenFileAccess(
    relativePath: String,
    parentFile: FileSimpleInfo,
    accessPermission: Pair<Boolean, Any>,
): FileSimpleInfo = withContext(Dispatchers.Default) {
    val normalizedRelativePath = if (relativePath.startsWith("/")) relativePath else "/$relativePath"
    if (parentFile.path.startsWith("content://") && !parentFile.isDirectory) {
        if (normalizedRelativePath != "/${parentFile.name}") throw EmptyDataException()
        val fileInfo = FileUtils.getFile(parentFile.path).getOrNull() ?: throw EmptyDataException()
        if (!accessPermission.first && fileInfo.isHidden) throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
        return@withContext fileInfo
    }
    val pathSegments = resolveSafeShareRelativeSegments(normalizedRelativePath, parentFile.name)
    val absolutePath = resolveContainedSharedReadPath(parentFile, pathSegments)
    val fileInfo = FileUtils.getFile(absolutePath).getOrNull() ?: throw EmptyDataException()
    if (!accessPermission.first && fileInfo.isHidden) throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
    for (index in pathSegments.indices) {
        val intermediatePathToCheck = buildSafeSharePath(parentFile.path, pathSegments.subList(0, index + 1))
        val intermediateFileInfo = FileUtils.getFile(intermediatePathToCheck).getOrNull()
        if (
            intermediateFileInfo != null &&
            !accessPermission.first &&
            intermediateFileInfo.isHidden
        ) {
            throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
        }
    }
    fileInfo
}

private suspend fun resolveContainedSharedReadPath(
    rootFile: FileSimpleInfo,
    relativeSegments: List<String>,
): String {
    if (rootFile.path.startsWith("content://", ignoreCase = true)) {
        return buildSafeSharePath(rootFile.path, relativeSegments)
    }
    return resolveContainedSharedReadDestination(rootFile, relativeSegments).targetPath
}

private suspend fun resolveContainedSharedReadDestination(
    rootFile: FileSimpleInfo,
    relativeSegments: List<String>,
): ContainedDestination {
    val authorizedRoot: String
    val containedRelativePath: UntrustedRelativePath
    if (rootFile.isDirectory) {
        authorizedRoot = rootFile.path
        containedRelativePath = UntrustedRelativePath.fromSegments(relativeSegments)
    } else {
        if (relativeSegments.isNotEmpty()) {
            throw SecurityBoundaryException(
                "DESTINATION_ESCAPE",
                "Shared file root cannot have child paths",
            )
        }
        val (parentPath, fileName) = splitSharedFileParentAndName(rootFile.path)
        authorizedRoot = parentPath
        containedRelativePath = UntrustedRelativePath.fromSegments(listOf(fileName))
    }
    return platformDestinationContainment().resolve(
        authorizedRoot = authorizedRoot,
        relativePath = containedRelativePath,
        operation = DestinationOperation.Read,
        noFollowPolicy = NoFollowPolicy.Required,
    ).getOrThrow()
}

private suspend fun RawHttpApiDispatcher.resolveSharedReadDestination(
    token: String,
    requestPath: String,
    fingerprint: ShareTokenFingerprint,
): ContainedDestination? {
    val validationResult = validateShareAndGetFiles(token, requestPath, fingerprint)
    val root = validationResult.second
        .filter { file -> validationResult.first || !file.isHidden }
        .find { item -> requestPath.matchesShareRoot(item.name) }
        ?: throw EmptyDataException()
    if (root.path.startsWith("content://", ignoreCase = true)) return null
    val segments = resolveSafeShareRelativeSegments(requestPath, root.name)
    return resolveContainedSharedReadDestination(root, segments)
}

private fun splitSharedFileParentAndName(path: String): Pair<String, String> {
    if (path.isBlank()) {
        throw SecurityBoundaryException("EMPTY_PATH", "Shared file path is empty")
    }
    val normalized = path.trimEnd('/', '\\')
    val separatorIndex = maxOf(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'))
    if (separatorIndex < 0 || separatorIndex == normalized.lastIndex) {
        throw SecurityBoundaryException(
            "INVALID_AUTHORIZED_ROOT",
            "Shared file must have an existing parent directory",
        )
    }
    val parentPath = when {
        separatorIndex == 0 -> normalized.substring(0, 1)
        separatorIndex == 2 && normalized.getOrNull(1) == ':' -> normalized.substring(0, 3)
        else -> normalized.substring(0, separatorIndex)
    }
    return parentPath to normalized.substring(separatorIndex + 1)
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

internal suspend fun RawHttpApiDispatcher.revalidateSharedFileInfo(
    token: String,
    requestPath: String,
    fingerprint: ShareTokenFingerprint,
    expected: FileSimpleInfo,
): FileSimpleInfo {
    val current = resolveSharedFileInfo(token, requestPath, fingerprint)
    if (
        current.isDirectory != expected.isDirectory ||
        current.path != expected.path ||
        (!current.isDirectory && current.size != expected.size)
    ) {
        throw ParameterErrorException("共享文件在读取前已变化")
    }
    return current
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
        throw ParameterErrorException("共享路径无效")
    }
    return relativeSegments
}

internal fun buildSafeSharePath(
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

internal fun RawHttpApiDispatcher.handleShareDisconnect(request: RawHttpRequest): RawHttpResponse {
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

internal suspend fun RawHttpApiDispatcher.handleShareHeartbeat(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<ShareRequestPollRequest>()
    if (!body.checkOnly && !body.connectNonce.isValidShareConnectNonce()) {
        return protobuf(
            ShareRequestPollResponse(
                status = FileShareStatus.ERROR,
                message = "无效的分享连接请求",
            )
        )
    }
    val socketDevice = resolveShareCallbackDevice(
        advertisedDevice = body.device,
        remoteHost = request.remoteHost,
        localHosts = getLocalIpv4Set(),
    ).withCopy(shareConnectNonce = body.connectNonce)
    if (body.checkOnly) {
        val isConnected = deviceState.shares.any { item -> item.id == socketDevice.id }
        return protobuf(
            ShareRequestPollResponse(
                status = if (isConnected) FileShareStatus.COMPLETED else FileShareStatus.ERROR,
                message = if (isConnected) "已连接" else "未连接"
            )
        )
    }
    if (!deviceState.rememberShareRequestDevice(socketDevice, body.connectNonce)) {
        return protobuf(
            ShareRequestPollResponse(
                status = FileShareStatus.ERROR,
                message = "该设备已有其他待处理分享请求",
            )
        )
    }
    val deviceReceiveShare = database.deviceReceiveShareQueries.selectById(socketDevice.id).executeAsOneOrNullAwait()
    val allowUnknownShare = settings.getBoolean(SettingsUtils.KEY_EASY_FILE_SHARE_ALLOW_DEVICE_SHARE, true)
    if (!allowUnknownShare && deviceReceiveShare == null) {
        deviceState.removeShareRequest(socketDevice.id)
        return protobuf(ShareRequestPollResponse(FileShareStatus.REJECTED, "对方已关闭陌生设备连接"))
    }
    val storedConnectionType = deviceReceiveShare?.connectionType ?: WAITING
    val effectiveConnectionType = if (
        storedConnectionType == AUTO_CONNECT &&
        (!TrustedDeviceCertificateStore.has(socketDevice.id) ||
            !TrustedDeviceCertificateStore.verify(socketDevice.id, socketDevice.tlsFingerprintSha256))
    ) {
        LogKit.w("自动接收设备缺少已登记证书或指纹不匹配，已降级为人工审批: id=${socketDevice.id}")
        WAITING
    } else {
        storedConnectionType
    }
    when (effectiveConnectionType) {
        AUTO_CONNECT -> {
            deviceState.removeShareRequest(socketDevice.id)
            deviceState.connectShare(socketDevice, DeviceShareRequestAction.AutoSave)
            return protobuf(ShareRequestPollResponse(FileShareStatus.COMPLETED, ""))
        }

        PERMANENTLY_BANNED -> {
            deviceState.removeShareRequest(socketDevice.id)
            return protobuf(ShareRequestPollResponse(FileShareStatus.REJECTED, "对方拒绝接收"))
        }
        else -> Unit
    }
    val connectionResult = deviceState.consumeShareConnectionResult(socketDevice.id)
    if (connectionResult != null) {
        deviceState.removeShareRequest(socketDevice.id)
        return protobuf(ShareRequestPollResponse(connectionResult.status, connectionResult.message))
    }
    if (deviceState.shares.any { item -> item.id == socketDevice.id }) {
        deviceState.removeShareRequest(socketDevice.id)
        return protobuf(ShareRequestPollResponse(FileShareStatus.COMPLETED, "已连接"))
    }
    if (!deviceState.shareRequest.containsKey(socketDevice.id)) {
        deviceState.updateShareRequest(
            deviceId = socketDevice.id,
            connectionType = WAITING,
            requestedAt = Clock.System.now().toEpochMilliseconds(),
            deviceName = socketDevice.name,
            requestInstanceId = body.connectNonce,
        )
    }
    return protobuf(ShareRequestPollResponse(FileShareStatus.WAITING, "等待对方同意"))
}

internal fun String.isValidShareConnectNonce(): Boolean {
    return length == 32 && all { character -> character.isLetterOrDigit() }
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
    return if (deviceState.consumeAllowedDeviceShareConnection(device, body.shareNonce)) {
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
