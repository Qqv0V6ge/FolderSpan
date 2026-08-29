package com.folderspan.service.session

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.getSocketDevice
import com.folderspan.service.account.ACCOUNT_DEVICE_CONNECT_PURPOSE
import com.folderspan.service.account.AccountDeviceProofContext
import com.folderspan.service.account.AccountDeviceTrustRefreshTrigger
import com.folderspan.service.account.AccountDeviceTrustRegistry
import com.folderspan.service.account.accountDeviceSha256
import com.folderspan.service.account.createAccountDeviceProof
import com.folderspan.service.account.newAccountDeviceNonce
import com.folderspan.service.bookmark.DeviceBookmarkClient
import com.folderspan.service.data.AppendToFileRequest
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.CopyPathControlAction
import com.folderspan.service.data.CopyPathControlRequest
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.CopyPathRequest
import com.folderspan.service.data.CreateBookmarkRequest
import com.folderspan.service.data.CreateDirectoryRequest
import com.folderspan.service.data.CreateFileRequest
import com.folderspan.service.data.CreateFolderRequest
import com.folderspan.service.data.DeleteBookmarkRequest
import com.folderspan.service.data.DeleteDirectoryRequest
import com.folderspan.service.data.DeleteRequest
import com.folderspan.service.data.DeviceConnectAuthorizationMode
import com.folderspan.service.data.DeviceConnectRequest
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.DeviceThemeRequest
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.data.EmptyRequest
import com.folderspan.service.data.GetFileByPathAndNameRequest
import com.folderspan.service.data.GetFileByPathRequest
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.PathExistsRequest
import com.folderspan.service.data.ReadFileLinesRequest
import com.folderspan.service.data.RenameInfo
import com.folderspan.service.data.RenameRequest
import com.folderspan.service.data.ReorderBookmarksRequest
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.data.UpdateBookmarkRequest
import com.folderspan.service.data.resolveRequiredCopyRequestId
import com.folderspan.service.file.ContinuousRangeDeviceFileClient
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.http.client.HttpRouteDisconnectReason
import com.folderspan.service.http.client.httpsPortOrFallback
import com.folderspan.service.http.client.normalizedTlsFingerprint
import com.folderspan.service.http.client.shouldBlockChangedTrustedDeviceCertificate
import com.folderspan.service.http.client.toHttpConnectType
import com.folderspan.service.http.tls.DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import com.folderspan.service.http.tls.TrustedDeviceCertificateStore
import com.folderspan.service.http.tls.createDeviceIdentityProof
import com.folderspan.service.http.tls.normalizeTlsFingerprintSha256
import com.folderspan.service.message.DeviceMessageClient
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageLiveEndpoint
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.newDeviceMessageId
import com.folderspan.service.operation.HttpTransferStatus
import com.folderspan.service.path.DevicePathClient
import com.folderspan.service.path.DevicePathEntries
import com.folderspan.service.path.normalizeDeviceTraversePath
import com.folderspan.service.path.restoreDevicePathEntries
import com.folderspan.ui.state.file.DrawerBookmark
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.utils.LogKit
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

internal suspend fun identifyDeviceSessionEndpoint(host: String, port: Int): SocketDevice {
    return identifyDeviceSessionEndpoint(host, port) { targetHost, targetPort ->
        withContext(Dispatchers.Default) {
            connectUnpinnedDeviceSessionChannel(targetHost, targetPort)
        }
    }
}

internal suspend fun identifyDeviceSessionEndpoint(
    host: String,
    port: Int,
    openConnection: suspend (host: String, port: Int) -> DeviceSessionBootstrapConnection,
): SocketDevice {
    val bootstrap = openConnection(host, port)
    val fingerprint = normalizeTlsFingerprintSha256(bootstrap.peerFingerprintSha256)
    if (fingerprint.isBlank()) {
        bootstrap.channel.close()
        throw IllegalStateException("设备 TLS 证书指纹为空")
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sessionPlan = DeviceSessionWindowPlan.fromMemory()
    val session = DeviceSessionPeer(
        transport = DeviceSessionTransport(
            channel = bootstrap.channel,
            sendPlan = sessionPlan,
            receivePlan = sessionPlan,
            isClient = true,
        ),
        receivePlan = sessionPlan,
    )
    return try {
        session.start(scope)
        val device = session.rpcValue<EmptyRequest, SocketDevice>(
            DEVICE_SESSION_RPC_IDENTIFY,
            EmptyRequest(),
        )
        check(device.id.isNotBlank()) { "设备 Identify 响应缺少设备 ID" }
        val advertisedFingerprint = device.normalizedTlsFingerprint()
        check(advertisedFingerprint.isBlank() || advertisedFingerprint == fingerprint) {
            "设备 Identify 响应中的证书指纹与 TLS 握手不一致"
        }
        device.withCopy(
            host = host,
            port = port,
            transportType = DeviceTransportType.Session,
            httpsPort = port,
            tlsFingerprintSha256 = fingerprint,
            token = "",
            httpClient = null,
            sessionClient = null,
        )
    } finally {
        runCatching { session.close() }
        scope.cancel()
    }
}

class DeviceSessionClientManager : KoinComponent {
    private val deviceState by inject<DeviceState>()
    private val accountDeviceTrustRegistry by inject<AccountDeviceTrustRegistry>()
    private val accountDeviceTrustRefreshTrigger by inject<AccountDeviceTrustRefreshTrigger>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var cancelConnectCallback: (suspend (HttpRouteDisconnectReason) -> Unit)? = null
    private var peer: DeviceSessionPeer? = null
    private var messageEndpointIdentity: DeviceMessageEndpointIdentity? = null
    private var messageAuthorized = false
    private var heartbeatJob: Job? = null
    internal var deviceMessageClient: DeviceMessageClient? = null
        private set
    lateinit var fileRouteClient: DeviceFileClient
    lateinit var pathRouteClient: DevicePathClient
    lateinit var bookmarkRouteClient: DeviceBookmarkClient
    internal lateinit var deviceRouteClient: DeviceSessionHeartbeatClient

    internal fun onCancelConnect(callback: suspend (HttpRouteDisconnectReason) -> Unit): DeviceSessionClientManager {
        cancelConnectCallback = callback
        return this
    }

    suspend fun connect(
        connectDevice: SocketDevice,
        allowChangedTrustedCertificate: Boolean = false,
        accountDeviceAuthorization: Boolean = false,
    ) {
        val tlsFingerprint = connectDevice.normalizedTlsFingerprint()
        LogKit.i(
            "设备会话连接开始: id=${connectDevice.id} host=${connectDevice.host}:" +
                "${connectDevice.httpsPortOrFallback()} accountAuth=$accountDeviceAuthorization"
        )
        if (tlsFingerprint.isBlank()) {
            LogKit.w("设备会话连接中止: 缺少 TLS 证书指纹 id=${connectDevice.id}")
            throw IllegalStateException("设备缺少 TLS 证书指纹，无法建立会话连接")
        }
        if (shouldBlockChangedTrustedDeviceCertificate(
                deviceId = connectDevice.id,
                tlsFingerprint = tlsFingerprint,
                allowChangedTrustedCertificate = allowChangedTrustedCertificate,
            )
        ) {
            LogKit.w("设备会话连接中止: 证书指纹不匹配 id=${connectDevice.id}")
            throw IllegalStateException(DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)
        }
        LogKit.i("设备会话 TLS 握手: host=${connectDevice.host} port=${connectDevice.httpsPortOrFallback()}")
        val channel = connectPinnedDeviceSessionChannel(
            host = connectDevice.host,
            port = connectDevice.httpsPortOrFallback(),
            expectedFingerprintSha256 = tlsFingerprint,
        )
        LogKit.i("设备会话 TLS 完成: id=${connectDevice.id} alpn=$DEVICE_SESSION_ALPN")
        val sessionPlan = DeviceSessionWindowPlan.fromMemory()
        val transport = DeviceSessionTransport(
            channel = channel,
            sendPlan = sessionPlan,
            receivePlan = sessionPlan,
            isClient = true,
        )
        val session = DeviceSessionPeer(transport, sessionPlan)
        session.setCloseHandler { cleanupMessageEndpoint() }
        session.start(scope)
        peer = session
        try {
            val sessionConnectResponse = performConnect(session, connectDevice, accountDeviceAuthorization)
            val connectResponse = sessionConnectResponse.connection
            LogKit.i(
                "设备会话 Connect 结果: id=${connectDevice.id} type=${connectResponse.connectType} " +
                    "mode=${connectResponse.authorizationMode} tokenLen=${connectResponse.token.length}"
            )
            val resolvedConnectType = connectResponse.connectType.toHttpConnectType()
            if (connectResponse.connectType != DeviceConnectType.APPROVED) {
                LogKit.w("设备会话未被批准: id=${connectDevice.id} type=${connectResponse.connectType}")
                withContext(Dispatchers.Main) {
                    upsertSocketDevice(connectDevice, resolvedConnectType, token = "", manager = null)
                }
                session.close()
                return
            }
            TrustedDeviceCertificateStore.save(connectDevice.id, tlsFingerprint)
            if (connectResponse.authorizationMode == DeviceConnectAuthorizationMode.ACCOUNT_DEVICE) {
                deviceState.markAccountDeviceAutoAuthorized(connectDevice.id)
            }
            val negotiatedTransferStatus = sessionPlan.toTransferStatus(
                remoteMaxFileStreams = sessionConnectResponse.maxFileStreams,
                remoteRecommendedChunkBytes = sessionConnectResponse.recommendedChunkBytes,
                sampledAtMillis = Clock.System.now().toEpochMilliseconds(),
            )
            LogKit.i(
                "设备会话传输参数: id=${connectDevice.id} " +
                    "parallel=${negotiatedTransferStatus.maxParallelRequests} " +
                    "chunk=${negotiatedTransferStatus.maxChunkBytes} " +
                    "window=${sessionPlan.sessionWindowBytes}",
            )
            val clients = DeviceSessionClients(session, negotiatedTransferStatus)
            fileRouteClient = clients
            pathRouteClient = clients
            bookmarkRouteClient = clients
            deviceRouteClient = DeviceSessionHeartbeatClient(
                peer = session,
                onSuccess = { deviceState.markHttpDeviceSeen(connectDevice.id) },
                onFailure = { handleCancelConnect() },
            )
            val endpointIdentity = DeviceMessageEndpointIdentity(
                peerDeviceId = connectDevice.id,
                transport = DeviceMessageTransport.Session,
                connectionId = newDeviceMessageId(),
            )
            val messageHandler = DeviceSessionMessageHandler(
                endpointIdentity = endpointIdentity,
                coordinator = deviceState.incomingDeviceMessageCoordinator,
            )
            session.setRequestHandler(messageHandler)
            session.setStreamOpenHandler(messageHandler)
            val messageClient = SessionDeviceMessageClient(session, endpointIdentity)
            messageAuthorized = true
            messageEndpointIdentity = endpointIdentity
            deviceMessageClient = messageClient
            deviceState.deviceMessageEndpointRegistry.register(
                DeviceMessageLiveEndpoint(
                    identity = endpointIdentity,
                    client = messageClient,
                    isAuthorized = { messageAuthorized && peer === session },
                ),
            )
            withContext(Dispatchers.Main) {
                upsertSocketDevice(connectDevice, resolvedConnectType, connectResponse.token, this@DeviceSessionClientManager)
            }
            deviceState.markHttpDeviceSeen(connectDevice.id)
            LogKit.i("设备会话已绑定: id=${connectDevice.id}")
        } catch (error: Throwable) {
            LogKit.e("设备会话连接失败: id=${connectDevice.id} message=${error.message}", error)
            cleanupMessageEndpoint()
            session.close()
            throw error
        }
    }

    fun disconnect(notifyCancel: Boolean = true): Boolean {
        LogKit.i("设备会话断开: notifyCancel=$notifyCancel")
        heartbeatJob?.cancel()
        if (notifyCancel) {
            scope.launch {
                try {
                    cancelConnectCallback?.invoke(HttpRouteDisconnectReason.Explicit)
                } finally {
                    cleanupMessageEndpoint()
                    cleanupConnectedDevice(ConnectType.UnConnect)
                    peer?.close()
                    scope.cancel()
                }
            }
        } else {
            scope.launch {
                try {
                    cleanupMessageEndpoint()
                    peer?.close()
                } finally {
                    scope.cancel()
                }
            }
        }
        return true
    }

    suspend fun ping(): ByteArray {
        return peer?.ping(byteArrayOf(1, 2, 3, 4)) ?: throw DeviceSessionClosedException()
    }

    private suspend fun performConnect(
        session: DeviceSessionPeer,
        connectDevice: SocketDevice,
        accountDeviceAuthorization: Boolean,
    ): DeviceSessionConnectResponse {
        val selfDevice = getSocketDevice()
        val featureEnabled = SettingsUtils.fileShare.isAccountDeviceAutoConnectEnabled()
        if (accountDeviceAuthorization && featureEnabled &&
            accountDeviceTrustRegistry.state.value.isNearExpiry(Clock.System.now().toEpochMilliseconds())
        ) {
            accountDeviceTrustRefreshTrigger.refreshIfNeeded(force = false)
        }
        val trustSnapshot = accountDeviceTrustRegistry.state.value
        val nowEpochMillis = Clock.System.now().toEpochMilliseconds()
        val authorizationMode = if (accountDeviceAuthorization) {
            DeviceConnectAuthorizationMode.ACCOUNT_DEVICE
        } else {
            DeviceConnectAuthorizationMode.STANDARD
        }
        val unsignedRequest = DeviceConnectRequest(
            device = selfDevice,
            authorizationMode = authorizationMode,
        )
        val unsignedPayloadSha256 = ProtoBufCodec.encode(unsignedRequest).accountDeviceSha256()
        val identityProof = createDeviceIdentityProof(
            targetDeviceId = connectDevice.id,
            targetPath = "/api/devices/connect",
            payloadSha256 = unsignedPayloadSha256,
            nowEpochSeconds = nowEpochMillis / 1_000L,
            deviceId = selfDevice.id,
        )
        val accountProof = if (accountDeviceAuthorization) {
            check(featureEnabled) { "账号设备自动连接已关闭" }
            check(trustSnapshot.isFresh(nowEpochMillis)) { "账号设备可信列表已过期" }
            check(trustSnapshot.devices.containsKey(connectDevice.id)) { "目标设备不在当前账号可信列表中" }
            val nonce = newAccountDeviceNonce()
            checkNotNull(
                createAccountDeviceProof(
                    AccountDeviceProofContext(
                        purpose = ACCOUNT_DEVICE_CONNECT_PURPOSE,
                        signerDeviceKey = selfDevice.id,
                        targetDeviceKey = connectDevice.id,
                        targetPath = "/api/devices/connect",
                        nonce = nonce,
                        issuedAtEpochSeconds = nowEpochMillis / 1_000L,
                        payloadSha256 = unsignedPayloadSha256,
                    )
                )
            ) { "无法生成账号设备连接证明" }
        } else {
            null
        }
        LogKit.i("设备会话 Connect RPC: target=${connectDevice.id} mode=$authorizationMode")
        return session.rpcValue(
            DEVICE_SESSION_RPC_CONNECT,
            unsignedRequest.copy(
                accountDeviceProof = accountProof,
                identityProof = identityProof,
            ),
        )
    }

    private suspend fun handleCancelConnect() {
        LogKit.w("设备会话鉴权失效，清理连接")
        try {
            cancelConnectCallback?.invoke(HttpRouteDisconnectReason.Unauthorized)
        } finally {
            cleanupMessageEndpoint()
            cleanupConnectedDevice(ConnectType.UnConnect)
            peer?.close()
            scope.cancel()
        }
    }

    private suspend fun cleanupMessageEndpoint() {
        messageAuthorized = false
        val identity = messageEndpointIdentity ?: return
        deviceState.incomingDeviceMessageCoordinator.discardEndpoint(identity)
        deviceState.deviceMessageEndpointRegistry.unregister(identity)
        if (messageEndpointIdentity == identity) {
            messageEndpointIdentity = null
            deviceMessageClient = null
        }
    }

    private suspend fun cleanupConnectedDevice(connectType: ConnectType) {
        withContext(Dispatchers.Main) {
            val index = deviceState.socketDevices.indexOfFirst { item ->
                item.sessionClient == this@DeviceSessionClientManager
            }
            if (index >= 0) {
                val socketDevice = deviceState.socketDevices[index]
                deviceState.devices.removeAll { item -> item.id == socketDevice.id }
                deviceState.socketDevices[index] = socketDevice.withCopy(
                    connectType = connectType,
                    token = "",
                    sessionClient = null,
                )
            }
        }
    }

    private fun upsertSocketDevice(
        connectDevice: SocketDevice,
        connectType: ConnectType,
        token: String,
        manager: DeviceSessionClientManager?,
    ) {
        val socketDevice = connectDevice.withCopy(
            connectType = connectType,
            token = token,
            sessionClient = manager,
        )
        val index = deviceState.socketDevices.indexOfFirst { item -> item.id == connectDevice.id }
        if (index >= 0) {
            deviceState.socketDevices[index] = socketDevice
        } else {
            deviceState.socketDevices.add(socketDevice)
        }
        if (socketDevice.connectType == ConnectType.Connect) {
            deviceState.devices.add(socketDevice.toDevice())
        }
    }
}

internal class DeviceSessionHeartbeatClient(
    private val peer: DeviceSessionPeer,
    private val onSuccess: suspend () -> Unit = {},
    private val onFailure: suspend () -> Unit,
) {
    suspend fun getDeviceTheme(isDark: Boolean): Result<DeviceThemeResponse> {
        return runCatching {
            peer.rpcValue(DEVICE_SESSION_RPC_THEME, DeviceThemeRequest(isDark))
        }
    }

    suspend fun heartbeat() {
        var consecutiveFailures = 0
        var lastSuccess = Clock.System.now().toEpochMilliseconds()
        while (currentCoroutineContext().isActive) {
            try {
                peer.ping(Clock.System.now().toEpochMilliseconds().toString().encodeToByteArray())
                consecutiveFailures = 0
                lastSuccess = Clock.System.now().toEpochMilliseconds()
                onSuccess()
                LogKit.d("设备会话心跳成功")
                delay(3_000.milliseconds)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                consecutiveFailures++
                LogKit.w("设备会话心跳失败: consecutive=$consecutiveFailures message=${error.message}")
                val now = Clock.System.now().toEpochMilliseconds()
                if (consecutiveFailures >= 5 || now - lastSuccess >= 120_000L) {
                    LogKit.e("设备会话心跳停止并断开: consecutive=$consecutiveFailures", error)
                    onFailure()
                    throw error
                }
                delay((1_000L * consecutiveFailures).coerceAtMost(30_000L).milliseconds)
            }
        }
    }
}

private class DeviceSessionClients(
    private val peer: DeviceSessionPeer,
    private val transferStatus: HttpTransferStatus,
) : ContinuousRangeDeviceFileClient, DevicePathClient, DeviceBookmarkClient {
    override fun transferStatus(): HttpTransferStatus = transferStatus.copy(
        sampledAtMillis = Clock.System.now().toEpochMilliseconds(),
    )

    override suspend fun renames(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>> {
        return batchBooleanRpcResult(DEVICE_SESSION_RPC_RENAME, RenameRequest(renameInfos))
    }

    override suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>> {
        return batchBooleanRpcResult(DEVICE_SESSION_RPC_CREATE_FOLDERS, CreateFolderRequest(paths))
    }

    override suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> {
        return batchBooleanRpcResult(DEVICE_SESSION_RPC_CREATE_FILES, CreateFileRequest(paths))
    }

    override suspend fun deletes(paths: List<String>): Result<List<Result<Boolean>>> {
        return batchBooleanRpcResult(DEVICE_SESSION_RPC_DELETE, DeleteRequest(paths))
    }

    private suspend inline fun <reified Request> batchBooleanRpcResult(
        method: String,
        request: Request,
    ): Result<List<Result<Boolean>>> {
        return peer.rpcResult<Request, List<SerializableResult>>(method, request).toBooleanBatchResult()
    }

    override suspend fun writeRangeStream(
        path: String,
        fileSize: Long,
        startOffset: Long,
        endOffset: Long,
        chunks: kotlinx.coroutines.flow.Flow<ByteArray>,
    ): Result<Boolean> {
        return runCatching {
            peer.openWriteStream(path, fileSize, startOffset, endOffset, chunks)
            true
        }
    }

    override suspend fun readStream(
        path: String,
        startOffset: Long,
        endOffset: Long,
        onChunk: suspend (ByteArray) -> Unit,
    ): Result<Boolean> {
        return runCatching {
            peer.openReadStream(path, startOffset, endOffset, onChunk)
            true
        }
    }

    override suspend fun writeBytes(
        fileSize: Long,
        blockIndex: Long,
        blockLength: Long,
        path: String,
        byteArray: ByteArray,
        startOffset: Long,
    ): Result<Boolean> {
        return runCatching {
            require(blockLength == byteArray.size.toLong()) { "blockLength does not match byteArray size" }
            require(
                fileSize >= 0L &&
                    startOffset >= 0L &&
                    blockLength in 0L..fileSize &&
                    startOffset <= fileSize - blockLength
            ) {
                "invalid device session write range"
            }
            peer.openWriteStream(
                path = path,
                fileSize = fileSize,
                startOffset = startOffset,
                endOffset = startOffset + blockLength,
                data = flow { emit(byteArray) },
            )
            true
        }
    }

    override suspend fun readBytes(path: String, startOffset: Long, endOffset: Long): Result<ByteArray> {
        return runCatching {
            val chunks = ArrayList<ByteArray>()
            peer.openReadStream(path, startOffset, endOffset) { chunk -> chunks += chunk }
            val size = chunks.sumOf { item -> item.size }
            val result = ByteArray(size)
            var offset = 0
            chunks.forEach { chunk ->
                chunk.copyInto(result, destinationOffset = offset)
                offset += chunk.size
            }
            result
        }
    }

    override suspend fun getFileByPath(path: String): Result<FileSimpleInfo> {
        return peer.rpcResult(DEVICE_SESSION_RPC_GET_FILE_BY_PATH, GetFileByPathRequest(path))
    }

    override suspend fun getFileByPathAndName(path: String, name: String): Result<FileSimpleInfo> {
        return peer.rpcResult(DEVICE_SESSION_RPC_GET_FILE_BY_PATH_AND_NAME, GetFileByPathAndNameRequest(path, name))
    }

    override suspend fun getFileInfoByPath(path: String): Result<FileInfo> {
        return peer.rpcResult(DEVICE_SESSION_RPC_GET_FILE_INFO_BY_PATH, GetFileByPathRequest(path))
    }

    override suspend fun getFileInfoByPathAndName(path: String, name: String): Result<FileInfo> {
        return peer.rpcResult(DEVICE_SESSION_RPC_GET_FILE_INFO_BY_PATH_AND_NAME, GetFileByPathAndNameRequest(path, name))
    }

    override suspend fun readFileLines(path: String): Result<List<String>> {
        return peer.rpcResult(DEVICE_SESSION_RPC_READ_FILE_LINES, ReadFileLinesRequest(path))
    }

    override suspend fun appendToFile(path: String, content: String): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_APPEND_TO_FILE, AppendToFileRequest(path, content))
    }

    override suspend fun copyPath(
        srcPath: String,
        destPath: String,
        onProgress: (suspend (CopyPathProgress) -> Unit)?,
        requestId: String?,
    ): Result<Boolean> {
        return peer.rpcResult(
            DEVICE_SESSION_RPC_COPY_PATH,
            CopyPathRequest(srcPath, destPath, resolveRequiredCopyRequestId(requestId)),
        )
    }

    override suspend fun controlCopy(requestId: String, action: CopyPathControlAction): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_COPY_CONTROL, CopyPathControlRequest(requestId, action))
    }

    override suspend fun getRootPaths(requestId: String?, batchId: String?): Result<List<com.folderspan.data.file.PathInfo>> {
        return peer.rpcResult(DEVICE_SESSION_RPC_ROOT_PATHS, EmptyRequest())
    }

    override suspend fun listPath(
        request: ListRequest,
        requestId: String?,
        batchId: String?,
    ): Result<List<FileSimpleInfo>> {
        return peer.rpcResult<ListRequest, DevicePathEntries>(
            DEVICE_SESSION_RPC_LIST_PATH,
            request,
        ).map { entries ->
            restoreDevicePathEntries(request.path, entries)
        }
    }

    override fun traversePath(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Flow<Result<List<FileSimpleInfo>>> = channelFlow {
        send(listPath(ListRequest(normalizeDeviceTraversePath(path)), requestId, batchId))
    }

    override suspend fun exists(path: String): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_PATH_EXISTS, PathExistsRequest(path))
    }

    override suspend fun createDirectory(path: String): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_CREATE_DIRECTORY, CreateDirectoryRequest(path))
    }

    override suspend fun deleteDirectory(path: String): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_DELETE_DIRECTORY, DeleteDirectoryRequest(path))
    }

    override suspend fun getBookmarks(): Result<List<DrawerBookmark>> {
        return peer.rpcResult(DEVICE_SESSION_RPC_BOOKMARK_LIST, EmptyRequest())
    }

    override suspend fun createBookmark(
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_BOOKMARK_CREATE, CreateBookmarkRequest(name, path, iconType, iconPath))
    }

    override suspend fun updateBookmark(
        id: Long,
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_BOOKMARK_UPDATE, UpdateBookmarkRequest(id, name, path, iconType, iconPath))
    }

    override suspend fun deleteBookmark(id: Long): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_BOOKMARK_DELETE, DeleteBookmarkRequest(id))
    }

    override suspend fun reorderBookmarks(orderedIds: List<Long>): Result<Boolean> {
        return peer.rpcResult(DEVICE_SESSION_RPC_BOOKMARK_REORDER, ReorderBookmarksRequest(orderedIds))
    }
}
