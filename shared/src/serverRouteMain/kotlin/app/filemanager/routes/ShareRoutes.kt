package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceConnectType.APPROVED
import app.filemanager.data.main.device.DeviceConnectType.AUTO_CONNECT
import app.filemanager.data.main.device.DeviceConnectType.PERMANENTLY_BANNED
import app.filemanager.data.main.device.DeviceConnectType.REJECTED
import app.filemanager.data.main.device.DeviceConnectType.WAITING
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.extensions.replaceLast
import app.filemanager.service.data.*
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.http.WebSocketResultMapListFileSimpleInfo
import app.filemanager.plugins.ProtobufRequest
import app.filemanager.plugins.getAuthToken
import app.filemanager.plugins.receiveProtobuf
import app.filemanager.plugins.respondProtobuf
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.file.ShareDeviceToken
import app.filemanager.ui.state.file.ShareTokenFingerprint
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils
import app.filemanager.utils.SymmetricCrypto
import app.filemanager.utils.executeAsOneOrNullAwait
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalSerializationApi::class, ExperimentalTime::class)
fun Route.shareRoutes(): KoinComponent {
    return object : KoinComponent {
        private val settings = createSettings()
        private val database: FileManagerDatabase by inject()
        private val fileState: FileState by inject()
        private val deviceState: DeviceState by inject()
        private val fileShareState: FileShareState by inject()

        init {
            route("/api/share") {
                install(ProtobufRequest)

                post("/list") {
                    try {
                        val request = call.receiveProtobuf<ListRequest>()
                        LogKit.i("共享列表请求: path=${request.path}")
                        val token = call.getAuthToken() ?: return@post call.respond(
                            HttpStatusCode.Forbidden,
                            "没有权限访问该路径"
                        )
                        val validationResult: Pair<Boolean, List<FileSimpleInfo>>
                        try {
                            validationResult = validateShareAndGetFiles(
                                token,
                                request.path,
                                call.buildShareTokenFingerprint()
                            )
                        } catch (e: Exception) {
                            call.respondProtobuf(
                                Result.failure<WebSocketResultMapListFileSimpleInfo>(e).toSerializableResult()
                            )
                            return@post
                        }

                        val fileSimpleInfoList = validationResult.second
                            .filter { file -> if (validationResult.first) true else !file.isHidden }

                        if (request.path == "/") {
                            LogKit.d("共享列表成功: 根路径")
                            call.respondProtobuf(Result.success(mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
                                fileSimpleInfoList
                                    .forEach { fileSimpleInfo ->
                                        val key = if (
                                            fileSimpleInfo.protocol == FileProtocol.Local ||
                                            fileSimpleInfo.protocol == FileProtocol.SystemShare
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
                                fileSimpleInfoList.find { item ->  request.path.indexOf("/${item.name}") == 0 }
                                    ?: return@post call.respondProtobuf(
                                        Result.failure<WebSocketResultMapListFileSimpleInfo>(
                                            EmptyDataException()
                                        ).toSerializableResult()
                                    ),
                                validationResult,
                            )
                        } catch (e: Exception) {
                            return@post call.respondProtobuf(
                                Result.failure<WebSocketResultMapListFileSimpleInfo>(e).toSerializableResult()
                            )
                        }

                        val fileAndFolder = parentFileSimpleInfo.path.getFileAndFolder()
                        if (fileAndFolder.isFailure) {
                            val exceptionOrNull = fileAndFolder.exceptionOrNull() ?: EmptyDataException()
                            return@post call.respondProtobuf(
                                Result.failure<WebSocketResultMapListFileSimpleInfo>(exceptionOrNull)
                                    .toSerializableResult()
                            )
                        }

                        val children = fileAndFolder.getOrNull()
                            ?.filter { file -> if (validationResult.first) true else !file.isHidden }
                            .orEmpty()

                        return@post call.respondProtobuf(Result.success(mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
                            children.forEach { fileSimpleInfo ->
                                val key = if (
                                    fileSimpleInfo.protocol == FileProtocol.Local ||
                                    fileSimpleInfo.protocol == FileProtocol.SystemShare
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
                    } catch (e: Exception) {
                        LogKit.e("共享列表异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件列表失败: ${e.message}")
                    }
                }

                post("/traverse") {
                    try {
                        val request = call.receiveProtobuf<TraversePathRequest>()
                        LogKit.i("共享遍历请求: path=${request.path}")
                        val token = call.getAuthToken() ?: return@post call.respond(
                            HttpStatusCode.Forbidden,
                            "没有权限访问该路径"
                        )

                        val validationResult: Pair<Boolean, List<FileSimpleInfo>>
                        try {
                            validationResult = validateShareAndGetFiles(
                                token,
                                request.path,
                                call.buildShareTokenFingerprint()
                            )
                        } catch (e: Exception) {
                            return@post call.respondProtobuf(
                                Result.failure<WebSocketResultMapListFileSimpleInfo>(e).toSerializableResult()
                            )
                        }

                        val fileSimpleInfoList = validationResult.second
                            .filter { file -> if (validationResult.first) true else !file.isHidden }

                        val rootFileSimpleInfo = fileSimpleInfoList.find { item ->  request.path.indexOf("/${item.name}") == 0 }
                        if (rootFileSimpleInfo == null) {
                            return@post call.respondProtobuf(
                                Result.failure<WebSocketResultMapListFileSimpleInfo>(EmptyDataException())
                                    .toSerializableResult()
                            )
                        }

                        // 检查路径中的每个段落，判断是否包含隐藏文件
                        val parentFileSimpleInfo: FileSimpleInfo
                        try {
                            parentFileSimpleInfo =
                                validatePathAndCheckHiddenFileAccess(request.path, rootFileSimpleInfo, validationResult)
                        } catch (e: Exception) {
                            return@post call.respondProtobuf(
                                Result.failure<WebSocketResultMapListFileSimpleInfo>(e).toSerializableResult()
                            )
                        }

                        // 设置流式传输响应头
                        call.response.headers.append(HttpHeaders.CacheControl, "no-cache")
                        call.response.headers.append(HttpHeaders.Connection, "keep-alive")
                        call.response.headers.append("Access-Control-Allow-Origin", "*")

                        // 使用respondBytesWriter流式返回二进制数据
                        call.respondBytesWriter(contentType = ContentType.Application.OctetStream) {
                            val canAccessHidden = validationResult.first
                            var isFirst = false
                            PathUtils.traverse(parentFileSimpleInfo.path).collect { fileAndFolder ->
                                val result = if (fileAndFolder.isFailure) {
                                    emptyMap()
                                } else {
                                    mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
                                        val files: MutableList<FileSimpleInfo> = mutableListOf()
                                        files.addAll(
                                            fileAndFolder.getOrDefault(listOf())
                                                .filter { file -> canAccessHidden || !file.isHidden }
                                        )
                                        if (!isFirst) {
                                            FileUtils.getFile(parentFileSimpleInfo.path).getOrNull()
                                                ?.takeIf { file -> canAccessHidden || !file.isHidden }
                                                ?.let { item ->  files.add(item) }
                                            isFirst = true
                                        }
                                        files.forEach { fileSimpleInfo ->
                                            val key = if (
                                                fileSimpleInfo.protocol == FileProtocol.Local ||
                                                fileSimpleInfo.protocol == FileProtocol.SystemShare
                                            )
                                                Pair(FileProtocol.Share, settings.getString("deviceId", ""))
                                            else
                                                Pair(fileSimpleInfo.protocol, fileSimpleInfo.protocolId)

                                            if (!containsKey(key)) {
                                                put(key, mutableListOf(fileSimpleInfo.apply {
                                                    this.path = this.path.replace(parentFileSimpleInfo.path, "")
                                                    this.protocol = FileProtocol.Local
                                                    this.protocolId = ""
                                                }))
                                            } else {
                                                get(key)?.add(fileSimpleInfo.apply {
                                                    this.path = this.path.replace(parentFileSimpleInfo.path, "")
                                                    this.protocol = FileProtocol.Local
                                                    this.protocolId = ""
                                                })
                                            }
                                        }
                                    }
                                }

                                val responseBytes = ProtoBuf.encodeToByteArray(result)
                                // 加密后直接写入长度前缀与字节数据
                                val encryptedBytes = SymmetricCrypto.encrypt(responseBytes)
                                writeInt(encryptedBytes.size)
                                writeFully(encryptedBytes)
                                flush()
                            }
                        }
                    } catch (e: Exception) {
                        LogKit.e("共享遍历异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "遍历路径失败: ${e.message}")
                    }
                }

                post("/read-bytes") {
                    try {
                        val request = call.receiveProtobuf<ReadBytesRequest>()
                        LogKit.d("共享读取范围请求: path=${request.path}, start=${request.startOffset}, end=${request.endOffset}")
                        val token = call.getAuthToken() ?: return@post call.respond(
                            HttpStatusCode.Forbidden,
                            "没有权限访问该路径"
                        )

                        if (request.startOffset < 0L || request.endOffset < 0L || request.path.isEmpty() || request.startOffset > request.endOffset) {
                            LogKit.w("共享读取范围失败：参数无效")
                            call.respond(HttpStatusCode.BadRequest, "读取参数无效")
                            return@post
                        }

                        // 限制单次读取的数据大小，防止内存溢出
                        val maxBlockSize = MAX_LENGTH.toLong()
                        val requestSize = request.endOffset - request.startOffset
                        if (requestSize > maxBlockSize) {
                            LogKit.w("共享读取范围失败：单次读取过大")
                            call.respond(
                                HttpStatusCode.BadRequest,
                                "单次读取数据过大，最大支持 ${maxBlockSize / 1024}KB"
                            )
                            return@post
                        }

                        val validationResult: Pair<Boolean, List<FileSimpleInfo>>
                        try {
                            validationResult = validateShareAndGetFiles(
                                token,
                                request.path,
                                call.buildShareTokenFingerprint()
                            )
                        } catch (e: Exception) {
                            return@post call.respondReadBytesFailure(e)
                        }

                        val fileSimpleInfoList = validationResult.second
                            .filter { file -> if (validationResult.first) true else !file.isHidden }

                        val rootFileSimpleInfo = fileSimpleInfoList.find { item ->  request.path.indexOf("/${item.name}") == 0 }
                        if (rootFileSimpleInfo == null) {
                            return@post call.respondReadBytesFailure(EmptyDataException())
                        }

                        // 检查路径中的每个段落，判断是否包含隐藏文件
                        val fileSimpleInfo: FileSimpleInfo
                        try {
                            fileSimpleInfo =
                                validatePathAndCheckHiddenFileAccess(request.path, rootFileSimpleInfo, validationResult)
                        } catch (e: Exception) {
                            return@post call.respondReadBytesFailure(e)
                        }
                        LogKit.d(
                            "共享读取范围命中文件: requestPath=${request.path}, resolvedPath=${fileSimpleInfo.path}, protocol=${fileSimpleInfo.protocol}, size=${fileSimpleInfo.size}, requestSize=$requestSize"
                        )

                        val readResult = FileUtils.readFileRange(
                            fileSimpleInfo.path,
                            request.startOffset,
                            request.endOffset
                        )

                        if (readResult.isSuccess) {
                            val data = readResult.getOrNull() ?: byteArrayOf()
                            if (data.size.toLong() != requestSize) {
                                LogKit.w("共享读取范围失败：响应长度不匹配，expect=$requestSize, actual=${data.size}")
                                call.respond(HttpStatusCode.InternalServerError, "读取的数据长度与请求范围不匹配")
                                return@post
                            }
                            LogKit.d("共享读取范围成功: bytes=${data.size}, resolvedPath=${fileSimpleInfo.path}")
                            // 加密后的 Protobuf 字节数组响应
                            call.respondProtobuf(data)
                        } else {
                            LogKit.w("共享读取范围失败: ${readResult.exceptionOrNull()?.message}")
                            call.respond(
                                HttpStatusCode.InternalServerError,
                                "读取文件失败: ${readResult.exceptionOrNull()?.message}"
                            )
                        }

                    } catch (e: Exception) {
                        LogKit.e("共享读取范围异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "读取文件失败: ${e.message}")
                    }
                }

                post("/disconnect") {
                    try {
                        val token = call.getAuthToken() ?: return@post call.respond(
                            HttpStatusCode.Forbidden,
                            "没有权限访问该路径"
                        )
                        val deviceToken = fileShareState.deviceToken[token] ?: return@post call.respond(
                            HttpStatusCode.Forbidden,
                            "没有权限访问该路径"
                        )
                        if (!deviceToken.fingerprint.matches(call.buildShareTokenFingerprint())) {
                            fileShareState.deviceToken.remove(token)
                            fileShareState.shareToDevices.remove(deviceToken.deviceId)
                            return@post call.respond(
                                HttpStatusCode.Forbidden,
                                "没有权限访问该路径"
                            )
                        }

                        LogKit.i("共享连接断开: deviceId=${deviceToken.deviceId}")
                        deviceState.markShareDisconnected(deviceToken.deviceId)
                        call.respondProtobuf(Result.success(true).toSerializableResult())
                    } catch (e: Exception) {
                        LogKit.e("共享断开异常: ${e.message}", e)
                        call.respondProtobuf(Result.failure<Boolean>(e).toSerializableResult())
                    }
                }

                post("/heartbeat") {
                    try {
                        val request = call.receiveProtobuf<ShareRequestPollRequest>()
                        val socketDevice = request.device

                        LogKit.i("共享请求心跳: deviceId=${socketDevice.id}, name=${socketDevice.name}")
                        if (request.checkOnly) {
                            val isConnected = deviceState.shares.any { item ->  item.id == socketDevice.id }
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

                        if (deviceState.shares.find { item ->  item.id == socketDevice.id } != null) {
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
            val deviceToken = fileShareState.deviceToken[token] ?: throw AuthorityException("对方拒绝访问隐藏文件或文件夹")

            if (!deviceToken.fingerprint.matches(fingerprint)) {
                LogKit.w("共享验证失败：令牌指纹不匹配")
                fileShareState.deviceToken.remove(token)
                fileShareState.shareToDevices.remove(deviceToken.deviceId)
                throw AuthorityException("对方拒绝访问隐藏文件或文件夹")
            }

            val sharedFiles =
                fileShareState.shareToDevices[deviceToken.deviceId] ?: throw AuthorityException("对方拒绝访问隐藏文件或文件夹")

            if (path.isEmpty()) throw AuthorityException("对方拒绝访问隐藏文件或文件夹")

            return sharedFiles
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
        private fun validatePathAndCheckHiddenFileAccess(
            relativePath: String,
            parentFile: FileSimpleInfo,
            accessPermission: Pair<Boolean, Any>
        ): FileSimpleInfo {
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
                return fileInfo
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

            return fileInfo
        }

        private suspend fun ApplicationCall.respondReadBytesFailure(error: Exception) {
            val status = when (error) {
                is AuthorityException -> HttpStatusCode.Forbidden
                is EmptyDataException -> HttpStatusCode.NotFound
                is ParameterErrorException -> HttpStatusCode.BadRequest
                else -> HttpStatusCode.InternalServerError
            }
            val message = error.message ?: "读取文件失败"
            respond(status, message)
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
