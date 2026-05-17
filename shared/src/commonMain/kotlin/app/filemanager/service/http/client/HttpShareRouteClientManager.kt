package app.filemanager.service.http.client

import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.*
import app.filemanager.getSocketDevice
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.notification.NotificationFactoryConfig
import app.filemanager.notification.RequestNotificationDispatcher
import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.service.data.*
import app.filemanager.service.http.tls.TrustedDeviceCertificateStore
import app.filemanager.service.http.transfer.HttpFileTransferStatus
import app.filemanager.service.http.transfer.HttpFileTransferStatusHeaders
import app.filemanager.service.http.transfer.delayForHttpTransferBackoff
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.*
import app.filemanager.utils.*
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.protobuf.*
import io.ktor.util.date.*
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.EOFException
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.math.max

private const val SHARE_COPY_PREFETCH_QUEUE_CAPACITY = 32
private const val SHARE_COPY_PREFETCH_FILE_WORKERS = 4
private val SHARE_COPY_STREAM_BUFFER_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_BUFFER_BYTES
private val SHARE_COPY_STREAM_RANGE_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong()
private val SHARE_COPY_STREAM_TARGET_RANGE_BYTES = HttpRouteClientManager.DEVICE_DIRECT_STREAM_TARGET_RANGE_BYTES
private val SHARE_COPY_STREAM_MAX_PARALLEL_REQUESTS = HttpRouteClientManager.DEVICE_DIRECT_STREAM_PARALLEL_REQUESTS
private const val SHARE_COPY_STREAM_TIMEOUT_MS = 120_000L
private const val SHARE_COPY_BLOCK_TIMEOUT_MS = 20_000L
private const val SHARE_COPY_PROGRESS_BYTES = 1024 * 1024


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
    private val database by inject<FileManagerDatabase>()
    private val notificationState by inject<NotificationState>()
    private val notificationConfig = NotificationFactoryConfig()

    internal val requestRegistry = HttpClientRequestRegistry()
    private var latestTransferStatus: HttpFileTransferStatus = HttpFileTransferStatus.default()

    private fun updateTransferStatus(response: HttpResponse) {
        HttpFileTransferStatusHeaders.parse { name -> response.headers[name] }?.let { status ->
            latestTransferStatus = status
        }
    }

    private fun verifyEncryptedByteStream(response: HttpResponse, expectedPlainLength: Long) {
        val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (contentLength != null && contentLength != expectedPlainLength) {
            throw Exception("共享读取长度不匹配: expect=$expectedPlainLength, header=$contentLength")
        }
    }

    private suspend fun <T> withBlockingFileIo(block: () -> T): T = withContext(Dispatchers.Default) {
        block()
    }

    private lateinit var httpClient: HttpClient
    var token: String = ""

    private fun ensureShareSessionActive(shareId: String) {
        if (shareId.isBlank()) return
        if (deviceState.shares.none { share -> share.id == shareId }) {
            throw ShareSessionUnavailableException()
        }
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
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun share(
        connectDevice: SocketDevice,
        requestId: String? = null,
        batchId: String? = null,
        action: DeviceShareRequestAction = DeviceShareRequestAction.View,
        savePath: String? = null,
    ) {
        if (action == DeviceShareRequestAction.Reject || action == DeviceShareRequestAction.AutoReject) {
            LogKit.w("共享连接已跳过: action=$action, deviceId=${connectDevice.id}")
            return
        }
        val shouldAutoSave = action == DeviceShareRequestAction.Save || action == DeviceShareRequestAction.AutoSave
        val resolvedSavePath = if (shouldAutoSave) {
            resolveAutoSavePath(connectDevice.id, savePath)
        } else {
            ""
        }
        val tlsFingerprint = connectDevice.normalizedTlsFingerprint()
        if (tlsFingerprint.isBlank()) {
            throw IllegalStateException("共享设备缺少 TLS 证书指纹，无法建立 HTTPS 连接")
        }
        if (TrustedDeviceCertificateStore.has(connectDevice.id) &&
            !TrustedDeviceCertificateStore.verify(connectDevice.id, tlsFingerprint)
        ) {
            throw IllegalStateException("共享设备 TLS 证书指纹不匹配")
        }
        val baseUrl = connectDevice.httpsBaseUrl()
        LogKit.i("发起共享连接: deviceId=${connectDevice.id}, baseUrl=$baseUrl")

        try {
            // 第一步：无鉴权临时客户端请求令牌
            val tempClient = createHttpClient(baseUrl, tlsFingerprint)
            val connectResponse = requestRegistry.trackResult(requestId, batchId) {
                runCatching {
                    val response = tempClient.post("/api/share/connect") {
                        setBody(CryptoProtoBuf.encode(DeviceConnectRequest(getSocketDevice())))
                    }
                    if (!response.status.isSuccess()) {
                        val error = readHttpResponseException(response)
                        LogKit.w("共享连接失败: HTTP ${response.status.value} ${error.message}")
                        throw error
                    }
                    val bytes = response.body<ByteArray>()
                    CryptoProtoBuf.decode<Pair<DeviceConnectType, String>>(bytes)
                }
            }
            tempClient.close()

            val (connectType, t) = connectResponse.getOrElse { item -> throw item }
            token =
                if (connectType == DeviceConnectType.APPROVED || connectType == DeviceConnectType.AUTO_CONNECT) t else ""
            LogKit.d("共享连接结果: type=$connectType, tokenLen=${token.length}")

            if (token.isEmpty()) {
                val reason = if (connectType == DeviceConnectType.REJECTED ||
                    connectType == DeviceConnectType.PERMANENTLY_BANNED
                ) {
                    "对方拒绝连接"
                } else {
                    "连接未获批准"
                }
                throw Exception(reason)
            }
            TrustedDeviceCertificateStore.save(connectDevice.id, tlsFingerprint)

            // 第二步：如果获批，则用 token 创建带鉴权客户端
            httpClient = createHttpClient(baseUrl, tlsFingerprint, token)
            LogKit.i("共享连接建立成功: shareId=${connectDevice.id}")

            val share = connectDevice.toShare(this)
            deviceState.shares.add(share)
            LogKit.i("共享连接建立成功，已加入桌面: shareId=${share.id}")

            if (shouldAutoSave) {
                val autoSaveResult = runAutoSaveTransfers(connectDevice, resolvedSavePath)
                postShareSaveNotification(
                    deviceName = connectDevice.name,
                    savePath = resolvedSavePath,
                    isAutoSave = action == DeviceShareRequestAction.AutoSave,
                    success = autoSaveResult.success,
                    errorMessage = autoSaveResult.message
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
                    errorMessage = e.message
                )
            } else if (action == DeviceShareRequestAction.View) {
                postShareViewNotification(connectDevice.name, success = false, errorMessage = e.message)
            }
            LogKit.e("共享连接异常: ${e.message}", e)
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
            FileUtils.getFile(savePath)
        }.getOrElse { failure ->
            val message = failure.message ?: "保存路径不可用"
            LogKit.e("自动接收目标路径获取失败: $message", failure)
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
            val message = listResult.exceptionOrNull()?.message ?: "获取共享列表失败"
            LogKit.w("共享自动保存获取根列表失败: deviceId=${connectDevice.id}, message=$message")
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
                        "共享自动保存复制任务失败: task=${task.key}, dest=$targetPath, " +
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
            AutoSaveResult(false, "共有${failureCount}个文件保存失败")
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
        errorMessage: String?
    ) {
        val title = if (success) {
            if (isAutoSave) "设备分享自动保存完成" else "设备分享保存完成"
        } else {
            if (isAutoSave) "设备分享自动保存失败" else "设备分享保存失败"
        }
        val message = if (success) {
            "来自 $deviceName 的文件已保存到: $savePath"
        } else {
            val reason = errorMessage?.takeIf { item -> item.isNotBlank() } ?: "保存失败"
            "来自 $deviceName 的文件保存失败: $reason\n保存路径: $savePath"
        }
        val bundle = RequestNotificationFactory.buildCustomNotification(
            kind = if (isAutoSave) "device_share_auto_save" else "device_share_save",
            title = title,
            message = message,
            type = if (success) NotificationType.Success else NotificationType.Error,
            category = "分享",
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
        errorMessage: String?
    ) {
        val title = if (success) "设备分享连接成功" else "设备分享连接失败"
        val message = if (success) {
            "已连接到 $deviceName 的共享内容。"
        } else {
            val reason = errorMessage?.takeIf { item -> item.isNotBlank() } ?: "连接失败"
            "无法连接到 $deviceName: $reason"
        }
        val bundle = RequestNotificationFactory.buildCustomNotification(
            kind = "device_share_view",
            title = title,
            message = message,
            type = if (success) NotificationType.Success else NotificationType.Error,
            category = "分享",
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
        LogKit.d("断开共享连接")
        if (::httpClient.isInitialized) {
            CoroutineScope(Dispatchers.Default).launch {
                runCatching {
                    httpClient.post("/api/share/disconnect") {
                        setBody(CryptoProtoBuf.encode(EmptyRequest()))
                    }
                }
                    .onFailure { failure ->
                        LogKit.w("共享断开通知失败: ${failure.message}", failure)
                    }
                runCatching { httpClient.close() }
            }
        }
        return true
    }

    /**
     * 取消指定的请求
     *
     * @param requestId 要取消的请求 ID
     * @param reason 取消原因，默认为"取消请求"
     * @return 是否成功取消该请求
     */
    suspend fun cancelRequest(requestId: String, reason: String = "取消请求"): Boolean {
        return requestRegistry.cancelRequest(requestId, reason)
    }

    /**
     * 取消指定批次的所有请求
     *
     * @param batchId 批次 ID
     * @param reason 取消原因，默认为"取消请求批次"
     * @return 成功取消的请求数量
     */
    suspend fun cancelBatch(batchId: String, reason: String = "取消请求批次"): Int {
        return requestRegistry.cancelBatch(batchId, reason)
    }

    /**
     * 取消所有正在进行的请求
     *
     * @param reason 取消原因，默认为"取消所有请求"
     * @return 成功取消的请求总数
     */
    suspend fun cancelAllRequests(reason: String = "取消所有请求"): Int {
        return requestRegistry.cancelAll(reason)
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
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun getList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
        replyCallback: (Result<List<FileSimpleInfo>>) -> Unit,
    ) {
        val reply = requestRegistry.trackResult(requestId, batchId) {
            try {
                LogKit.i("共享列表请求（客户端）: path=$path")
                val response = httpClient.post("/api/share/list") {
                    setBody(CryptoProtoBuf.encode(ListRequest(path)))
                }
                if (!response.status.isSuccess()) {
                    val error = readHttpResponseException(response)
                    LogKit.w("共享列表失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                val body = response.body<ByteArray>()
                val result =
                    CryptoProtoBuf.decode<SerializableResult<Map<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>>>(
                        body
                    )
                        .toResult()

                if (result.isFailure) {
                    LogKit.w(
                        "共享列表业务失败: path=$path, " +
                            "error=${result.exceptionOrNull()?.message.orEmpty()}"
                    )
                    return@trackResult Result.failure(result.exceptionOrNull()!!)
                }

                val fileSimpleInfos = mutableListOf<FileSimpleInfo>()
                result.getOrDefault(mapOf()).forEach { (protocol, fileInfos) ->
                    for (info in fileInfos) {
                        fileSimpleInfos.add(info.apply {
                            this.protocol = protocol.first
                            this.protocolId = protocol.second
                            this.path = path + this.path
                        })
                    }
                }
                LogKit.d("共享列表成功: count=${fileSimpleInfos.size}")
                Result.success(fileSimpleInfos)
            } catch (e: CancellationException) {
                Result.failure(e)
            } catch (e: Exception) {
                LogKit.e("共享列表异常: ${e.message}", e)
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
    ): Flow<Result<List<FileSimpleInfo>>> {
        return channelFlow {
            val rootPath = normalizeSharePath(path)
            val pending = ArrayDeque<String>()
            val visited = mutableSetOf<String>()

            pending.add(rootPath)
            visited.add(rootPath)

            requestRegistry.track(requestId, batchId) {
                try {
                    LogKit.i("共享遍历请求（客户端）: path=$path")
                    while (pending.isNotEmpty()) {
                        currentCoroutineContext().ensureActive()

                        val currentPath = pending.removeFirst()
                        val listResult = getListResult(currentPath, batchId = batchId)
                        if (listResult.isFailure) {
                            send(Result.failure(listResult.exceptionOrNull() ?: Exception("遍历失败")))
                            continue
                        }

                        val list = listResult.getOrDefault(emptyList())
                        list.forEach { entry ->
                            if (entry.isDirectory) {
                                val normalizedPath = normalizeSharePath(entry.path)
                                if (visited.add(normalizedPath)) {
                                    pending.add(normalizedPath)
                                }
                            }
                        }

                        send(Result.success(list))
                    }
                } catch (e: CancellationException) {
                    withContext(NonCancellable) {
                        runCatching { send(Result.failure(e)) }
                    }
                } catch (e: Exception) {
                    LogKit.e("共享遍历异常: ${e.message}", e)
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

    private fun getSegmentCount(totalBytes: Long, segmentBytes: Int): Int {
        if (totalBytes <= 0L) return 0
        val safeSegmentBytes = segmentBytes.coerceAtLeast(1).toLong()
        val count = ((totalBytes - 1L) / safeSegmentBytes) + 1L
        return count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun transferStreamWorkerCount(chunkCount: Int): Int {
        val statusBound = latestTransferStatus
            .takeIf { status -> status.sampledAtMillis > 0L }
            ?.recommendedParallelRequests
            ?.coerceIn(1, SHARE_COPY_STREAM_MAX_PARALLEL_REQUESTS)
            ?: SHARE_COPY_STREAM_MAX_PARALLEL_REQUESTS
        return minOf(statusBound, SHARE_COPY_STREAM_MAX_PARALLEL_REQUESTS, chunkCount).coerceAtLeast(1)
    }

    private suspend fun processConcurrentStreamChunksUntilFailure(
        chunkCount: Int,
        parallelism: Int,
        ensureActive: suspend () -> Unit,
        block: suspend (index: Int) -> Boolean,
    ): Boolean = coroutineScope {
        if (chunkCount <= 0) return@coroutineScope true
        val stateMutex = Mutex()
        var allOk = true
        var shouldStop = false
        val workerCount = minOf(parallelism.coerceAtLeast(1), chunkCount)
        val chunkIndexes = Channel<Int>(capacity = workerCount)

        suspend fun stopRequested(): Boolean = stateMutex.withLock { shouldStop }

        suspend fun markFailed() {
            stateMutex.withLock {
                allOk = false
                shouldStop = true
            }
        }

        val workers = List(workerCount) {
            launch(Dispatchers.Default) {
                for (currentIndex in chunkIndexes) {
                    if (stopRequested()) continue
                    ensureActive()
                    val ok = block(currentIndex)
                    if (!ok) {
                        markFailed()
                    }
                }
            }
        }

        try {
            for (index in 0 until chunkCount) {
                ensureActive()
                if (stopRequested()) break
                chunkIndexes.send(index)
            }
        } finally {
            chunkIndexes.close()
        }

        workers.joinAll()
        ensureActive()
        stateMutex.withLock { allOk }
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
    @OptIn(ExperimentalSerializationApi::class)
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
                    setBody(CryptoProtoBuf.encode(ReadBytesRequest(path, startOffset, endOffset)))
                }
                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("共享读取范围失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }
                updateTransferStatus(response)
                val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
                if (expectedSize > HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH.toLong()) {
                    throw Exception("共享读取范围超过单块限制: ${HttpRouteClientManager.DEVICE_DIRECT_MAX_LENGTH}")
                }
                verifyEncryptedByteStream(response, expectedSize)
                val channel = response.bodyAsChannel()
                val data = ByteArray(expectedSize.toInt())
                var writeOffset = 0
                channel.readRawByteRange(expectedSize) { chunk ->
                    chunk.copyInto(data, destinationOffset = writeOffset)
                    writeOffset += chunk.size
                }
                Result.success(data)
            } catch (e: Exception) {
                LogKit.e("共享读取范围异常: ${e.message}", e)
                Result.failure(e)
            }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun readBytesRangeChunks(
        path: String,
        startOffset: Long,
        endOffset: Long,
        requestId: String? = null,
        batchId: String? = null,
        onChunk: suspend (offset: Long, data: ByteArray) -> Unit,
    ): Result<Boolean> {
        suspend fun execute(): Result<Boolean> =
            try {
                val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
                val response = httpClient.post("/api/share/read-bytes") {
                    accept(ContentType.Application.OctetStream)
                    setBody(CryptoProtoBuf.encode(ReadBytesRequest(path, startOffset, endOffset)))
                }
                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("共享读取流失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }
                updateTransferStatus(response)
                verifyEncryptedByteStream(response, expectedSize)
                val channel = response.bodyAsChannel()
                var offset = startOffset
                channel.readRawByteRange(expectedSize) { chunk ->
                    onChunk(offset, chunk)
                    offset += chunk.size
                }
                Result.success(true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogKit.e("共享读取流异常: ${e.message}", e)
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
        return try {
            val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
            if (expectedSize > SHARE_COPY_STREAM_RANGE_BYTES) {
                throw Exception("共享流式读取范围超过长流限制: $SHARE_COPY_STREAM_RANGE_BYTES")
            }
            val statement = httpClient.preparePost("/api/share/stream-file") {
                timeout {
                    requestTimeoutMillis = SHARE_COPY_STREAM_TIMEOUT_MS
                    connectTimeoutMillis = SHARE_COPY_BLOCK_TIMEOUT_MS
                    socketTimeoutMillis = SHARE_COPY_STREAM_TIMEOUT_MS
                }
                accept(ContentType.Application.OctetStream)
                setBody(CryptoProtoBuf.encode(ShareStreamFileRequest(remotePath, startOffset, endOffset)))
            }
            statement.execute { response ->
                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("共享长流下载失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                updateTransferStatus(response)
                verifyEncryptedByteStream(response, expectedSize)
                val channel = response.bodyAsChannel()
                val write = FileUtils.writeByteStream(
                    path = localPath,
                    fileSize = fileSize,
                    startOffset = localOffset,
                    expectedBytes = expectedSize,
                    bufferSize = SHARE_COPY_STREAM_BUFFER_BYTES,
                    readNext = { buffer, length ->
                        channel.readAvailable(buffer, 0, length)
                    },
                    onBytesWritten = onBytesWritten,
                )
                if (write.isFailure || !write.getOrDefault(false)) {
                    throw write.exceptionOrNull() ?: Exception("写入失败")
                }
                Result.success(true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogKit.e("共享长流下载异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun ByteReadChannel.readRawByteRange(
        expectedLength: Long,
        onChunk: suspend (ByteArray) -> Unit,
    ): Long {
        var remaining = expectedLength
        var totalRead = 0L
        val buffer = ByteArray(HttpRouteClientManager.RAW_BYTE_READ_BUFFER_BYTES)
        while (remaining > 0L) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = readAvailable(buffer, 0, toRead)
            if (read < 0) {
                throw EOFException("共享字节流提前结束")
            }
            if (read == 0) continue
            onChunk(buffer.copyOf(read))
            remaining -= read
            totalRead += read
        }
        return totalRead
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
        val separator = PathUtils.getPathSeparator()

        fun pathName(path: String): String {
            val normalized = if (path.endsWith(separator) && path.length > separator.length) {
                path.dropLast(separator.length)
            } else {
                path
            }
            return normalized.parsePath().lastOrNull() ?: throw Exception("目标路径无效")
        }

        fun joinPath(parent: String, child: String): String {
            return when {
                parent.isEmpty() -> child
                parent.endsWith(separator) -> parent + child
                parent == separator -> parent + child
                else -> parent + separator + child
            }
        }

        fun cleanupPath(path: String) {
            if (path.isBlank() || !PathUtils.exists(path)) return
            val file = FileUtils.getFile(path).getOrNull() ?: return
            if (file.isDirectory) {
                PathUtils.deleteDirectory(path)
            } else {
                val deleted = FileUtils.deleteFile(path)
                if (deleted.isFailure || !deleted.getOrDefault(false)) {
                    throw deleted.exceptionOrNull() ?: Exception("删除临时文件失败")
                }
            }
        }

        fun renamePath(oldPath: String, newPath: String): Result<Boolean> {
            val oldParent = oldPath.parentPath(separator)
            val newParent = newPath.parentPath(separator)
            if (oldParent != newParent) {
                return Result.failure(Exception("仅支持同目录重命名"))
            }
            return FileUtils.rename(oldParent, pathName(oldPath), pathName(newPath))
        }

        fun requirePathOperation(result: Result<Boolean>, fallback: String) {
            if (result.isFailure || !result.getOrDefault(false)) {
                throw result.exceptionOrNull() ?: Exception(fallback)
            }
        }

        var stagePath = ""
        var backupPath = ""
        var backupCreated = false

        try {
            LogKit.d("共享复制: $srcFileSimpleInfo -> $destFileSimpleInfo")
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

            val cancellation = CancellationException("任务已取消")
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
                database.shareHistoryQueries.insert(
                    fileName = srcFileSimpleInfo.name,
                    filePath = srcFileSimpleInfo.path,
                    fileSize = srcFileSimpleInfo.size,
                    isDirectory = srcFileSimpleInfo.isDirectory,
                    sourceDeviceId = srcFileSimpleInfo.protocolId,
                    targetDeviceId = "",
                    isOutgoing = false,
                    status = if (success) FileShareStatus.COMPLETED else FileShareStatus.ERROR,
                    errorMessage = message,
                    savePath = destFileSimpleInfo.path
                ).awaitDatabaseReady()
            }

            val destName = pathName(destFileSimpleInfo.path)
            val parentDir = destFileSimpleInfo.path.parentPath(separator)
            stagePath = joinPath(parentDir, ".${destName}.copying-${16.randomString(includeSpecial = false)}")
            backupPath = joinPath(parentDir, ".${destName}.backup-${16.randomString(includeSpecial = false)}")
            val stagedDestFileSimpleInfo = destFileSimpleInfo.withCopy(
                name = pathName(stagePath),
                path = stagePath,
            )
            val destExists = PathUtils.exists(destFileSimpleInfo.path)

            runCatching { cleanupPath(stagePath) }
            runCatching { cleanupPath(backupPath) }

            suspend fun commitStagedCopy(): Result<Boolean> {
                ensureActive()
                taskState.putTransientResult(task, destFileSimpleInfo.path, "正在提交复制结果")
                return try {
                    if (destExists) {
                        requirePathOperation(
                            renamePath(destFileSimpleInfo.path, backupPath),
                            "备份目标失败",
                        )
                        backupCreated = true
                    }

                    val commitResult = renamePath(stagePath, destFileSimpleInfo.path)
                    if (commitResult.isFailure || !commitResult.getOrDefault(false)) {
                        LogKit.w(
                            "共享复制提交失败: task=${task.key}, stage=$stagePath, " +
                                "dest=${destFileSimpleInfo.path}, error=${commitResult.exceptionOrNull()?.message.orEmpty()}"
                        )
                        runCatching { cleanupPath(stagePath) }
                        if (backupCreated) {
                            runCatching {
                                requirePathOperation(
                                    renamePath(backupPath, destFileSimpleInfo.path),
                                    "恢复目标失败",
                                )
                            }.onSuccess {
                                backupCreated = false
                            }
                        }
                        return Result.failure(commitResult.exceptionOrNull() ?: Exception("提交复制结果失败"))
                    }

                    if (backupCreated) {
                        runCatching { cleanupPath(backupPath) }
                        backupCreated = false
                    }
                    taskState.removeResult(task, destFileSimpleInfo.path)
                    Result.success(true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogKit.w(
                        "共享复制提交异常: task=${task.key}, dest=${destFileSimpleInfo.path}, " +
                            "error=${e.message.orEmpty()}"
                    )
                    Result.failure(e)
                }
            }

            // 单文件场景
            if (!srcFileSimpleInfo.isDirectory) {
                val totalProgressUnits = max(1, srcFileSimpleInfo.getChunkCount(SHARE_COPY_PROGRESS_BYTES))
                taskState.putValue(task, "progressMax", totalProgressUnits.toString())
                ensureActive()
                val result = copyFileToLocalFast(
                    task,
                    srcFileSimpleInfo,
                    stagedDestFileSimpleInfo,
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
                    visibleDestFileSimpleInfo = destFileSimpleInfo,
                ) { current, _ ->
                    taskState.putValue(task, "progressCur", current.toString())
                }

                val finalResult = if (result.isSuccess && result.getOrDefault(false)) {
                    commitStagedCopy()
                } else {
                    result
                }
                val success = finalResult.isSuccess && finalResult.getOrDefault(false)
                val message = if (success) "" else finalResult.exceptionOrNull().toTaskFailureMessage("复制失败")
                if (success) {
                    markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                } else {
                    markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message, "复制失败")
                }
                recordHistory(success, message)
                return finalResult
            }

            // 空文件夹单独处理
            if (srcFileSimpleInfo.size == 0L) {
                taskState.putValue(task, "progressMax", "1")
                ensureActive()
                taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
                val result = withBlockingFileIo { FileUtils.createFolder(stagePath) }
                val finalResult = if (result.isSuccess && result.getOrDefault(false)) {
                    commitStagedCopy()
                } else {
                    result
                }
                taskState.putValue(task, "progressCur", "1")
                finalResult.onSuccess { created ->
                    if (created) {
                        taskState.removeResult(task, "")
                        markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                    } else {
                        markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, "创建失败", "创建失败")
                    }
                }.onFailure { failure ->
                    markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, failure.message.orEmpty(), "创建失败")
                }
                val success = finalResult.isSuccess && finalResult.getOrDefault(false)
                val message = if (success) "" else finalResult.exceptionOrNull().toTaskFailureMessage("创建失败")
                recordHistory(success, message)
                return finalResult
            }

            taskState.putResult(task, "", "正在获取需要复制的数据")
            taskState.putValue(task, "progressMax", "1")
            taskState.putValue(task, "progressCur", "0")
            val progressMutex = Mutex()
            var processed = 0
            var plannedEntries = 0
            var successCount = 0
            var failureCount = 0
            var firstFailedPath: String? = null
            var firstError: String? = null

            suspend fun updateProgress(success: Boolean, path: String, message: String = "") {
                progressMutex.withLock {
                    processed++
                    if (success) {
                        successCount++
                        if (message.isNotEmpty()) {
                            taskState.putResult(task, path, message)
                        } else {
                            taskState.removeResult(task, path)
                        }
                    } else {
                        failureCount++
                        val errorText = message.ifEmpty { "复制失败" }
                        taskState.putResult(task, path, errorText)
                        if (firstFailedPath == null) {
                            firstFailedPath = path
                        }
                        if (firstError == null) {
                            firstError = errorText
                        }
                    }
                    taskState.putValue(task, "progressCur", processed.toString())
                }
            }

            suspend fun registerPlannedEntries(count: Int) {
                if (count <= 0) return
                progressMutex.withLock {
                    plannedEntries += count
                    taskState.putValue(task, "progressMax", plannedEntries.toString())
                }
            }

            taskState.putCreatingFolderProgress(task, destFileSimpleInfo.path)
            val rootResult = withBlockingFileIo { FileUtils.createFolder(stagePath) }
            if (rootResult.isFailure || !rootResult.getOrDefault(false)) {
                val message = rootResult.exceptionOrNull().toTaskFailureMessage("文件夹创建失败")
                markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message.ifEmpty { "文件夹创建失败" }, "文件夹创建失败")
                recordHistory(false, message)
                return Result.failure(rootResult.exceptionOrNull() ?: Exception("文件夹创建失败"))
            }

            suspend fun processDirectoryEntry(entry: FileSimpleInfo) {
                ensureActive()
                val normalizedEntry = entry.withCopy(path = entry.path.replaceFirst(srcFileSimpleInfo.path, ""))
                val destPath = stagedDestFileSimpleInfo.path + normalizedEntry.path
                val visibleDestPath = destFileSimpleInfo.path + normalizedEntry.path
                taskState.putCreatingFolderProgress(task, visibleDestPath)
                val result = withBlockingFileIo { FileUtils.createFolder(destPath) }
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
                                message = "创建失败",
                                fallback = "创建失败",
                            )
                        }
                        updateProgress(created, visibleDestPath, if (created) "" else "创建失败")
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
                            fallback = "创建失败",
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
                    destFileSimpleInfo = stagedDestFileSimpleInfo,
                    fileSimpleInfo = normalizedEntry,
                    visibleDestFileSimpleInfo = destFileSimpleInfo,
                )
                val success = result.isSuccess && result.getOrDefault(false)
                val message = if (success) "" else result.exceptionOrNull().toTaskFailureMessage("复制失败")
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
                        fallback = "复制失败",
                    )
                }
                updateProgress(success, destPath, message)
            }

            suspend fun enqueueTraversalBatch(
                entries: List<FileSimpleInfo>,
                fileQueue: Channel<FileSimpleInfo>,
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
                normalizedEntries.filterNot { it.isDirectory }.forEach { entry ->
                    ensureActive()
                    fileQueue.send(entry)
                }
                taskState.removeResult(task, "")
            }

            try {
                coroutineScope {
                    val fileQueue = Channel<FileSimpleInfo>(capacity = SHARE_COPY_PREFETCH_QUEUE_CAPACITY)
                    val workerCount = SHARE_COPY_PREFETCH_FILE_WORKERS.coerceAtLeast(1)
                    val workers = List(workerCount) {
                        launch(Dispatchers.Default) {
                            for (entry in fileQueue) {
                                copyFileEntry(entry)
                            }
                        }
                    }
                    val producer = launch {
                        try {
                            traversePath(srcFileSimpleInfo.path).collect { result ->
                                ensureActive()
                                if (result.isSuccess) {
                                    enqueueTraversalBatch(result.getOrDefault(emptyList()), fileQueue)
                                } else {
                                    throw (result.exceptionOrNull() ?: Exception("遍历源目录失败"))
                                }
                            }
                        } finally {
                            fileQueue.close()
                        }
                    }
                    producer.join()
                    workers.joinAll()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.toTaskFailureMessage("遍历源目录失败")
                markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message, "遍历源目录失败")
                recordHistory(false, message)
                return Result.failure(e)
            }

            taskState.removeResult(task, "")
            if (plannedEntries == 0) {
                taskState.putValue(task, "progressMax", "1")
                taskState.putValue(task, "progressCur", "1")
                val commitResult = commitStagedCopy()
                val success = commitResult.isSuccess && commitResult.getOrDefault(false)
                val message = if (success) "" else commitResult.exceptionOrNull().toTaskFailureMessage("提交复制结果失败")
                if (success) {
                    markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
                } else {
                    markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message, "提交复制结果失败")
                }
                recordHistory(success, message)
                return commitResult
            }
            val historySuccess = failureCount == 0 && successCount == plannedEntries
            if (!historySuccess) {
                val summary = buildBatchTaskFailureMessage(
                    operation = "复制",
                    failureCount = failureCount,
                    firstFailedPath = firstFailedPath,
                    firstError = firstError,
                )
                taskState.putResult(task, destFileSimpleInfo.path, summary)
                recordHistory(false, summary)
                return Result.failure(Exception(summary))
            }
            val commitResult = commitStagedCopy()
            if (commitResult.isFailure || !commitResult.getOrDefault(false)) {
                val message = commitResult.exceptionOrNull().toTaskFailureMessage("提交复制结果失败")
                markCopyFailure(srcFileSimpleInfo, destFileSimpleInfo, message, "提交复制结果失败")
                recordHistory(false, message)
                return commitResult
            }
            markCopySuccess(srcFileSimpleInfo, destFileSimpleInfo)
            recordHistory(true, "")
            return commitResult
        } catch (e: CancellationException) {
            return Result.failure(e)
        } finally {
            if (backupCreated && !PathUtils.exists(destFileSimpleInfo.path)) {
                runCatching {
                    requirePathOperation(
                        renamePath(backupPath, destFileSimpleInfo.path),
                        "恢复目标失败",
                    )
                }.onSuccess {
                    backupCreated = false
                }
            }
            if (stagePath.isNotBlank() && PathUtils.exists(stagePath)) {
                runCatching {
                    cleanupPath(stagePath)
                }
            }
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

            val cancellation = CancellationException("任务已取消")
            suspend fun ensureActive() {
                if (!taskState.awaitIfPaused(task.key)) {
                    throw cancellation
                }
                if (taskState.isTaskCancelled(task.key)) {
                    throw cancellation
                }
                ensureShareSessionActive(srcFileSimpleInfo.protocolId)
            }

            if (fileSimpleInfo.size == 0L) {
                ensureActive()
                val result = withBlockingFileIo { FileUtils.createFile(destPath) }
                result.onSuccess { created ->
                    if (created) {
                        taskState.removeResult(task, visibleDestPath)
                    } else {
                        taskState.putResult(task, visibleDestPath, "创建失败")
                    }
                    onProgress?.invoke(1, 1)
                }.onFailure { failure ->
                    taskState.putResult(task, visibleDestPath, failure.toTaskFailureMessage("创建失败"))
                }
                return result
            }

            val totalBytes = fileSimpleInfo.size.coerceAtLeast(0L)
            val totalUnits = max(1, fileSimpleInfo.getChunkCount(SHARE_COPY_PROGRESS_BYTES))

            val progressMutex = Mutex()
            val startMs = getTimeMillis()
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
                        val elapsed = max(1L, now - startMs)
                        val speedBps = if (elapsed > 0) (doneBytes * 1000.0) / elapsed else 0.0
                        val remainingBytes = (totalBytes - doneBytes).coerceAtLeast(0L)
                        val etaMs = if (speedBps > 0) ((remainingBytes / speedBps) * 1000).toLong() else -1L
                        val resultText =
                            "下载进度 ${doneBytes.formatPercent(totalBytes)} (${doneBytes.formatBytes()}/${totalBytes.formatBytes()}), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
                        LogKit.i(resultText)
                        taskState.putResult(task, visibleDestPath, resultText)
                        onProgress?.invoke(if (force || isComplete) totalUnits else currentUnits, totalUnits)
                        lastLogMs = now
                    }
                }
            }

            taskState.putResult(task, visibleDestPath, "开始下载")

            val prepareResult = withBlockingFileIo { FileUtils.createFile(destPath) }
            if (prepareResult.isFailure || !prepareResult.getOrDefault(false)) {
                val error = prepareResult.exceptionOrNull() ?: Exception("创建失败")
                taskState.putResult(task, visibleDestPath, error.toTaskFailureMessage("创建失败"))
                return Result.failure(error)
            }

            val streamChunkSize = SHARE_COPY_STREAM_TARGET_RANGE_BYTES
            val streamChunkCount = getSegmentCount(totalBytes, streamChunkSize)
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

            val streamOk = processConcurrentStreamChunksUntilFailure(
                chunkCount = streamChunkCount,
                parallelism = streamWorkerCount,
                ensureActive = { ensureActive() },
            ) { segmentIndex ->
                ensureActive()
                val startOffset = segmentIndex * streamChunkSize.toLong()
                val endOffset = (startOffset + streamChunkSize.toLong()).coerceAtMost(totalBytes)
                val expectedBytes = endOffset - startOffset
                delayForHttpTransferBackoff(latestTransferStatus)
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
                    val error = streamResult.exceptionOrNull() ?: Exception("读取失败")
                    recordFailure(error)
                    taskState.putResult(task, visibleDestPath, error.toTaskFailureMessage("读取失败"))
                    LogKit.w("共享长流下载分段失败: task=${task.key}, dest=$visibleDestPath, error=${error.message}")
                    return@processConcurrentStreamChunksUntilFailure false
                }
                val missingProgress = expectedBytes - streamWrittenBytes[segmentIndex]
                if (missingProgress > 0L) {
                    streamWrittenBytes[segmentIndex] = expectedBytes
                    emitProgress(missingProgress)
                }
                true
            }

            if (!streamOk) {
                val error = firstFailure ?: Exception("读取失败")
                taskState.putResult(task, visibleDestPath, error.toTaskFailureMessage("读取失败"))
                return Result.failure(error)
            }

            emitProgress(force = true)
            taskState.removeResult(task, visibleDestPath)
            return Result.success(true)
        } catch (e: CancellationException) {
            return Result.failure(e)
        } catch (e: Exception) {
            taskState.putResult(task, visibleDestPath, e.toTaskFailureMessage("下载失败"))
            LogKit.e("共享文件下载异常: task=${task.key}, dest=$visibleDestPath, error=${e.message}", e)
            return Result.failure(e)
        }
    }
}
