package com.folderspan.service.http.client

import com.folderspan.utils.FileAccessPermission
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.ShareHistoryInput
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.extensions.*
import com.folderspan.getSocketDevice
import com.folderspan.localization.LocalizedMessage
import com.folderspan.localization.LocalizedMessageKeys
import com.folderspan.notification.DeviceShareRequestAction
import com.folderspan.notification.NotificationFactoryConfig
import com.folderspan.notification.RequestNotificationDispatcher
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.service.data.*
import com.folderspan.service.http.archive.*
import com.folderspan.service.http.server.getLocalIpv4Set
import com.folderspan.service.http.tls.SHARE_DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import com.folderspan.service.http.tls.TrustedDeviceCertificateStore
import com.folderspan.service.operation.*
import com.folderspan.ui.state.file.FileShareStatus
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.*
import com.folderspan.utils.*
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.protobuf.*
import io.ktor.util.date.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import strings.AppStrings
import kotlin.io.encoding.Base64
import kotlin.math.max

private const val SHARE_COPY_STREAM_BUFFER_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_BUFFER_BYTES
private const val SHARE_COPY_STREAM_RANGE_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong()
private const val SHARE_COPY_STREAM_TARGET_RANGE_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_TARGET_RANGE_BYTES
private const val SHARE_COPY_STREAM_MAX_PARALLEL_REQUESTS = HttpRouteClientManager.DEVICE_DIRECT_STREAM_PARALLEL_REQUESTS
private const val SHARE_COPY_STREAM_TIMEOUT_MS = 120_000L
private const val SHARE_COPY_BLOCK_TIMEOUT_MS = 20_000L
private const val SHARE_COPY_PROGRESS_BYTES = 1024 * 1024
internal val SHARE_ENDPOINT_POINTS_TO_LOCAL_ERROR = AppStrings.ui_shared_endpoint_points_to_the_local_machine

class ShareCapabilityUnsupportedException(operation: String) :
    UnsupportedOperationException(AppStrings.ui_current_session_does_not_support_arg0.format(arg0 = (operation)))

private fun shareArchiveRelativePath(path: String): String = path.trimStart('/', '\\')

internal fun tagRemoteShareEntries(
    parentPath: String,
    shareId: String,
    entries: List<FileSimpleInfo>,
): List<FileSimpleInfo> {
    return entries.map { entry ->
        entry.withCopy(
            path = parentPath + entry.path,
            protocol = FileProtocol.Share,
            protocolId = shareId,
        )
    }
}

internal fun validateRemoteShareEndpoint(
    connectDeviceId: String,
    localDeviceId: String,
    endpointHost: String,
    localHosts: Set<String>,
) {
    if (connectDeviceId == localDeviceId) return
    val normalizedHost = endpointHost.normalizedShareEndpointHost()
    val normalizedLocalHosts = localHosts
        .mapTo(mutableSetOf()) { host -> host.normalizedShareEndpointHost() }
    if (normalizedHost.isLoopbackOrUnspecifiedShareEndpoint() || normalizedHost in normalizedLocalHosts) {
        throw IllegalStateException(
            "$SHARE_ENDPOINT_POINTS_TO_LOCAL_ERROR: deviceId=$connectDeviceId, host=$endpointHost"
        )
    }
}

private fun String.normalizedShareEndpointHost(): String {
    return trim()
        .removePrefix("[")
        .removeSuffix("]")
        .lowercase()
}

private fun String.isLoopbackOrUnspecifiedShareEndpoint(): Boolean {
    return isBlank() ||
        this == "localhost" ||
        endsWith(".localhost") ||
        this == "0.0.0.0" ||
        this == "::" ||
        this == "::1" ||
        this == "0:0:0:0:0:0:0:0" ||
        this == "0:0:0:0:0:0:0:1" ||
        startsWith("127.") ||
        startsWith("::ffff:127.") ||
        this == "::ffff:0.0.0.0"
}

private class ShareCopyProgressState {
    var processed: Int = 0
    var plannedEntries: Int = 0
    var plannedBytes: Long = 0L
    var successCount: Int = 0
    var failureCount: Int = 0
    var firstFailedPath: String? = null
    var firstError: String? = null
}

//基于 HTTP 的共享路由客户端管理器（对应服务端 ShareRoutes）。
//
//功能与 RpcShareClientManager 类似，但通过 HTTP 路由（/api/share/*）进行通信：
//- 连接认证：/api/share/connect
//- 列表获取：/api/share/list
//- 目录遍历：客户端递归调用 /api/share/list
//- 高吞吐复制：/api/share/read-bytes
//- 低内存流式端点：/api/share/stream-file

class HttpShareRouteClientManager : KoinComponent {
    private val deviceState by inject<DeviceState>()
    private val fileState by inject<FileState>()
    private val taskState by inject<TaskState>()
    private val database by inject<FolderSpanDatabase>()
    private val shareHistoryStore by inject<ShareHistoryStore>()
    private val notificationState by inject<NotificationState>()
    private val notificationConfig = NotificationFactoryConfig()

    internal val requestRegistry = HttpClientRequestRegistry()
    private val transferStatusCache = HttpTransferStatusCache()

    private fun updateTransferStatus(response: HttpResponse) {
        HttpTransferStatusHeaders.parse { name -> response.headers[name] }?.let { status ->
            transferStatusCache.update(status)
        }
    }

    private fun transferStatus() = transferStatusCache.current()

    private fun verifyPlainByteStream(response: HttpResponse, expectedPlainLength: Long) {
        val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (contentLength != null && contentLength != expectedPlainLength) {
            throw Exception(AppStrings.ui_shared_read_length_mismatch_expect_arg0_header_arg1.format(arg0 = (expectedPlainLength).toString(), arg1 = (contentLength).toString()))
        }
    }

    private suspend fun <T> withBlockingFileIo(block: () -> T): T = withContext(Dispatchers.Default) {
        block()
    }

    private lateinit var httpClient: HttpClient
    var token: String = ""
    var capabilities: ShareCapabilities = ShareCapabilities.LegacyReadOnly
        private set
    private var encryptedHttpTransport: Boolean = false
    private var currentShareId: String = ""

    private fun ensureShareSessionActive(shareId: String) {
        if (shareId.isBlank()) return
        if (deviceState.shares.none { share -> share.id == shareId }) {
            throw ShareSessionUnavailableException()
        }
    }

    private fun requireCapability(operation: String, allowed: ShareCapabilities.() -> Boolean) {
        if (!capabilities.normalized().allowed()) throw ShareCapabilityUnsupportedException(operation)
    }

    private suspend fun postShareBatch(
        endpoint: String,
        body: ByteArray,
    ): Result<List<Result<Boolean>>> = try {
        val response = httpClient.post(endpoint) {
            setFolderSpanRequestBody(body, encryptedHttpTransport)
        }
        if (!response.status.isSuccess()) throw readHttpResponseException(response)
        val results = decodeHttpSuccessBody<List<SerializableResult>>(response.folderSpanBodyBytes())
            .map { result -> result.toResult<Boolean>() }
        Result.success(results)
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>> {
        return runCatching { requireCapability(AppStrings.ui_create_a_folder) { upload } }
            .fold(
                onSuccess = {
                    postShareBatch("/api/share/create-folder", ProtoBufCodec.encode(CreateFolderRequest(paths)))
                },
                onFailure = { error -> Result.failure(error) },
            )
    }

    suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> {
        return runCatching { requireCapability(AppStrings.ui_create_file) { upload } }
            .fold(
                onSuccess = {
                    postShareBatch("/api/share/create-file", ProtoBufCodec.encode(CreateFileRequest(paths)))
                },
                onFailure = { error -> Result.failure(error) },
            )
    }

    suspend fun renames(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>> {
        return runCatching { requireCapability(AppStrings.ui_rename) { rename } }
            .fold(
                onSuccess = {
                    postShareBatch("/api/share/rename", ProtoBufCodec.encode(RenameRequest(renameInfos)))
                },
                onFailure = { error -> Result.failure(error) },
            )
    }

    suspend fun deletes(paths: List<String>): Result<List<Result<Boolean>>> {
        return runCatching { requireCapability(AppStrings.ui_delete) { delete } }
            .fold(
                onSuccess = {
                    postShareBatch("/api/share/delete", ProtoBufCodec.encode(DeleteRequest(paths)))
                },
                onFailure = { error -> Result.failure(error) },
            )
    }

    suspend fun writeBytes(
        fileSize: Long,
        blockIndex: Long,
        blockLength: Long,
        path: String,
        byteArray: ByteArray,
        startOffset: Long,
    ): Result<Boolean> = try {
        requireCapability(AppStrings.ui_upload) { upload }
        require(byteArray.size.toLong() == blockLength) { AppStrings.ui_insert_data_size_and_declaration_block_length_mismatch }
        require(blockLength <= SHARE_COPY_STREAM_RANGE_BYTES) { AppStrings.ui_insertion_range_exceeds_the_shared_block_limit }
        val metadata = WriteBytesStreamRequest(
            fileSize = fileSize.coerceAtMost(Int.MAX_VALUE.toLong()),
            blockIndex = blockIndex,
            blockLength = blockLength,
            path = path,
            actualFileSizeText = fileSize.toString(),
            blockStartOffset = startOffset,
        )
        val response = httpClient.post("/api/share/stream-upload") {
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                connectTimeoutMillis = SHARE_COPY_BLOCK_TIMEOUT_MS
                socketTimeoutMillis = SHARE_COPY_STREAM_TIMEOUT_MS
            }
            contentType(ContentType.Application.OctetStream)
            accept(ContentType.Application.ProtoBuf)
            header(WRITE_BYTES_STREAM_REQUEST_HEADER, Base64.encode(ProtoBufCodec.encode(metadata)))
            setFolderSpanRequestBody(byteArray, encryptedHttpTransport)
        }
        if (!response.status.isSuccess()) throw readHttpResponseException(response)
        Result.success(decodeHttpSuccessBody<Boolean>(response.folderSpanBodyBytes()))
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun cancelUpload(path: String): Result<Boolean> = try {
        requireCapability(AppStrings.ui_cancel_upload) { upload }
        val response = httpClient.post("/api/share/stream-upload-cancel") {
            setFolderSpanRequestBody(ProtoBufCodec.encode(ListRequest(path)), encryptedHttpTransport)
        }
        if (!response.status.isSuccess()) throw readHttpResponseException(response)
        Result.success(decodeHttpSuccessBody<Boolean>(response.folderSpanBodyBytes()))
    } catch (error: Exception) {
        Result.failure(error)
    }

    /**
     * 创建 HttpClient（可选带鉴权 Header）。
     * @param baseUrl 目标设备的基础地址（含协议与端口）
     * @param token 鉴权令牌，非空将自动附加到 Authorization 头
     */
    @OptIn(ExperimentalSerializationApi::class)
    private fun createHttpClient(
        baseUrl: String,
        tlsFingerprintSha256: String,
        token: String = "",
    ): HttpClient {
        return createPinnedNoProxyHttpClient(tlsFingerprintSha256) {
            install(ContentNegotiation) { protobuf() }
            install(HttpTimeout)

            defaultRequest {
                url(baseUrl)
                contentType(ContentType.Application.ProtoBuf)
                accept(ContentType.Application.ProtoBuf)
                headers.applyFileShareAccessKey()
                if (token.isNotEmpty()) {
                    header("Authorization", "Bearer $token")
                }
            }
        }
    }

    /**
     * 发起共享连接，向远端请求令牌，并在获批后创建带鉴权的 HttpClient
     *
     * 执行流程：
     * 1. 向服务器发送连接请求获取认证令牌
     * 2. 根据 action 决定操作类型：查看或自动保存
     * 3. 如果是自动保存，执行文件传输并发送通知后断开连接
     * 4. 如果是查看模式，将共享连接添加到桌面
     *
     * @param connectDevice 要连接的设备信息
     * @param requestId 可选的请求 ID，用于追踪
     * @param batchId 可选的批次 ID，用于批量操作追踪
     * @param action 操作类型：查看、保存、自动保存或拒绝
     * @param savePath 保存路径，仅在保存模式下使用
     * @throws Exception 当连接失败、认证失败或传输失败时抛出异常
     */
    suspend fun share(
        connectDevice: SocketDevice,
        requestId: String? = null,
        batchId: String? = null,
        action: DeviceShareRequestAction = DeviceShareRequestAction.View,
        savePath: String? = null,
    ) {
        if (action == DeviceShareRequestAction.Reject || action == DeviceShareRequestAction.AutoReject) {
            LogKit.w(AppStrings.ui_shared_connection_skipped_action_arg0_deviceid_arg1.format(arg0 = (action).toString(), arg1 = (connectDevice.id)))
            return
        }
        val localDevice = getSocketDevice()
        validateRemoteShareEndpoint(
            connectDeviceId = connectDevice.id,
            localDeviceId = localDevice.id,
            endpointHost = connectDevice.host,
            localHosts = getLocalIpv4Set(extra = listOf(localDevice.host)),
        )
        val shouldAutoSave = action == DeviceShareRequestAction.Save || action == DeviceShareRequestAction.AutoSave
        val resolvedSavePath = if (shouldAutoSave) {
            resolveAutoSavePath(connectDevice.id, savePath)
        } else {
            ""
        }
        val tlsFingerprint = connectDevice.normalizedTlsFingerprint()
        if (tlsFingerprint.isBlank()) {
            throw IllegalStateException(AppStrings.ui_shared_devices_lack_tls_certificate_fingerprint_preventing_https_connection)
        }
        if (TrustedDeviceCertificateStore.has(connectDevice.id) &&
            !TrustedDeviceCertificateStore.verify(connectDevice.id, tlsFingerprint)
        ) {
            throw IllegalStateException(SHARE_DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)
        }
        encryptedHttpTransport = usePlainHttpDeviceTransport()
        val baseUrl = connectDevice.deviceApiBaseUrl()
        LogKit.i(AppStrings.ui_start_shared_connection_deviceid_arg0_baseurl_arg1.format(arg0 = (connectDevice.id), arg1 = (baseUrl)))

        try {
            // 第一步：无鉴权临时客户端请求令牌
            val tempClient = createHttpClient(baseUrl, tlsFingerprint)
            val connectResponse = requestRegistry.trackResult(requestId, batchId) {
                runCatching {
                    val response = tempClient.post("/api/share/connect") {
                        setFolderSpanRequestBody(
                            ProtoBufCodec.encode(
                                DeviceConnectRequest(
                                    device = localDevice,
                                    shareNonce = connectDevice.shareConnectNonce,
                                    authorizationMode = DeviceConnectAuthorizationMode.STANDARD,
                                )
                            ),
                            encryptedHttpTransport
                        )
                    }
                    if (!response.status.isSuccess()) {
                        val error = readHttpResponseException(response)
                        LogKit.w(AppStrings.ui_shared_connection_failed_http_arg0_arg1.format(arg0 = (response.status.value).toString(), arg1 = (error.message).toString()))
                        throw error
                    }
                    val bytes = response.folderSpanBodyBytes()
                    decodeHttpSuccessBody<ShareConnectResponse>(bytes)
                }
            }
            tempClient.close()

            val connectResult = connectResponse.getOrElse { item -> throw item }
            val connectType = connectResult.connectType
            val t = connectResult.token
            capabilities = connectResult.capabilities.normalized()
            token =
                if (connectType == DeviceConnectType.APPROVED || connectType == DeviceConnectType.AUTO_CONNECT) t else ""
            LogKit.d(AppStrings.ui_shared_connection_result_type_arg0_token_length_arg1.format(arg0 = (connectType).toString(), arg1 = (token.length).toString()))

            if (token.isEmpty()) {
                val reason = if (connectType == DeviceConnectType.REJECTED ||
                    connectType == DeviceConnectType.PERMANENTLY_BANNED
                ) {
                    AppStrings.ui_opponent_refuses_to_connect
                } else {
                    AppStrings.ui_connection_not_approved
                }
                throw Exception(reason)
            }
            TrustedDeviceCertificateStore.save(connectDevice.id, tlsFingerprint)

            // 第二步：如果获批，则用 token 创建带鉴权客户端
            httpClient = createHttpClient(baseUrl, tlsFingerprint, token)
            currentShareId = connectDevice.id
            LogKit.i(AppStrings.ui_share_connection_established_share_id_arg0.format(arg0 = (connectDevice.id)))

            val share = connectDevice.toShare(this)
            deviceState.shares.add(share)
            LogKit.i(AppStrings.ui_share_connection_established_successfully_you_are_now_added_to_the_desktop.format(arg0 = (share.id)))

            if (shouldAutoSave) {
                val autoSaveResult = runAutoSaveTransfers(connectDevice, resolvedSavePath)
                postShareSaveNotification(
                    deviceName = connectDevice.name,
                    savePath = resolvedSavePath,
                    isAutoSave = action == DeviceShareRequestAction.AutoSave,
                    success = autoSaveResult.success,
                    errorMessage = autoSaveResult.message,
                )
                deviceState.shares.remove(share)
                return
            }

            fileState.updateDesk(FileProtocol.Share, share)
            postShareViewNotification(connectDevice.name, success = true, errorMessage = null)
        } catch (e: Exception) {
            if (shouldAutoSave) {
                postShareSaveNotification(
                    deviceName = connectDevice.name,
                    savePath = resolvedSavePath,
                    isAutoSave = action == DeviceShareRequestAction.AutoSave,
                    success = false,
                    errorMessage = e.message,
                )
            } else if (action == DeviceShareRequestAction.View) {
                postShareViewNotification(connectDevice.name, success = false, errorMessage = e.message)
            }
            LogKit.e(AppStrings.ui_shared_connection_exception_arg0.format(arg0 = (e.message).toString()), e)
            throw e
        } finally {
            if (shouldAutoSave) {
                disconnect()
            }
        }
    }

    private data class AutoSaveResult(
        val success: Boolean,
        val message: String?
    )

    /**
     * 解析自动保存路径
     *
     * 优先级：
     * 1. 使用传入的 preferredPath（如果非空）
     * 2. 从数据库中读取该设备上次保存的路径
     * 3. 默认使用用户主目录
     *
     * @param deviceId 设备 ID
     * @param preferredPath 首选保存路径
     * @return 解析后的保存路径
     */
    private suspend fun resolveAutoSavePath(deviceId: String, preferredPath: String?): String {
        val trimmedPreferred = preferredPath?.trim().orEmpty()
        if (trimmedPreferred.isNotEmpty()) {
            return trimmedPreferred
        }
        val cachedPath = database.deviceReceiveShareQueries.selectById(deviceId)
            .executeAsOneOrNullAwait()
            ?.path
            .orEmpty()
        return cachedPath.ifBlank { PathUtils.getHomePath() }
    }

    /**
     * 执行自动保存传输
     *
     * 获取共享列表中的所有文件，并依次复制到本地保存路径。
     * 为每个文件创建任务并注册处理器，完成后根据结果更新任务状态。
     *
     * @param connectDevice 连接的设备信息
     * @param savePath 保存目标路径
     * @return AutoSaveResult 包含成功状态和错误信息
     */
    private suspend fun runAutoSaveTransfers(
        connectDevice: SocketDevice,
        savePath: String
    ): AutoSaveResult {
        val destFileSimpleInfo = withBlockingFileIo {
            FileUtils.getFile(FileAccessPermission.Allowed, savePath)
        }.getOrElse { failure ->
            val message = failure.message ?: AppStrings.ui_save_path_unavailable
            LogKit.e(AppStrings.ui_automatic_receipt_of_target_path_retrieval_failed_arg0.format(arg0 = (message)), failure)
            return AutoSaveResult(false, message)
        }

        val listDeferred = CompletableDeferred<Result<List<FileSimpleInfo>>>()
        getList("/") { result ->
            if (!listDeferred.isCompleted) {
                listDeferred.complete(result)
            }
        }
        val listResult = listDeferred.await()
        if (listResult.isFailure) {
            val message = listResult.exceptionOrNull()?.message ?: AppStrings.ui_failed_to_retrieve_shared_list
            LogKit.w(AppStrings.ui_shared_auto_save_get_root_list_failed_deviceid_arg0_message_arg1.format(arg0 = (connectDevice.id), arg1 = (message)))
            return AutoSaveResult(false, message)
        }
        val files = listResult.getOrDefault(emptyList())
        if (files.isEmpty()) {
            return AutoSaveResult(true, null)
        }

        val resultDeferreds = files.map { file ->
            val completion = CompletableDeferred<Result<Boolean>>()
            val targetPath = buildAutoSaveTargetPath(destFileSimpleInfo.path, file.path)
            val task = Task(
                taskType = TaskType.Copy,
                status = StatusEnum.LOADING,
                values = mapOf("path" to file.path),
                protocol = FileProtocol.Share,
                protocolId = connectDevice.id
            )
            taskState.addOrUpdate(task)
            taskState.registerTaskHandler(task) {
                val result = runCatching {
                    copyTo(
                        task,
                        file,
                        destFileSimpleInfo.copy(
                            name = file.name,
                            path = targetPath
                        )
                    )
                }.getOrElse { failure ->
                    Result.failure(failure)
                }
                if (result.isSuccess && result.getOrDefault(false)) {
                    taskState.delete(task)
                } else {
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                    LogKit.w(
                        AppStrings.ui_shared_auto_save_copy_task_failed_task_arg0_dest_arg1.format(arg0 = (task.key).toString(), arg1 = (targetPath)) +
                            "error=${result.exceptionOrNull()?.message.orEmpty()}"
                    )
                }
                if (!completion.isCompleted) {
                    completion.complete(result)
                }
            }
            completion
        }

        val results = resultDeferreds.awaitAll()
        val failureCount = results.count { item -> item.isFailure || !item.getOrDefault(false) }
        return if (failureCount == 0) {
            AutoSaveResult(true, null)
        } else {
            AutoSaveResult(false, AppStrings.ui_there_are_arg0_files_saved_unsuccessfully.format(arg0 = (failureCount).toString()))
        }
    }

    private fun buildAutoSaveTargetPath(basePath: String, sharePath: String): String {
        val separator = PathUtils.getPathSeparator()
        val normalizedBase = if (basePath.endsWith(separator) && basePath.length > separator.length) {
            basePath.dropLast(separator.length)
        } else {
            basePath
        }
        val relativePath = sharePath
            .replace('\\', '/')
            .trimStart('/')
            .split('/')
            .filter { item -> item.isNotBlank() }
            .joinToString(separator)
        if (relativePath.isBlank()) return normalizedBase
        return when {
            normalizedBase.isBlank() -> relativePath
            normalizedBase.endsWith(separator) -> normalizedBase + relativePath
            normalizedBase == separator -> normalizedBase + relativePath
            else -> normalizedBase + separator + relativePath
        }
    }

    /**
     * 发送共享保存通知
     *
     * @param deviceName 设备名称
     * @param savePath 保存路径
     * @param isAutoSave 是否为自动保存
     * @param success 操作是否成功
     * @param errorMessage 错误信息（仅失败时）
     */
    private fun postShareSaveNotification(
        deviceName: String,
        savePath: String,
        isAutoSave: Boolean,
        success: Boolean,
        errorMessage: String?,
    ) {
        val titleKey = if (success) {
            if (isAutoSave) {
                LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_AUTO_SAVE_SUCCESS_TITLE
            } else {
                LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_SUCCESS_TITLE
            }
        } else {
            if (isAutoSave) {
                LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_AUTO_SAVE_FAILURE_TITLE
            } else {
                LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_FAILURE_TITLE
            }
        }
        val messageArgs = mapOf(
            "deviceName" to deviceName,
            "savePath" to savePath,
        )
        val localizedMessage = if (success) {
            LocalizedMessage(
                key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_SUCCESS_BODY,
                args = messageArgs,
            )
        } else {
            val reason = errorMessage?.takeIf { item -> item.isNotBlank() }
            if (reason == null) {
                LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_FAILURE_BODY,
                    args = messageArgs,
                )
            } else {
                LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_FAILURE_BODY_WITH_DETAIL,
                    args = messageArgs + ("reason" to reason),
                )
            }
        }
        val bundle = RequestNotificationFactory.buildLocalizedCustomNotification(
            kind = if (isAutoSave) "device_share_auto_save" else "device_share_save",
            localizedTitle = LocalizedMessage(titleKey),
            localizedMessage = localizedMessage,
            type = if (success) NotificationType.Success else NotificationType.Error,
            localizedCategory = LocalizedMessage(LocalizedMessageKeys.CATEGORY_SHARE),
            config = NotificationFactoryConfig(sendSystemNotification = false)
        )
        RequestNotificationDispatcher.post(notificationState, bundle)
    }

    /**
     * 发送共享查看模式连接通知
     *
     * @param deviceName 设备名称
     * @param success 连接是否成功
     * @param errorMessage 错误信息（仅失败时）
     */
    private fun postShareViewNotification(
        deviceName: String,
        success: Boolean,
        errorMessage: String?,
    ) {
        val localizedTitle = LocalizedMessage(
            if (success) {
                LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_SUCCESS_TITLE
            } else {
                LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_TITLE
            }
        )
        val localizedMessage = if (success) {
            LocalizedMessage(
                key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_SUCCESS_BODY,
                args = mapOf("deviceName" to deviceName),
            )
        } else {
            val reason = errorMessage?.takeIf { item -> item.isNotBlank() }
            if (reason == null) {
                LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_BODY,
                    args = mapOf("deviceName" to deviceName),
                )
            } else {
                LocalizedMessage(
                    key = LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_BODY_WITH_DETAIL,
                    args = mapOf(
                        "deviceName" to deviceName,
                        "reason" to reason,
                    ),
                )
            }
        }
        val bundle = RequestNotificationFactory.buildLocalizedCustomNotification(
            kind = "device_share_view",
            localizedTitle = localizedTitle,
            localizedMessage = localizedMessage,
            type = if (success) NotificationType.Success else NotificationType.Error,
            localizedCategory = LocalizedMessage(LocalizedMessageKeys.CATEGORY_SHARE),
            config = notificationConfig
        )
        RequestNotificationDispatcher.post(notificationState, bundle)
    }

    /**
     * 断开共享连接
     *
     * 向服务器发送断开通知并关闭 HttpClient。
     * 采用异步方式执行，不阻塞调用者。
     *
     * @return 始终返回 true 表示断开操作已启动
     */
    fun disconnect(): Boolean {
        LogKit.d(AppStrings.ui_disconnect_shared_connection)
        if (::httpClient.isInitialized) {
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                runCatching {
                    httpClient.post("/api/share/disconnect") {
                        setFolderSpanRequestBody(ProtoBufCodec.encode(EmptyRequest()), encryptedHttpTransport)
                    }
                }
                    .onFailure { failure ->
                        LogKit.w(AppStrings.ui_shared_break_notification_failed_arg0.format(arg0 = (failure.message).toString()), failure)
                    }
                runCatching { httpClient.close() }
            }
        }
        capabilities = ShareCapabilities.LegacyReadOnly
        return true
    }

    /**
     * 取消指定批次的所有请求
     *
     * @param batchId 批次 ID
     * @param reason 取消原因，默认为"取消请求批次"
     * @return 成功取消的请求数量
     */
    suspend fun cancelBatch(batchId: String, reason: String = AppStrings.ui_cancel_request_batch): Int {
        return requestRegistry.cancelBatch(batchId, reason)
    }

    // ------------ 共享列表 / 遍历 API ------------

    /**
     * 获取共享路径下的文件/文件夹列表（一次性返回）
     *
     * @param path 共享路径（如 "/" 或 "/Movies"）
     * @param requestId 可选的请求 ID，用于追踪
     * @param batchId 可选的批次 ID，用于批量操作追踪
     * @param replyCallback 回调函数，接收文件列表结果
     */
    suspend fun getList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
        replyCallback: (Result<List<FileSimpleInfo>>) -> Unit,
    ) {
        val reply = requestRegistry.trackResult(requestId, batchId) {
            try {
                LogKit.i(AppStrings.ui_client_list_request_path_arg0.format(arg0 = (path)))
                val response = httpClient.post("/api/share/list") {
                    setFolderSpanRequestBody(ProtoBufCodec.encode(ListRequest(path)), encryptedHttpTransport)
                }
                if (!response.status.isSuccess()) {
                    val error = readHttpResponseException(response)
                    LogKit.w(AppStrings.ui_shared_list_failed_http_arg0_arg1.format(arg0 = (response.status.value).toString(), arg1 = (error.message).toString()))
                    throw error
                }

                val body = response.folderSpanBodyBytes()
                val result = decodeHttpResultBody<Map<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>>(body)

                if (result.isFailure) {
                    LogKit.w(
                        AppStrings.ui_shared_list_business_failed_path_arg0.format(arg0 = (path)) +
                            "error=${result.exceptionOrNull()?.message.orEmpty()}"
                    )
                    return@trackResult Result.failure(result.exceptionOrNull()!!)
                }

                val fileSimpleInfos = mutableListOf<FileSimpleInfo>()
                result.getOrDefault(mapOf()).forEach { (_, fileInfos) ->
                    fileSimpleInfos.addAll(
                        tagRemoteShareEntries(
                            parentPath = path,
                            shareId = currentShareId,
                            entries = fileInfos,
                        )
                    )
                }
                LogKit.d(AppStrings.ui_shared_list_successful_count_arg0.format(arg0 = (fileSimpleInfos.size).toString()))
                Result.success(fileSimpleInfos)
            } catch (e: CancellationException) {
                Result.failure(e)
            } catch (e: Exception) {
                LogKit.e(AppStrings.ui_shared_list_exception_arg0.format(arg0 = (e.message).toString()), e)
                Result.failure(e)
            }
        }

        replyCallback(reply)
    }

    private suspend fun getListResult(
        path: String,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>> {
        val deferred = CompletableDeferred<Result<List<FileSimpleInfo>>>()
        getList(path, batchId = batchId) { result ->
            if (!deferred.isCompleted) {
                deferred.complete(result)
            }
        }
        return deferred.await()
    }

    /**
     * 遍历共享路径，客户端递归请求列表接口并逐批返回结果。
     *
     * @param path 共享路径
     * @param requestId 可选的请求 ID，用于追踪
     * @param batchId 可选的批次 ID，用于批量操作追踪
     * @return Flow<Result<List<FileSimpleInfo>>> 文件信息流
     */
    fun traversePath(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Flow<Result<List<FileSimpleInfo>>> = traversePathInternal(
        path = path,
        requestId = requestId,
        batchId = batchId,
    )

    private fun traversePathInternal(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
        onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
    ): Flow<Result<List<FileSimpleInfo>>> {
        return channelFlow {
            val rootPath = normalizeSharePath(path)

            requestRegistry.track(requestId, batchId) {
                try {
                    LogKit.i(AppStrings.ui_share_traversal_client_request_path_arg0.format(arg0 = (path)))
                    collectDirectoryEntriesAdaptive(
                        root = FileSimpleInfo.pathFileSimpleInfo(rootPath).withCopy(
                            protocol = FileProtocol.Share,
                            protocolId = currentShareId,
                        ),
                        config = resolveTraversalParallelism(TraversalEndpointKind.Share),
                        pathSeparator = "/",
                        ensureRunning = {
                            currentCoroutineContext().ensureActive()
                        },
                        onScanProgress = onScanProgress,
                        onEntriesDiscovered = { entries ->
                            if (entries.isNotEmpty()) {
                                send(Result.success(entries))
                            }
                        },
                        dynamicMaxParallelismProvider = {
                            resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Share)
                        },
                        requireKnownSymbolicLinkMetadata = true,
                    ) { directory ->
                        getListResult(directory.path, batchId = batchId)
                            .map { entries ->
                                entries.map { entry -> entry.withCopy(protocol = FileProtocol.Share) }
                            }
                        }
                } catch (e: CancellationException) {
                    withContext(NonCancellable) {
                        runCatching { send(Result.failure(e)) }
                    }
                } catch (e: Exception) {
                    LogKit.e(AppStrings.ui_shared_traversal_exception_arg0.format(arg0 = (e.message).toString()), e)
                    send(Result.failure(e))
                }
            }
        }
    }

    private fun normalizeSharePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        val normalized = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return if (normalized.length > 1) normalized.trimEnd('/') else normalized
    }

    private fun transferStreamWorkerCount(chunkCount: Int): Int {
        return httpStreamWorkerCount(
            chunkCount = chunkCount,
            recommendedParallelRequests = null,
            maxParallelRequests = SHARE_COPY_STREAM_MAX_PARALLEL_REQUESTS,
        )
    }

    private fun shareStreamHardMax(chunkCount: Int): Int =
        minOf(SHARE_COPY_STREAM_MAX_PARALLEL_REQUESTS, chunkCount).coerceAtLeast(1)

    private fun shareStreamOperationConfig(chunkCount: Int): OperationParallelismConfig {
        val hardMax = shareStreamHardMax(chunkCount)
        val baseConfig = resolveOperationParallelism(TraversalEndpointKind.Share)
        return baseConfig.copy(
            initialParallelism = minOf(baseConfig.initialParallelism, hardMax),
            maxParallelism = hardMax,
            queueCapacity = maxOf(4, hardMax * 4),
            hardMaxParallelism = hardMax,
        ).normalized()
    }

    // ------------ 复制辅助（共享 -> 本地） ------------

    /**
     * 读取远端共享文件的字节区间
     *
     * 从服务器读取指定文件的指定字节范围，返回解密后的数据。
     *
     * @param path 文件路径
     * @param startOffset 起始偏移量（包含）
     * @param endOffset 结束偏移量（不包含）
     * @param requestId 可选的请求 ID，用于追踪
     * @param batchId 可选的批次 ID，用于批量操作追踪
     * @return Result<ByteArray> 包含读取到的字节数据
     */
    suspend fun readBytes(
        path: String,
        startOffset: Long,
        endOffset: Long,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<ByteArray> {
        suspend fun execute(): Result<ByteArray> =
            try {
                val response = httpClient.post("/api/share/read-bytes") {
                    accept(ContentType.Application.OctetStream)
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(ReadBytesRequest(path, startOffset, endOffset)),
                        encryptedHttpTransport
                    )
                }
                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w(AppStrings.ui_shared_read_range_failed_http_arg0_arg1.format(arg0 = (response.status.value).toString(), arg1 = (error.message).toString()))
                    throw error
                }
                updateTransferStatus(response)
                val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
                if (expectedSize > HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH.toLong()) {
                    throw Exception(AppStrings.ui_shared_read_range_exceeds_single_block_limit_arg0.format(arg0 = (HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH).toString()))
                }
                verifyPlainByteStream(response, expectedSize)
                val data = ByteArray(expectedSize.toInt())
                val channel = response.bodyAsChannel()
                var writeOffset = 0
                channel.readHttpRawByteRange(
                    expectedLength = expectedSize,
                    bufferBytes = HttpRouteClientManager.RAW_BYTE_READ_BUFFER_BYTES,
                    endOfStreamMessage = AppStrings.ui_shared_byte_stream_ends_before,
                ) { chunk ->
                    chunk.copyInto(data, destinationOffset = writeOffset)
                    writeOffset += chunk.size
                }
                Result.success(data)
            } catch (e: Exception) {
                LogKit.e(AppStrings.ui_shared_read_range_exception_arg0.format(arg0 = (e.message).toString()), e)
                Result.failure(e)
            }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    private suspend fun streamShareFileRangeToFile(
        remotePath: String,
        startOffset: Long,
        endOffset: Long,
        localPath: String,
        fileSize: Long,
        localOffset: Long = startOffset,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> {
        return streamHttpRangeToFile(
            httpClient = httpClient,
            endpoint = "/api/share/stream-file",
            requestBody = ProtoBufCodec.encode(ShareStreamFileRequest(remotePath, startOffset, endOffset)),
            expectedSize = (endOffset - startOffset).coerceAtLeast(0L),
            maxExpectedSize = SHARE_COPY_STREAM_RANGE_BYTES,
            maxExpectedSizeError = AppStrings.ui_shared_stream_reading_range_exceeds_long_stream_limit_arg0.format(arg0 = (SHARE_COPY_STREAM_RANGE_BYTES).toString()),
            localPath = localPath,
            fileSize = fileSize,
            localOffset = localOffset,
            bufferSize = SHARE_COPY_STREAM_BUFFER_BYTES,
            requestTimeoutMs = SHARE_COPY_STREAM_TIMEOUT_MS,
            connectTimeoutMs = SHARE_COPY_BLOCK_TIMEOUT_MS,
            socketTimeoutMs = SHARE_COPY_STREAM_TIMEOUT_MS,
            updateTransferStatus = ::updateTransferStatus,
            verifyByteStream = ::verifyPlainByteStream,
            encryptedTransport = encryptedHttpTransport,
            failureLogMessage = { response, error ->
                AppStrings.ui_shared_long_flow_download_failed_http_arg0_arg1.format(arg0 = (response.status.value).toString(), arg1 = (error.message).toString())
            },
            exceptionLogMessage = { error -> AppStrings.ui_shared_long_flow_download_error_arg0.format(arg0 = (error.message).toString()) },
            onBytesWritten = onBytesWritten,
        )
    }

    private suspend fun downloadShareArchiveToLocal(
        requestEntries: List<FolderSpanArchiveEntryRequest>,
        destinationRootPath: String,
        batchId: String? = null,
    ): Result<Set<String>> {
        suspend fun execute(): Result<Set<String>> =
            try {
                val request = FolderSpanArchiveDownloadRequest(
                    entries = requestEntries,
                    acceptedVersions = listOf(FolderSpanArchiveVersion.V2, FolderSpanArchiveVersion.V1),
                    acceptedCodecs = FolderSpanArchiveStreamCapabilities.local().codecs,
                )
                FolderSpanArchiveCodec.validateDownloadRequest(request)
                val response = httpClient.post("/api/share/archive-download") {
                    timeout {
                        requestTimeoutMillis = SHARE_COPY_STREAM_TIMEOUT_MS
                        connectTimeoutMillis = SHARE_COPY_BLOCK_TIMEOUT_MS
                        socketTimeoutMillis = SHARE_COPY_STREAM_TIMEOUT_MS
                    }
                    accept(ContentType.Application.OctetStream)
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(request),
                        encryptedHttpTransport,
                    )
                }

                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w(AppStrings.ui_shared_small_files_archive_download_failed_http_arg0_arg1.format(arg0 = (response.status.value).toString(), arg1 = (error.message).toString()))
                    throw error
                }

                updateTransferStatus(response)
                Result.success(
                    extractFolderSpanArchiveToLocal(
                        channel = response.bodyAsChannel(),
                        destinationRootPath = destinationRootPath,
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogKit.e(AppStrings.ui_shared_small_files_archive_download_error_arg0.format(arg0 = (e.message).toString()), e)
                Result.failure(e)
            }

        if (batchId.isNullOrBlank()) {
            return execute()
        }
        return requestRegistry.trackResult(batchId = batchId) {
            execute()
        }
    }

    /**
     * 从共享源复制文件或文件夹到本地目标
     *
     * 处理逻辑：
     * - 单文件：按并发 read-bytes 大块拉取并写入本地
     * - 空文件夹：直接创建目录
     * - 非空文件夹：先遍历获取结构，创建目录树，再并发复制所有文件
     *
     * 支持任务暂停/取消，并将操作记录到历史数据库。
     *
     * @param task 任务对象，用于进度跟踪
     * @param srcFileSimpleInfo 源文件信息
     * @param destFileSimpleInfo 目标文件信息
     * @return Result<Boolean> 复制是否成功
     */
    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo
    ): Result<Boolean> {
        try {
            LogKit.d(AppStrings.ui_shared_copy_arg0_arg1.format(arg0 = (srcFileSimpleInfo).toString(), arg1 = (destFileSimpleInfo).toString()))
            taskState.putValue(task, "path", destFileSimpleInfo.path)
            taskState.putValue(task, "progressCur", "0")

            fun markCopySuccess(src: FileSimpleInfo, dest: FileSimpleInfo) {
                taskState.removeResult(task, dest.path)
            }

            fun markCopyFailure(src: FileSimpleInfo, dest: FileSimpleInfo, message: String, fallback: String): String {
                return taskState.recordRetryFailure(
                    task = task,
                    entry = buildCopyRetryEntry(task.taskType, src, dest),
                    message = message,
                    fallback = fallback,
                )
            }

            val cancellation = CancellationException(AppStrings.message_task_cancelled)
            suspend fun ensureActive() {
                if (!taskState.awaitIfPaused(task.key)) {
                    throw cancellation
                }
                if (taskState.isTaskCancelled(task.key)) {
                    throw cancellation
                }
                ensureShareSessionActive(srcFileSimpleInfo.protocolId)
            }

            suspend fun recordHistory(success: Boolean, message: String = "") {
                val sourceShare = deviceState.shares.firstOrNull { share -> share.id == srcFileSimpleInfo.protocolId }
                withContext(Dispatchers.Default) {
                    shareHistoryStore.add(
                        ShareHistoryInput(
                            fileName = srcFileSimpleInfo.name,
                            filePath = srcFileSimpleInfo.path,
                            fileSize = srcFileSimpleInfo.size,
                            isDirectory = srcFileSimpleInfo.isDirectory,
                            sourceDeviceId = srcFileSimpleInfo.protocolId,
                            sourceDeviceName = sourceShare?.name ?: srcFileSimpleInfo.protocolId.ifBlank { AppStrings.ui_unknown_device },
                            sourceDeviceType = sourceShare?.type ?: DeviceType.JS,
                            targetDeviceId = "",
                            targetDeviceName = AppStrings.ui_me,
                            targetDeviceType = DeviceType.JS,
                            isOutgoing = false,
                            status = if (success) FileShareStatus.COMPLETED else FileShareStatus.ERROR,
                            errorMessage = message,
                            savePath = destFileSimpleInfo.path,
                        )
                    )
                }
            }

            suspend fun completeDirectCopy(): Result<Boolean> {
                ensureActive()
                taskState.putResult(task, destFileSimpleInfo.path, AppStrings.ui_copying)
                return try {
                    taskState.removeResult(task, destFileSimpleInfo.path)
                    Result.success(true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogKit.w(
                        AppStrings.ui_shared_copy_end_exception_task_arg0_dest_arg1.format(arg0 = (task.key).toString(), arg1 = (destFileSimpleInfo.path)) +
                            "error=${e.message.orEmpty()}"
                    )
                    Result.failure(e)
                }
            }

            // 单文件场景
            if (!srcFileSimpleInfo.isDirectory) {
                val totalProgressUnits = max(1, srcFileSimpleInfo.getChunkCount(SHARE_COPY_PROGRESS_BYTES))
                taskState.ensureRuntimeByteMetrics(task, srcFileSimpleInfo.size.coerceAtLeast(0L))
                taskState.putValue(task, "progressMax", totalProgressUnits.toString())
                ensureActive()
                val result = copyFileToLocalFast(
                    task,
                    srcFileSimpleInfo,
                    destFileSimpleInfo,
                    FileSimpleInfo.nullFileSimpleInfo().copy(
                        name = srcFileSimpleInfo.name,
                        description = srcFileSimpleInfo.description,
                        isDirectory = srcFileSimpleInfo.isDirectory,
                        isHidden = srcFileSimpleInfo.isHidden,
                        mineType = srcFileSimpleInfo.mineType,
                        size = srcFileSimpleInfo.size,
                        createdDate = srcFileSimpleInfo.createdDate,
                        updatedDate = srcFileSimpleInfo.updatedDate,
                    ),
                ) { current, _ ->
                    taskState.putValue(task, "progressCur", current.toString())
                }

                val finalResult = if (result.isSuccess && result.getOrDefault(false)) {
                    completeDirectCopy()
                } else {
                    result
                }
                val success = finalResult.isSuccess && finalResult.getOrDefault(false)
                val message = if (success) "" else finalResult.exceptionOrNull().toTaskFailureMessage(AppStrings.ui_copy_failed)
                if (success) {
                    markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                } else {
                    markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message, AppStrings.ui_copy_failed)
                }
                recordHistory(success, message)
                return finalResult
            }

            // 空文件夹单独处理
            if (srcFileSimpleInfo.size == 0L) {
                taskState.putValue(task, "progressMax", "1")
                ensureActive()
                taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                val result = withBlockingFileIo { FileUtils.createFolder(FileAccessPermission.Allowed, destFileSimpleInfo.path) }
                val finalResult = if (result.isSuccess && result.getOrDefault(false)) {
                    completeDirectCopy()
                } else {
                    result
                }
                taskState.putValue(task, "progressCur", "1")
                finalResult.onSuccess { created ->
                    if (created) {
                        taskState.removeResult(task, "")
                        markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                    } else {
                        markCopyFailure(
                            srcFileSimpleInfo,
                            destFileSimpleInfo,
                            AppStrings.ui_creation_failed,
                            AppStrings.ui_creation_failed,
                        )
                    }
                }.onFailure { failure ->
                    markCopyFailure(
                        srcFileSimpleInfo,
                        destFileSimpleInfo,
                        failure.message.orEmpty(),
                        AppStrings.ui_creation_failed,
                    )
                }
                val success = finalResult.isSuccess && finalResult.getOrDefault(false)
                val message = if (success) "" else finalResult.exceptionOrNull().toTaskFailureMessage(AppStrings.ui_creation_failed)
                recordHistory(success, message)
                return finalResult
            }

            taskState.putCopyScanProgress(task)
            taskState.ensureRuntimeByteMetrics(task, 0L)
            taskState.putValue(task, "progressCur", "0")
            val progressMutex = Mutex()
            val progressState = ShareCopyProgressState()

            suspend fun updateProgress(success: Boolean, path: String, message: String = "") {
                progressMutex.withLock {
                    progressState.processed++
                    if (success) {
                        progressState.successCount++
                        if (message.isNotEmpty()) {
                            taskState.putResult(task, path, message)
                        } else {
                            taskState.removeResult(task, path)
                        }
                    } else {
                        progressState.failureCount++
                        val errorText = message.ifEmpty { AppStrings.ui_copy_failed }
                        taskState.putResult(task, path, errorText)
                        if (progressState.firstFailedPath == null) {
                            progressState.firstFailedPath = path
                        }
                        if (progressState.firstError == null) {
                            progressState.firstError = errorText
                        }
                    }
                    taskState.putValue(task, "progressCur", progressState.processed.toString())
                }
            }

            suspend fun registerPlannedEntries(count: Int) {
                if (count <= 0) return
                progressMutex.withLock {
                    progressState.plannedEntries += count
                    taskState.putCopyScanProgress(task, progressState.plannedEntries)
                }
            }

            taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
            val rootResult = withBlockingFileIo { FileUtils.createFolder(FileAccessPermission.Allowed, destFileSimpleInfo.path) }
            if (rootResult.isFailure || !rootResult.getOrDefault(false)) {
                val message = rootResult.exceptionOrNull().toTaskFailureMessage(AppStrings.ui_folder_creation_failed)
                markCopyFailure(
                    srcFileSimpleInfo,
                    destFileSimpleInfo,
                    message.ifEmpty { AppStrings.ui_folder_creation_failed },
                    AppStrings.ui_folder_creation_failed,
                )
                recordHistory(false, message)
                return Result.failure(
                    rootResult.exceptionOrNull() ?: Exception(AppStrings.ui_folder_creation_failed)
                )
            }

            suspend fun processDirectoryEntry(entry: FileSimpleInfo) {
                ensureActive()
                val normalizedEntry = entry.withCopy(path = entry.path.replaceFirst(srcFileSimpleInfo.path, ""))
                val destPath = destFileSimpleInfo.path + normalizedEntry.path
                val visibleDestPath = destFileSimpleInfo.path + normalizedEntry.path
                taskState.putCreatingFolderProgress(task, visibleDestPath)
                val result = withBlockingFileIo { FileUtils.createFolder(FileAccessPermission.Allowed, destPath) }
                result.fold(
                    onSuccess = { created ->
                        if (created) {
                            markCopySuccess(
                                src = buildRetryFileSimpleInfo(
                                    path = srcFileSimpleInfo.path + normalizedEntry.path,
                                    protocol = srcFileSimpleInfo.protocol,
                                    protocolId = srcFileSimpleInfo.protocolId,
                                    isDirectory = true,
                                ),
                                dest = buildRetryFileSimpleInfo(
                                    path = visibleDestPath,
                                    protocol = destFileSimpleInfo.protocol,
                                    protocolId = destFileSimpleInfo.protocolId,
                                    isDirectory = true,
                                ),
                            )
                        } else {
                            markCopyFailure(
                                src = buildRetryFileSimpleInfo(
                                    path = srcFileSimpleInfo.path + normalizedEntry.path,
                                    protocol = srcFileSimpleInfo.protocol,
                                    protocolId = srcFileSimpleInfo.protocolId,
                                    isDirectory = true,
                                ),
                                dest = buildRetryFileSimpleInfo(
                                    path = visibleDestPath,
                                    protocol = destFileSimpleInfo.protocol,
                                    protocolId = destFileSimpleInfo.protocolId,
                                    isDirectory = true,
                                ),
                                message = AppStrings.ui_creation_failed,
                                fallback = AppStrings.ui_creation_failed,
                            )
                        }
                        updateProgress(created, visibleDestPath, if (created) "" else AppStrings.ui_creation_failed)
                    },
                    onFailure = { failure ->
                        markCopyFailure(
                            src = buildRetryFileSimpleInfo(
                                path = srcFileSimpleInfo.path + normalizedEntry.path,
                                protocol = srcFileSimpleInfo.protocol,
                                protocolId = srcFileSimpleInfo.protocolId,
                                isDirectory = true,
                            ),
                            dest = buildRetryFileSimpleInfo(
                                path = visibleDestPath,
                                protocol = destFileSimpleInfo.protocol,
                                protocolId = destFileSimpleInfo.protocolId,
                                isDirectory = true,
                            ),
                            message = failure.message.orEmpty(),
                            fallback = AppStrings.ui_creation_failed,
                        )
                        updateProgress(false, visibleDestPath, failure.message.orEmpty())
                    }
                )
            }

            suspend fun copyFileEntry(entry: FileSimpleInfo) {
                ensureActive()
                val normalizedEntry = entry.withCopy(path = entry.path.replaceFirst(srcFileSimpleInfo.path, ""))
                val destPath = destFileSimpleInfo.path + normalizedEntry.path
                val result = copyFileToLocalFast(
                    task = task,
                    srcFileSimpleInfo = srcFileSimpleInfo,
                    destFileSimpleInfo = destFileSimpleInfo,
                    fileSimpleInfo = normalizedEntry,
                )
                val success = result.isSuccess && result.getOrDefault(false)
                val message = if (success) "" else result.exceptionOrNull().toTaskFailureMessage(AppStrings.ui_copy_failed)
                if (success) {
                    markCopySuccess(
                        src = normalizedEntry.copy(
                            path = srcFileSimpleInfo.path + normalizedEntry.path,
                            protocol = srcFileSimpleInfo.protocol,
                            protocolId = srcFileSimpleInfo.protocolId,
                        ),
                        dest = buildRetryFileSimpleInfo(
                            path = destPath,
                            protocol = destFileSimpleInfo.protocol,
                            protocolId = destFileSimpleInfo.protocolId,
                            isDirectory = false,
                        ),
                    )
                } else {
                    markCopyFailure(
                        src = normalizedEntry.copy(
                            path = srcFileSimpleInfo.path + normalizedEntry.path,
                            protocol = srcFileSimpleInfo.protocol,
                            protocolId = srcFileSimpleInfo.protocolId,
                        ),
                        dest = buildRetryFileSimpleInfo(
                            path = destPath,
                            protocol = destFileSimpleInfo.protocol,
                            protocolId = destFileSimpleInfo.protocolId,
                            isDirectory = false,
                        ),
                        message = message,
                        fallback = AppStrings.ui_copy_failed,
                    )
                }
                updateProgress(success, destPath, message)
            }

            suspend fun copyArchiveBatchToLocal(batch: SmallFileArchiveBatch<FileSimpleInfo>) {
                ensureActive()
                val result = downloadShareArchiveToLocal(
                    requestEntries = batch.requestEntries,
                    destinationRootPath = destFileSimpleInfo.path,
                    batchId = "share-copy-archive-download:${task.key}",
                )
                if (result.isFailure) {
                    LogKit.w(AppStrings.ui_shared_small_files_archive_download_failed_revert_incomplete_entries_to.format(arg0 = (result.exceptionOrNull()?.message.orEmpty())))
                }
                val completed = result.getOrDefault(emptySet()) +
                    result.exceptionOrNull()?.completedArchiveRelativePaths().orEmpty()
                batch.items.forEach { entry ->
                    ensureActive()
                    val normalizedEntry = entry.withCopy(path = entry.path.replaceFirst(srcFileSimpleInfo.path, ""))
                    val relativePath = shareArchiveRelativePath(normalizedEntry.path)
                    val destPath = destFileSimpleInfo.path + normalizedEntry.path
                    if (relativePath in completed) {
                        markCopySuccess(
                            src = normalizedEntry.copy(
                                path = srcFileSimpleInfo.path + normalizedEntry.path,
                                protocol = srcFileSimpleInfo.protocol,
                                protocolId = srcFileSimpleInfo.protocolId,
                            ),
                            dest = buildRetryFileSimpleInfo(
                                path = destPath,
                                protocol = destFileSimpleInfo.protocol,
                                protocolId = destFileSimpleInfo.protocolId,
                                isDirectory = false,
                            ),
                        )
                        updateProgress(true, destPath)
                    } else {
                        copyFileEntry(entry)
                    }
                }
            }

            suspend fun enqueueTraversalBatch(
                entries: List<FileSimpleInfo>,
            ) {
                if (entries.isEmpty()) return
                val normalizedEntries = entries.sortedWith(
                    compareBy<FileSimpleInfo> { item -> !item.isDirectory }
                        .thenBy { item -> item.path.pathLevel() }
                )
                registerPlannedEntries(normalizedEntries.size)
                normalizedEntries.filter { it.isDirectory }.forEach { entry ->
                    processDirectoryEntry(entry)
                }
                val files = normalizedEntries.filterNot { it.isDirectory }
                files.forEach { entry ->
                    ensureActive()
                    progressState.plannedBytes += entry.size.coerceAtLeast(0L)
                    taskState.updateRuntimeByteMetrics(task, progressState.plannedBytes)
                }
                taskState.removeResult(task, "")
                val archiveSelection = if (shouldUseShareArchiveTransfer(encryptedHttpTransport)) {
                    selectSmallFileArchiveBatches(
                        items = files,
                        sourcePath = { entry ->
                            val normalizedEntry = entry.withCopy(path = entry.path.replaceFirst(srcFileSimpleInfo.path, ""))
                            srcFileSimpleInfo.path + normalizedEntry.path
                        },
                        relativePath = { entry ->
                            val normalizedEntry = entry.withCopy(path = entry.path.replaceFirst(srcFileSimpleInfo.path, ""))
                            shareArchiveRelativePath(normalizedEntry.path)
                        },
                        size = { entry -> entry.size },
                        hidden = { entry -> entry.isHidden },
                        mimeType = { entry -> entry.mineType },
                        modifiedTimeMillis = { entry -> entry.updatedDate },
                    )
                } else {
                    null
                }
                val baseOperationConfig = resolveOperationParallelism(TraversalEndpointKind.Share)
                archiveSelection?.let { selection ->
                    val batchCount = selection.batches.size
                    if (batchCount > 0) {
                        val archivedFileCount = selection.batches.sumOf { batch -> batch.items.size }
                        val archivedBytes = selection.batches.sumOf { batch ->
                            batch.items.sumOf { entry -> entry.size.coerceAtLeast(0L) }
                        }
                        val batchConfig = archiveTransferBatchOperationConfig(baseOperationConfig, batchCount)
                        LogKit.i(
                            AppStrings.ui_shared_small_file_batch_plan_files_arg0_archived_arg1.format(arg0 = (files.size).toString(), arg1 = (archivedFileCount).toString()) +
                                "remaining=${selection.remainingItems.size}, batches=$batchCount, bytes=$archivedBytes, " +
                                "parallel=${batchConfig.initialParallelism}/${batchConfig.hardMaxParallelism}, encrypted=$encryptedHttpTransport"
                        )
                        processItemsAdaptive(
                            items = selection.batches,
                            config = batchConfig,
                            ensureRunning = { ensureActive() },
                            dynamicMaxParallelismProvider = {
                                archiveTransferBatchRuntimeMax(
                                    runtimeMaxParallelism = resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Share),
                                    batchCount = batchCount,
                                )
                            },
                        ) { batch ->
                            copyArchiveBatchToLocal(batch)
                        }
                    } else if (files.size >= 2) {
                        LogKit.i(
                            AppStrings.ui_shared_small_files_archive_files_arg0_remaining_arg1.format(arg0 = (files.size).toString(), arg1 = (selection.remainingItems.size).toString()) +
                                "encrypted=$encryptedHttpTransport"
                        )
                    }
                } ?: run {
                    if (files.size >= 2) {
                        LogKit.i(AppStrings.ui_shared_files_not_enabled_files_arg0_encrypted_arg1.format(arg0 = (files.size).toString(), arg1 = (encryptedHttpTransport).toString()))
                    }
                }
                processItemsAdaptive(
                    items = archiveSelection?.remainingItems ?: files,
                    config = baseOperationConfig,
                    ensureRunning = { ensureActive() },
                    dynamicMaxParallelismProvider = {
                        resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Share)
                    },
                ) { entry ->
                    copyFileEntry(entry)
                }
            }

            try {
                val traversalEntries = mutableListOf<FileSimpleInfo>()
                traversePathInternal(
                    path = srcFileSimpleInfo.path,
                    onScanProgress = taskState.buildCopyScanProgressPublisher(task),
                ).collect { result ->
                    ensureActive()
                    if (result.isSuccess) {
                        traversalEntries += result.getOrDefault(emptyList())
                    } else {
                        throw (result.exceptionOrNull() ?: Exception(AppStrings.ui_failed_read_source_directory))
                    }
                }
                enqueueTraversalBatch(traversalEntries)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.toTaskFailureMessage(AppStrings.ui_failed_read_source_directory)
                markCopyFailure(
                    srcFileSimpleInfo,
                    destFileSimpleInfo,
                    message,
                    AppStrings.ui_failed_read_source_directory,
                )
                recordHistory(false, message)
                return Result.failure(e)
            }

            taskState.removeResult(task, "")
            if (progressState.plannedEntries == 0) {
                taskState.putValue(task, "progressMax", "1")
                taskState.putValue(task, "progressCur", "1")
                val completeResult = completeDirectCopy()
                val success = completeResult.isSuccess && completeResult.getOrDefault(false)
                val message = if (success) "" else completeResult.exceptionOrNull()
                    .toTaskFailureMessage(AppStrings.task_finalize_copy_failed)
                if (success) {
                    markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                } else {
                    markCopyFailure(
                        srcFileSimpleInfo,
                        destFileSimpleInfo,
                        message,
                        AppStrings.task_finalize_copy_failed,
                    )
                }
                recordHistory(success, message)
                return completeResult
            }
            val historySuccess = progressState.failureCount == 0 && progressState.successCount == progressState.plannedEntries
            if (!historySuccess) {
                val summary = buildBatchTaskFailureMessage(
                    operation = AppStrings.ui_copy,
                    failureCount = progressState.failureCount,
                    firstFailedPath = progressState.firstFailedPath,
                    firstError = progressState.firstError,
                )
                taskState.putResult(task, destFileSimpleInfo.path, summary)
                recordHistory(false, summary)
                return Result.failure(Exception(summary))
            }
            val completeResult = completeDirectCopy()
            if (completeResult.isFailure || !completeResult.getOrDefault(false)) {
                val message = completeResult.exceptionOrNull()
                    .toTaskFailureMessage(AppStrings.task_finalize_copy_failed)
                markCopyFailure(
                    srcFileSimpleInfo,
                    destFileSimpleInfo,
                    message,
                    AppStrings.task_finalize_copy_failed,
                )
                recordHistory(false, message)
                return completeResult
            }
            markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
            recordHistory(true, "")
            return completeResult
        } catch (e: CancellationException) {
            return Result.failure(e)
        }
    }

    /**
     * 复制单个文件（支持目录模式下的子文件）
     *
     * 采用并发大段流式拉取 + 单文件句柄偏移写入。
     * 每条流读取 4MB 连续范围，流内用 1MB 缓冲，任务内最多 16 条流并发。
     *
     * @param task 任务对象，用于进度跟踪
     * @param srcFileSimpleInfo 源文件根路径信息
     * @param destFileSimpleInfo 目标文件根路径信息
     * @param fileSimpleInfo 要复制的文件信息（相对路径）
     * @param onProgress 可选的进度回调函数，参数为 (当前块数, 总块数)
     * @return Result<Boolean> 写入是否成功
     */
    private suspend fun copyFileToLocalFast(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
        fileSimpleInfo: FileSimpleInfo,
        visibleDestFileSimpleInfo: FileSimpleInfo = destFileSimpleInfo,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<Boolean> {
        val srcPath = srcFileSimpleInfo.path + fileSimpleInfo.path
        val destPath = destFileSimpleInfo.path + fileSimpleInfo.path
        val visibleDestPath = visibleDestFileSimpleInfo.path + fileSimpleInfo.path
        try {
            taskState.putValue(task, "path", visibleDestPath)

            val cancellation = CancellationException(AppStrings.message_task_cancelled)
            suspend fun ensureActive() {
                if (!taskState.awaitIfPaused(task.key)) {
                    throw cancellation
                }
                if (taskState.isTaskCancelled(task.key)) {
                    throw cancellation
                }
                ensureShareSessionActive(srcFileSimpleInfo.protocolId)
            }

            val totalBytes = fileSimpleInfo.size.coerceAtLeast(0L)
            taskState.startRuntimeByteItem(task, visibleDestPath, totalBytes)

            if (fileSimpleInfo.size == 0L) {
                ensureActive()
                val result = withBlockingFileIo { FileUtils.createFile(FileAccessPermission.Allowed, destPath) }
                result.onSuccess { created ->
                    if (created) {
                        taskState.finishRuntimeByteItem(task, visibleDestPath, totalBytes)
                        taskState.removeResult(task, visibleDestPath)
                    } else {
                        taskState.clearRuntimeByteItem(task, visibleDestPath)
                        taskState.putResult(task, visibleDestPath, AppStrings.ui_creation_failed)
                    }
                    onProgress?.invoke(1, 1)
                }.onFailure { failure ->
                    taskState.clearRuntimeByteItem(task, visibleDestPath)
                    taskState.putResult(task, visibleDestPath, failure.toTaskFailureMessage(AppStrings.ui_creation_failed))
                }
                return result
            }
            val totalUnits = max(1, fileSimpleInfo.getChunkCount(SHARE_COPY_PROGRESS_BYTES))

            val progressMutex = Mutex()
            val startMs = getTimeMillis()
            val rateSampler = TaskProgressRateSampler(initialAt = startMs)
            var lastLogMs = startMs
            var doneBytes = 0L

            suspend fun emitProgress(bytesProcessed: Long = 0L, force: Boolean = false) {
                progressMutex.withLock {
                    doneBytes = (doneBytes + bytesProcessed).coerceAtMost(totalBytes)
                    val currentUnits = if (doneBytes <= 0L) {
                        0
                    } else {
                        ((doneBytes + SHARE_COPY_PROGRESS_BYTES - 1L) / SHARE_COPY_PROGRESS_BYTES)
                            .toInt()
                            .coerceAtMost(totalUnits)
                    }
                    val now = getTimeMillis()
                    val isComplete = doneBytes >= totalBytes
                    if (force || isComplete || now - lastLogMs >= 1000) {
                        val rateSample = rateSampler.update(
                            completed = doneBytes,
                            total = totalBytes,
                            now = now,
                            force = force || isComplete,
                        )
                        val resultText =
                            AppStrings.message_task_progress_with_metrics.format(
                                progress = AppStrings.ui_download_progress,
                                percent = doneBytes.formatPercent(totalBytes),
                                current = doneBytes.formatBytes(),
                                total = totalBytes.formatBytes(),
                                speed = rateSample.speedPerSecond.formatSpeed(),
                                remaining = rateSample.etaMs.formatDuration(),
                            )
                        LogKit.i(resultText)
                        taskState.putResult(task, visibleDestPath, resultText)
                        taskState.putRuntimeByteProgress(task, visibleDestPath, doneBytes)
                        onProgress?.invoke(if (force || isComplete) totalUnits else currentUnits, totalUnits)
                        lastLogMs = now
                    }
                }
            }

            taskState.putResult(
                task,
                visibleDestPath,
                AppStrings.task_start_operation.format(operation = AppStrings.ui_download),
            )

            val prepareResult = withBlockingFileIo { FileUtils.createFile(FileAccessPermission.Allowed, destPath) }
            if (prepareResult.isFailure || !prepareResult.getOrDefault(false)) {
                val error = prepareResult.exceptionOrNull() ?: Exception(AppStrings.ui_creation_failed)
                taskState.putResult(task, visibleDestPath, error.toTaskFailureMessage(AppStrings.ui_creation_failed))
                return Result.failure(error)
            }

            val streamChunkSize = SHARE_COPY_STREAM_TARGET_RANGE_BYTES
            val streamChunkCount = httpSegmentCount(totalBytes, streamChunkSize)
            val streamWorkerCount = transferStreamWorkerCount(streamChunkCount)
            val streamWrittenBytes = LongArray(streamChunkCount)
            val failureMutex = Mutex()
            var firstFailure: Throwable? = null

            suspend fun recordFailure(error: Throwable) {
                failureMutex.withLock {
                    if (firstFailure == null) {
                        firstFailure = error
                    }
                }
            }

            val streamOk = processHttpChunksUntilFailure(
                chunkCount = streamChunkCount,
                parallelism = streamWorkerCount,
                ensureActive = { ensureActive() },
                operationConfig = shareStreamOperationConfig(streamChunkCount),
                dynamicMaxParallelismProvider = {
                    minOf(
                        shareStreamHardMax(streamChunkCount),
                        resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Share),
                    ).coerceAtLeast(1)
                },
            ) { segmentIndex ->
                ensureActive()
                val startOffset = segmentIndex * streamChunkSize.toLong()
                val endOffset = (startOffset + streamChunkSize.toLong()).coerceAtMost(totalBytes)
                val expectedBytes = endOffset - startOffset
                delayForHttpTransferBackoff(transferStatus())
                val streamResult = streamShareFileRangeToFile(
                    remotePath = srcPath,
                    startOffset = startOffset,
                    endOffset = endOffset,
                    localPath = destPath,
                    fileSize = totalBytes,
                    localOffset = startOffset,
                ) { offset, bytesWritten ->
                    ensureActive()
                    val segmentProgress = ((offset - startOffset) + bytesWritten)
                        .coerceAtLeast(0L)
                        .coerceAtMost(expectedBytes)
                    val delta = segmentProgress - streamWrittenBytes[segmentIndex]
                    if (delta > 0L) {
                        streamWrittenBytes[segmentIndex] = segmentProgress
                        emitProgress(delta)
                    }
                }
                if (streamResult.isFailure || !streamResult.getOrDefault(false)) {
                    val error = streamResult.exceptionOrNull() ?: Exception(AppStrings.file_read_failed)
                    recordFailure(error)
                    taskState.putResult(task, visibleDestPath, error.toTaskFailureMessage(AppStrings.file_read_failed))
                    LogKit.w(AppStrings.ui_shared_long_flow_download_segment_failed_task_arg0_dest_arg1_error_arg2.format(arg0 = (task.key).toString(), arg1 = (visibleDestPath), arg2 = (error.message).toString()))
                    return@processHttpChunksUntilFailure false
                }
                val missingProgress = expectedBytes - streamWrittenBytes[segmentIndex]
                if (missingProgress > 0L) {
                    streamWrittenBytes[segmentIndex] = expectedBytes
                    emitProgress(missingProgress)
                }
                true
            }

            if (!streamOk) {
                val error = firstFailure ?: Exception(AppStrings.file_read_failed)
                taskState.clearRuntimeByteItem(task, visibleDestPath)
                taskState.putResult(task, visibleDestPath, error.toTaskFailureMessage(AppStrings.file_read_failed))
                return Result.failure(error)
            }

            emitProgress(force = true)
            taskState.finishRuntimeByteItem(task, visibleDestPath, totalBytes)
            taskState.removeResult(task, visibleDestPath)
            return Result.success(true)
        } catch (e: CancellationException) {
            taskState.clearRuntimeByteItem(task, visibleDestPath)
            return Result.failure(e)
        } catch (e: Exception) {
            taskState.clearRuntimeByteItem(task, visibleDestPath)
            taskState.putResult(task, visibleDestPath, e.toTaskFailureMessage(AppStrings.ui_file_download_failed))
            LogKit.e(AppStrings.ui_shared_file_download_error_task_arg0_dest_arg1_error_arg2.format(arg0 = (task.key).toString(), arg1 = (visibleDestPath), arg2 = (e.message).toString()), e)
            return Result.failure(e)
        }
    }
}
