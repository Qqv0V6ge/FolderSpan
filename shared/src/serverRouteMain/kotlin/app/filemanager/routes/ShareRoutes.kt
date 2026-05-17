package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.extensions.replaceLast
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.plugins.*
import app.filemanager.service.data.*
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.transfer.HttpFileTransferStatusProvider
import app.filemanager.ui.state.file.*
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val SHARE_READ_RESPONSE_CHUNK_BYTES = 1024 * 1024
private val SHARE_STREAM_RESPONSE_CHUNK_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_BUFFER_BYTES
private val SHARE_STREAM_MAX_RANGE_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES
private const val SHARE_RESOLVED_FILE_CACHE_TTL_MS = 15_000L
private const val SHARE_RESOLVED_FILE_CACHE_MAX_ENTRIES = 2048

private data class ResolvedShareFileCacheKey(
    val token: String,
    val requestPath: String,
    val clientIp: String?,
    val userAgent: String?,
)

private data class ResolvedShareFileCacheEntry(
    val fileInfo: FileSimpleInfo,
    val expiresAtMillis: Long,
)

@OptIn(ExperimentalSerializationApi::class, ExperimentalTime::class)
fun Route.shareRoutes(): KoinComponent {
    return object : KoinComponent {
        private val settings = createSettings()
        private val database: FileManagerDatabase by inject()
        private val fileState: FileState by inject()
        private val deviceState: DeviceState by inject()
        private val fileShareState: FileShareState by inject()
        private val resolvedFileCacheMutex = Mutex()
        private val resolvedFileCache = mutableMapOf<ResolvedShareFileCacheKey, ResolvedShareFileCacheEntry>()

        init {
            route("/api/share") {
                install(ProtobufRequest)

                post("/list") {
                    try {
                        val request = call.receiveProtobuf<ListRequest>()
                        LogKit.i("共享列表请求: path=${request.path}")
                        val token = call.getAuthToken()
                            ?: return@post call.respondShareFailure(AuthorityException("没有权限访问该路径"))
                        val validationResult: Pair<Boolean, List<FileSimpleInfo>>
                        try {
                            validationResult = validateShareAndGetFiles(
                                token,
                                request.path,
                                call.buildShareTokenFingerprint()
                            )
                        } catch (e: Exception) {
                            return@post call.respondShareFailure(e)
                        }

                        val fileSimpleInfoList = validationResult.second
                            .filter { file -> if (validationResult.first) true else !file.isHidden }

                        if (request.path == "/") {
                            LogKit.d("共享列表成功: 根路径")
                            call.respondProtobuf(Result.success(mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
                                fileSimpleInfoList
                                    .forEach { fileSimpleInfo ->
                                        val key = if (
                                            fileSimpleInfo.protocol == FileProtocol.Local
                                        )
                                            Pair(FileProtocol.Share, settings.getString("deviceId", ""))
                                        else
                                            Pair(fileSimpleInfo.protocol, fileSimpleInfo.protocolId)

                                        val simpleInfo = fileSimpleInfo.withCopy(
                                            path = fileSimpleInfo.name,
                                            protocol = FileProtocol.Local,
                                            protocolId = ""
                                        )

                                        if (!containsKey(key)) {
                                            put(key, mutableListOf(simpleInfo))
                                        } else {
                                            get(key)?.add(simpleInfo)
                                        }
                                    }
                            }).toSerializableResult())
                            return@post
                        }

                        // 检查路径中的每个段落，判断是否包含隐藏文件
                        val parentFileSimpleInfo: FileSimpleInfo
                        try {
                            parentFileSimpleInfo = validatePathAndCheckHiddenFileAccess(
                                request.path,
                                fileSimpleInfoList.find { item -> request.path.indexOf("/${item.name}") == 0 }
                                    ?: return@post call.respondShareFailure(EmptyDataException()),
                                validationResult,
                            )
                        } catch (e: Exception) {
                            return@post call.respondShareFailure(e)
                        }

                        val fileAndFolder = parentFileSimpleInfo.path.getFileAndFolder()
                        if (fileAndFolder.isFailure) {
                            val exceptionOrNull = fileAndFolder.exceptionOrNull() as? Exception
                                ?: EmptyDataException()
                            return@post call.respondShareFailure(exceptionOrNull)
                        }

                        val children = fileAndFolder.getOrNull()
                            ?.filter { file -> if (validationResult.first) true else !file.isHidden }
                            .orEmpty()

                        return@post call.respondProtobuf(Result.success(mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
                            children.forEach { fileSimpleInfo ->
                                val key = if (
                                    fileSimpleInfo.protocol == FileProtocol.Local
                                )
                                    Pair(FileProtocol.Share, settings.getString("deviceId", ""))
                                else
                                    Pair(fileSimpleInfo.protocol, fileSimpleInfo.protocolId)


                                val simpleInfo = fileSimpleInfo.apply {
                                    this.path = this.path.replace(parentFileSimpleInfo.path, "")
                                    this.protocol = FileProtocol.Local
                                    this.protocolId = ""
                                }
                                if (!containsKey(key)) {
                                    put(key, mutableListOf(simpleInfo))
                                } else {
                                    get(key)?.add(simpleInfo)
                                }
                            }
                        }).toSerializableResult())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LogKit.e("共享列表异常: ${e.message}", e)
                        call.respondShareFailure(e)
                    }
                }

                post("/read-bytes") {
                    HttpFileTransferStatusProvider.trackRequest {
                        try {
                            val request = call.receiveProtobuf<ReadBytesRequest>()
                            val token = call.getAuthToken()
                                ?: return@trackRequest call.respondShareFailure(
                                    AuthorityException("没有权限访问该路径"),
                                    HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
                                )

                            if (request.startOffset < 0L || request.endOffset < 0L || request.path.isEmpty() || request.startOffset > request.endOffset) {
                                LogKit.w("共享读取范围失败：参数无效")
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("读取参数无效"),
                                    HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
                                )
                            }

                            val maxBlockSize = HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH.toLong()
                            val requestSize = request.endOffset - request.startOffset
                            if (requestSize > maxBlockSize) {
                                LogKit.w("共享读取范围失败：单次读取过大")
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("单次读取数据过大，最大支持 ${maxBlockSize / 1024}KB"),
                                    HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
                                )
                            }

                            val fileSimpleInfo = try {
                                resolveSharedFileInfoCached(
                                    token = token,
                                    requestPath = request.path,
                                    fingerprint = call.buildShareTokenFingerprint()
                                )
                            } catch (e: Exception) {
                                return@trackRequest call.respondShareFailure(
                                    e,
                                    HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
                                )
                            }

                            if (fileSimpleInfo.isDirectory) {
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("暂不支持目录读取"),
                                    HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
                                )
                            }
                            if (request.endOffset > fileSimpleInfo.size) {
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("读取范围超过文件大小"),
                                    HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH,
                                )
                            }

                            if (requestSize == 0L) {
                                call.response.header(HttpHeaders.ContentLength, "0")
                                call.appendHttpFileTransferStatusHeaders(
                                    HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH
                                )
                                call.respondBytes(byteArrayOf(), ContentType.Application.OctetStream)
                                return@trackRequest
                            }

                            call.response.header(HttpHeaders.CacheControl, "no-cache")
                            call.response.header(HttpHeaders.ContentLength, requestSize.toString())
                            call.appendHttpFileTransferStatusHeaders(
                                HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH
                            )
                            call.respondBytesWriter(
                                contentType = ContentType.Application.OctetStream,
                                contentLength = requestSize,
                            ) {
                                var bytesWritten = 0L
                                FileUtils.readFileRangeChunks(
                                    path = fileSimpleInfo.path,
                                    start = request.startOffset,
                                    end = request.endOffset,
                                    chunkSize = SHARE_READ_RESPONSE_CHUNK_BYTES.toLong()
                                ).collect { chunkResult ->
                                    val (offset, data) = chunkResult.getOrElse { error ->
                                        throw error
                                    }
                                    if (offset != request.startOffset + bytesWritten) {
                                        throw Exception("读取范围偏移不连续")
                                    }
                                    writeFully(data)
                                    bytesWritten += data.size
                                }
                                if (bytesWritten != requestSize) {
                                    throw Exception("读取的数据长度与请求范围不匹配")
                                }
                            }
                        } catch (e: Exception) {
                            LogKit.e("共享读取范围异常: ${e.message}", e)
                            call.respondShareFailure(e, HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH)
                        }
                    }
                }

                post("/stream-file") {
                    HttpFileTransferStatusProvider.trackRequest {
                        try {
                            val request = call.receiveProtobuf<ShareStreamFileRequest>()
                            val token = call.getAuthToken()
                                ?: return@trackRequest call.respondShareFailure(
                                    AuthorityException("没有权限访问该路径"),
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES,
                                )
                            if (
                                request.path.isBlank() ||
                                request.startOffset < 0L ||
                                request.endOffset < 0L ||
                                request.startOffset > request.endOffset
                            ) {
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("读取参数无效"),
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES,
                                )
                            }

                            val requestSize = request.endOffset - request.startOffset
                            if (requestSize > SHARE_STREAM_MAX_RANGE_BYTES.toLong()) {
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("单次流式读取过大，最大支持 ${SHARE_STREAM_MAX_RANGE_BYTES / 1024 / 1024}MB"),
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES,
                                )
                            }

                            val fileSimpleInfo = try {
                                resolveSharedFileInfoCached(
                                    token = token,
                                    requestPath = request.path,
                                    fingerprint = call.buildShareTokenFingerprint()
                                )
                            } catch (e: Exception) {
                                return@trackRequest call.respondShareFailure(
                                    e,
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES,
                                )
                            }

                            if (fileSimpleInfo.isDirectory) {
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("不支持读取目录"),
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES,
                                )
                            }
                            if (request.endOffset > fileSimpleInfo.size) {
                                return@trackRequest call.respondShareFailure(
                                    ParameterErrorException("读取范围超过文件大小"),
                                    HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES,
                                )
                            }

                            call.response.header(HttpHeaders.CacheControl, "no-cache")
                            call.response.header(HttpHeaders.ContentLength, requestSize.toString())
                            call.appendHttpFileTransferStatusHeaders(
                                HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES
                            )
                            if (requestSize == 0L) {
                                call.response.header(HttpHeaders.ContentLength, "0")
                                call.respondBytes(byteArrayOf(), ContentType.Application.OctetStream)
                                return@trackRequest
                            }
                            call.respondBytesWriter(
                                contentType = ContentType.Application.OctetStream,
                                contentLength = requestSize,
                            ) {
                                var bytesWritten = 0L
                                FileUtils.readFileRangeChunks(
                                    path = fileSimpleInfo.path,
                                    start = request.startOffset,
                                    end = request.endOffset,
                                    chunkSize = SHARE_STREAM_RESPONSE_CHUNK_BYTES.toLong()
                                ).collect { chunkResult ->
                                    val (offset, data) = chunkResult.getOrElse { error ->
                                        throw error
                                    }
                                    if (offset != request.startOffset + bytesWritten) {
                                        throw Exception("读取范围偏移不连续")
                                    }
                                    writeFully(data)
                                    bytesWritten += data.size
                                }
                                if (bytesWritten != requestSize) {
                                    throw Exception("读取的数据长度与请求范围不匹配")
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            LogKit.e("共享流式读取异常: ${e.message}", e)
                            call.respondShareFailure(e, HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES)
                        }
                    }
                }

                post("/disconnect") {
                    try {
                        call.receiveProtobuf<EmptyRequest>()
                        val token = call.getAuthToken()
                            ?: return@post call.respondShareFailure(AuthorityException("没有权限访问该路径"))
                        val deviceToken = fileShareState.deviceToken[token]
                            ?: return@post call.respondShareFailure(AuthorityException("没有权限访问该路径"))
                        if (!deviceToken.fingerprint.matches(call.buildShareTokenFingerprint())) {
                            fileShareState.deviceToken.remove(token)
                            fileShareState.shareToDevices.remove(deviceToken.deviceId)
                            return@post call.respondShareFailure(AuthorityException("没有权限访问该路径"))
                        }

                        LogKit.i("共享连接断开: deviceId=${deviceToken.deviceId}")
                        deviceState.markShareDisconnected(deviceToken.deviceId)
                        call.respondProtobuf(Result.success(true).toSerializableResult())
                    } catch (e: Exception) {
                        LogKit.e("共享断开异常: ${e.message}", e)
                        call.respondShareFailure(e)
                    }
                }

                post("/heartbeat") {
                    try {
                        val request = call.receiveProtobuf<ShareRequestPollRequest>()
                        val socketDevice = request.device

                        LogKit.i("共享请求心跳: deviceId=${socketDevice.id}, name=${socketDevice.name}")
                        if (request.checkOnly) {
                            val isConnected = deviceState.shares.any { item -> item.id == socketDevice.id }
                            val status = if (isConnected) FileShareStatus.COMPLETED else FileShareStatus.ERROR
                            call.respondProtobuf(
                                ShareRequestPollResponse(
                                    status = status,
                                    message = if (isConnected) "已连接" else "未连接"
                                )
                            )
                            return@post
                        }
                        val deviceReceiveShare =
                            database.deviceReceiveShareQueries.selectById(socketDevice.id).executeAsOneOrNullAwait()
                        val allowUnknownShare = settings.getBoolean(
                            SettingsUtils.KEY_EASY_FILE_SHARE_ALLOW_DEVICE_SHARE,
                            true
                        )
                        if (!allowUnknownShare && deviceReceiveShare == null) {
                            LogKit.w("共享请求被拒绝: 未保存设备且已关闭允许分享, id=${socketDevice.id}")
                            deviceState.removeShareRequest(socketDevice.id)
                            call.respondProtobuf(
                                ShareRequestPollResponse(
                                    status = FileShareStatus.REJECTED,
                                    message = "对方已关闭陌生设备连接"
                                )
                            )
                            return@post
                        }
                        when (deviceReceiveShare?.connectionType ?: WAITING) {
                            AUTO_CONNECT -> {
                                LogKit.i("共享请求自动通过: id=${socketDevice.id}")
                                call.respondProtobuf(
                                    ShareRequestPollResponse(
                                        status = FileShareStatus.COMPLETED,
                                        message = ""
                                    )
                                )
                                deviceState.connectShare(socketDevice, DeviceShareRequestAction.AutoSave)
                                return@post
                            }

                            PERMANENTLY_BANNED -> {
                                LogKit.w("共享请求被永久拒绝: id=${socketDevice.id}")
                                call.respondProtobuf(
                                    ShareRequestPollResponse(
                                        status = FileShareStatus.ERROR,
                                        message = "拒绝访问"
                                    )
                                )
                                return@post
                            }

                            else -> {}
                        }

                        val status = deviceState.shareConnectionStates.remove(socketDevice.id)
                        if (status != null) {
                            LogKit.d("共享请求已完成: status=$status, id=${socketDevice.id}")
                            call.respondProtobuf(ShareRequestPollResponse(status, ""))
                            return@post
                        }

                        if (deviceState.shares.find { item -> item.id == socketDevice.id } != null) {
                            LogKit.i("共享请求已建立连接: id=${socketDevice.id}")
                            call.respondProtobuf(
                                ShareRequestPollResponse(
                                    status = FileShareStatus.COMPLETED,
                                    message = "已连接"
                                )
                            )
                            return@post
                        }

                        if (!deviceState.shareRequest.containsKey(socketDevice.id)) {
                            deviceState.updateShareRequest(
                                deviceId = socketDevice.id,
                                connectionType = WAITING,
                                requestedAt = Clock.System.now().toEpochMilliseconds(),
                                deviceName = socketDevice.name
                            )
                        }

                        LogKit.d("共享请求等待用户确认: id=${socketDevice.id}")
                        call.respondProtobuf(
                            ShareRequestPollResponse(
                                status = FileShareStatus.WAITING,
                                message = "等待对方同意"
                            )
                        )
                    } catch (e: Exception) {
                        LogKit.e("共享请求轮询异常: ${e.message}", e)
                        call.respondProtobuf(
                            ShareRequestPollResponse(
                                status = FileShareStatus.ERROR,
                                message = e.message ?: ""
                            )
                        )
                    }
                }

                post("/connect") {
                    // 从请求体获取设备连接请求
                    val request = call.receiveProtobuf<DeviceConnectRequest>()
                    val device = request.device

                    LogKit.i("共享连接请求: deviceId=${device.id}, name=${device.name}")
                    if (deviceState.allowDeviceShareConnection.contains(device.id)) {
                        val token = 32.randomString()
                        fileShareState.deviceToken[token] = ShareDeviceToken(
                            deviceId = device.id,
                            fingerprint = call.buildShareTokenFingerprint()
                        )
                        LogKit.i("共享连接已批准: tokenLen=${token.length}")
                        call.respondProtobuf(Pair(APPROVED, token))
                    } else {
                        LogKit.w("共享连接被拒绝: deviceId=${device.id}")
                        call.respondProtobuf(Pair(REJECTED, ""))
                    }
                }
            }
        }

        /**
         * 验证共享权限并获取共享文件列表
         * @param token 设备认证令牌
         * @param path 要访问的文件路径
         * @return Pair包含是否有权限访问隐藏文件和共享文件列表
         * @throws ParameterErrorException 当token无效或路径为空时抛出
         */
        private fun validateShareAndGetFiles(
            token: String,
            path: String,
            fingerprint: ShareTokenFingerprint
        ): Pair<Boolean, List<FileSimpleInfo>> {
            val deviceToken = validateShareSession(token, path, fingerprint)

            val sharedFiles =
                fileShareState.shareToDevices[deviceToken.deviceId]
                    ?: throw AuthorityException("对方拒绝访问隐藏文件或文件夹")

            return sharedFiles
        }

        private fun validateShareSession(
            token: String,
            path: String,
            fingerprint: ShareTokenFingerprint,
        ): ShareDeviceToken {
            val deviceToken =
                fileShareState.deviceToken[token] ?: throw AuthorityException("对方拒绝访问隐藏文件或文件夹")

            if (!deviceToken.fingerprint.matches(fingerprint)) {
                LogKit.w("共享验证失败：令牌指纹不匹配")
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

        /**
         * 验证文件路径并检查隐藏文件访问权限
         * 1. 检查文件是否存在
         * 2. 验证中间路径中的隐藏文件访问权限
         *
         * @param relativePath 相对路径
         * @param parentFile 父文件信息
         * @param accessPermission 访问权限验证结果
         * @return 验证通过的文件信息
         * @throws ParameterErrorException 当文件不存在时抛出
         * @throws AuthorityException 当尝试访问无权限的隐藏文件时抛出
         */
        private suspend fun validatePathAndCheckHiddenFileAccess(
            relativePath: String,
            parentFile: FileSimpleInfo,
            accessPermission: Pair<Boolean, Any>
        ): FileSimpleInfo = withContext(Dispatchers.Default) {
            val normalizedRelativePath = if (relativePath.startsWith("/")) relativePath else "/$relativePath"

            // 对 content:// 单文件共享做专门处理，避免把 URI 误拼接成 ".../文件名"
            if (parentFile.path.startsWith("content://") && !parentFile.isDirectory) {
                if (normalizedRelativePath != "/${parentFile.name}") {
                    throw EmptyDataException()
                }
                val fileInfo = FileUtils.getFile(parentFile.path).getOrNull() ?: throw EmptyDataException()
                if (!accessPermission.first && fileInfo.isHidden) {
                    throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
                }
                return@withContext fileInfo
            }

            // 检查文件是否隐藏
            val absolutePath = "${parentFile.path.replaceLast("/${parentFile.name}", "")}$normalizedRelativePath"
            val fileInfo =
                FileUtils.getFile(absolutePath).getOrNull() ?: throw EmptyDataException()
            if (!accessPermission.first && fileInfo.isHidden) throw AuthorityException("对方拒绝访问隐藏文件或文件夹")

            val pathSegments = normalizedRelativePath.parsePath()

            if (pathSegments.indices.any { index ->
                    val intermediatePathToCheck = parentFile.path.replaceLast(
                        "/${parentFile.name}",
                        "/" + pathSegments.subList(0, index + 1).joinToString(PathUtils.getPathSeparator())
                    )
                    val intermediateFileInfo = FileUtils.getFile(intermediatePathToCheck).getOrNull()
                    intermediateFileInfo != null && !accessPermission.first && intermediateFileInfo.isHidden
                }) {
                throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
            }

            fileInfo
        }

        private suspend fun resolveSharedFileInfo(
            token: String,
            requestPath: String,
            fingerprint: ShareTokenFingerprint,
        ): FileSimpleInfo {
            val validationResult = validateShareAndGetFiles(token, requestPath, fingerprint)
            val fileSimpleInfoList = validationResult.second
                .filter { file -> if (validationResult.first) true else !file.isHidden }
            val rootFileSimpleInfo = fileSimpleInfoList.find { item -> requestPath.indexOf("/${item.name}") == 0 }
                ?: throw EmptyDataException()
            return validatePathAndCheckHiddenFileAccess(requestPath, rootFileSimpleInfo, validationResult)
        }

        private suspend fun resolveSharedFileInfoCached(
            token: String,
            requestPath: String,
            fingerprint: ShareTokenFingerprint,
        ): FileSimpleInfo {
            validateShareSession(token, requestPath, fingerprint)
            val now = Clock.System.now().toEpochMilliseconds()
            val key = ResolvedShareFileCacheKey(
                token = token,
                requestPath = requestPath,
                clientIp = fingerprint.clientIp,
                userAgent = fingerprint.userAgent,
            )

            val cached = resolvedFileCacheMutex.withLock {
                val entry = resolvedFileCache[key]
                if (entry != null && entry.expiresAtMillis > now) {
                    resolvedFileCache[key] = entry.copy(expiresAtMillis = now + SHARE_RESOLVED_FILE_CACHE_TTL_MS)
                    entry.fileInfo
                } else {
                    if (entry != null) {
                        resolvedFileCache.remove(key)
                    }
                    null
                }
            }
            if (cached != null) return cached

            val resolved = resolveSharedFileInfo(token, requestPath, fingerprint)
            resolvedFileCacheMutex.withLock {
                pruneResolvedFileCache(now)
                resolvedFileCache[key] = ResolvedShareFileCacheEntry(
                    fileInfo = resolved,
                    expiresAtMillis = now + SHARE_RESOLVED_FILE_CACHE_TTL_MS,
                )
            }
            return resolved
        }

        private fun pruneResolvedFileCache(now: Long) {
            val iterator = resolvedFileCache.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.expiresAtMillis <= now) {
                    iterator.remove()
                }
            }
            while (resolvedFileCache.size >= SHARE_RESOLVED_FILE_CACHE_MAX_ENTRIES) {
                val oldestKey = resolvedFileCache.minByOrNull { item -> item.value.expiresAtMillis }?.key ?: break
                resolvedFileCache.remove(oldestKey)
            }
        }

        private suspend fun ApplicationCall.respondShareFailure(
            error: Exception,
            maxChunkBytes: Int = HttpRouteClientManager.MAX_LENGTH,
        ) {
            val status = when (error) {
                is AuthorityException -> HttpStatusCode.Forbidden
                is EmptyDataException -> HttpStatusCode.NotFound
                is ParameterErrorException -> HttpStatusCode.BadRequest
                else -> HttpStatusCode.InternalServerError
            }
            appendHttpFileTransferStatusHeaders(maxChunkBytes)
            respondProtobufFailure(status, error)
        }

        private fun ApplicationCall.buildShareTokenFingerprint(): ShareTokenFingerprint {
            val clientIp = request.headers["X-Forwarded-For"]?.split(",")?.firstOrNull()?.trim()
                ?: request.origin.remoteHost
            val userAgent = request.headers["User-Agent"]
            return ShareTokenFingerprint(
                clientIp = clientIp,
                userAgent = userAgent
            )
        }
    }
}
