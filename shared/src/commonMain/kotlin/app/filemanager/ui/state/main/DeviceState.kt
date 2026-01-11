package app.filemanager.ui.state.main

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.getSubnetIps
import app.filemanager.extensions.isSame24Subnet
import app.filemanager.getSocketDevice
import app.filemanager.notification.NotificationFactoryConfig
import app.filemanager.notification.RequestNotificationDispatcher
import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.notification.RequestNotificationKind
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.ConnectType.Fail
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.data.ShareRequestPollRequest
import app.filemanager.service.data.ShareRequestPollResponse
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.service.http.client.HttpShareRouteClientManager
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.file.FileState
import app.filemanager.utils.CryptoProtoBuf
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import app.filemanager.utils.awaitDatabaseReady
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import app.filemanager.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import app.filemanager.utils.serializer.SocketDeviceSerializer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

class DeviceState : KoinComponent {
    private companion object {
        private const val PRESENCE_CHECK_INTERVAL_MS = 10_000L
        private const val DEVICE_STALE_AFTER_MS = 30_000L
    }

    private val database by inject<FileManagerDatabase>()
    private val fileShareState = inject<FileShareState>()
    private val notificationState by inject<NotificationState>()
    private val mainScope = MainScope()
    private val notificationConfig = NotificationFactoryConfig()
    private val connectionTimeoutJobs = mutableMapOf<String, Job>()
    private val shareTimeoutJobs = mutableMapOf<String, Job>()
    private val client = HttpClient {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 1000
            connectTimeoutMillis = 1000
            socketTimeoutMillis = 1000
        }
    }

    private val lastSeenAtMutex = Mutex()
    private val lastSeenAtMs = mutableMapOf<String, Long>()
    private var presenceMonitorJob: Job? = null

    private val _isDeviceAdd: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isDeviceAdd: StateFlow<Boolean> = _isDeviceAdd
    fun updateDeviceAdd(value: Boolean) {
        _isDeviceAdd.value = value
    }

    private val _pendingConnectNewDevice: MutableStateFlow<SocketDevice?> = MutableStateFlow(null)
    val pendingConnectNewDevice: StateFlow<SocketDevice?> = _pendingConnectNewDevice

    fun requestConnectNewDevice(device: SocketDevice) {
        _pendingConnectNewDevice.value = device
    }

    fun consumeConnectNewDevice() {
        _pendingConnectNewDevice.value = null
    }

    val devices = mutableStateListOf<Device>()

    val socketDevices = mutableStateListOf<SocketDevice>()

    // 存储已连接的远程设备ID和连接时间的映射，key为设备ID，value为连接时间戳
    val remoteDeviceConnections = mutableStateMapOf<String, Long>()

    private val _loadingDevices: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val loadingDevices: StateFlow<Boolean> = _loadingDevices
    fun updateLoadingDevices(value: Boolean) {
        _loadingDevices.value = value
    }

    // Map<设备id, Pair<设备链接类型, 结束倒计时>>
    val connectionRequest = mutableStateMapOf<String, Pair<DeviceConnectType, Long>>()

    @OptIn(ExperimentalTime::class)
    fun updateConnectionRequest(
        deviceId: String,
        connectionType: DeviceConnectType,
        requestedAt: Long,
        deviceName: String? = null
    ) {
        connectionRequest[deviceId] = Pair(connectionType, requestedAt)
        if (connectionType == DeviceConnectType.WAITING) {
            scheduleConnectionTimeout(deviceId, requestedAt)
            postConnectionRequestNotification(deviceId, deviceName, requestedAt)
        } else {
            clearConnectionTimeout(deviceId)
            clearConnectionRequestNotification(deviceId)
        }
    }

    fun removeConnectionRequest(deviceId: String) {
        connectionRequest.remove(deviceId)
        clearConnectionTimeout(deviceId)
        clearConnectionRequestNotification(deviceId)
    }

    // 管理每台设备的心跳任务
    private val heartbeatJobs = mutableMapOf<String, Job>()

    init {
        startPresenceMonitor()
    }

    private fun startPresenceMonitor() {
        presenceMonitorJob?.cancel()
        presenceMonitorJob = mainScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(PRESENCE_CHECK_INTERVAL_MS)
                pruneStaleSocketDevices()
            }
        }
    }

    private data class ProbeTarget(
        val id: String,
        val host: String,
        val port: Int,
    )

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun probeAlive(host: String, port: Int): Boolean {
        if (host.isBlank()) return false

        val requestDevice = getSocketDevice().apply {
            if (!this.host.isSame24Subnet(host)) {
                val candidate =
                    getAllIPAddresses(SocketClientIPEnum.IPV4_UP).firstOrNull { it.isSame24Subnet(host) }
                if (candidate != null) this.host = candidate
            }
        }

        return try {
            val response = client.post {
                url {
                    this.host = host
                    path("/ping")
                    this.port = port
                }
                contentType(ContentType.Application.ProtoBuf)
                setBody(ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), requestDevice))
            }
            if (!response.status.isSuccess()) return false
            val bytes = response.bodyAsBytes()
            if (bytes.isEmpty()) return false
            runCatching { ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), bytes) }.isSuccess
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun pruneStaleSocketDevices() {
        val now = Clock.System.now().toEpochMilliseconds()
        val targets = withContext(Dispatchers.Main) {
            socketDevices.map { ProbeTarget(id = it.id, host = it.host, port = it.port) }
        }
        if (targets.isEmpty()) return

        val results = coroutineScope {
            targets.chunked(16).flatMap { chunk ->
                chunk.map { target ->
                    async(Dispatchers.Default) {
                        target to probeAlive(target.host, target.port)
                    }
                }.awaitAll()
            }
        }

        val staleIds = mutableSetOf<String>()
        for ((target, alive) in results) {
            if (alive) {
                lastSeenAtMutex.withLock { lastSeenAtMs[target.id] = now }
            } else {
                val lastSeen = lastSeenAtMutex.withLock { lastSeenAtMs[target.id] }
                if (lastSeen != null && now - lastSeen >= DEVICE_STALE_AFTER_MS) {
                    staleIds.add(target.id)
                }
            }
        }
        if (staleIds.isEmpty()) return

        withContext(Dispatchers.Main) {
            socketDevices.removeAll { it.id in staleIds }
            devices.removeAll { it.id in staleIds }
        }

        for (id in staleIds) {
            heartbeatJobs.remove(id)?.cancel()
            lastSeenAtMutex.withLock { lastSeenAtMs.remove(id) }
        }
    }

    suspend fun scanner(address: List<String>, port: Int) {
        val path = "${PathUtils.getCachePath()}${PathUtils.getPathSeparator()}scanner_server_cache"
        val readFile = FileUtils.readFile(path)
        // 扫描结果收集到本地集合，避免跨线程修改共享可变集合
        val scannedIps = mutableListOf<String>()
        updateLoadingDevices(true)
        val ipAddresses = mutableSetOf<String>().apply {
            if (readFile.isSuccess) {
                val fileContent = readFile.getOrDefault(byteArrayOf())
                addAll(readFile.getOrDefault(byteArrayOf()).decodeToString(0, fileContent.size).split(","))
            }
            for (host in address) {
                addAll(host.getSubnetIps().filter { it != host })
            }
        }

        // 分批并发执行，每批 awaitAll，避免 while 轮询导致卡顿
        for (chunk in ipAddresses.chunked(64)) {
            val results = coroutineScope {
                chunk.map { ip ->
                    async(Dispatchers.Default) {
                        val device = runCatching { pingDevice(ip, port) }.getOrNull()
                        if (device != null) return@async ip

                        // ping 失败（异常或空响应）都视为离线：清理可能存在的旧记录
                        val removedIds = withContext(Dispatchers.Main) {
                            val ids = socketDevices.filter { it.host == ip }.map { it.id }
                            socketDevices.removeAll { it.host == ip }
                            devices.removeAll { it.id in ids }
                            ids
                        }
                        for (id in removedIds) {
                            heartbeatJobs.remove(id)?.cancel()
                            lastSeenAtMutex.withLock { lastSeenAtMs.remove(id) }
                        }
                        null
                    }
                }.awaitAll()
            }
            scannedIps.addAll(results.filterNotNull())
        }

        val toByteArray = scannedIps.joinToString(",").toByteArray()
        FileUtils.writeBytes(
            path,
            fileSize = toByteArray.size.toLong(),
            data = toByteArray,
            offset = 0
        )

        updateLoadingDevices(false)
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun pingDevice(ip: String, port: Int): SocketDevice? {
        // 构造将要发送的本机设备信息：若本机 host 与目标 ip 不在同一网段(/24)，
        // 则选择一个与目标 ip 同网段的本机 IPv4 地址作为 host。
        val requestDevice = getSocketDevice().apply {
            if (!host.isSame24Subnet(ip)) {
                val candidate = getAllIPAddresses(SocketClientIPEnum.IPV4_UP).firstOrNull { it.isSame24Subnet(ip) }
                if (candidate != null) host = candidate
            }
        }

        val response = try {
            client.post {
                url {
                    host = ip
                    path("/ping")
                    this.port = port
                }

                contentType(ContentType.Application.ProtoBuf)
                setBody(ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), requestDevice))
            }
        } catch (e: Exception) {
            throw e
        }

        val socketDevice = if (response.bodyAsBytes().isNotEmpty()) {
            ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), response.bodyAsBytes())
        } else null

        socketDevice?.let { device ->
            device.host = ip
            lastSeenAtMutex.withLock { lastSeenAtMs[device.id] = Clock.System.now().toEpochMilliseconds() }

            val deviceData = database.deviceQueries.queryById(device.id).executeAsOneOrNullAwait()
            if (deviceData == null) {
                database.deviceQueries.insert(
                    id = device.id,
                    name = device.name,
                    host = device.host,
                    port = device.port.toLong(),
                    type = device.type
                ).awaitDatabaseReady()
            } else {
                if ((deviceData.name != device.name && deviceData.hasRemarks == false) || deviceData.type != device.type) {
                    database.deviceQueries.updateNameAndTypeById(device.name, device.type, device.id)
                        .awaitDatabaseReady()
                } else {
                    device.name = deviceData.name
                }
            }

            // 自动连接
            database.deviceConnectQueries.queryByIdAndCategory(device.id, DeviceCategory.CLIENT)
                .executeAsOneOrNullAwait()
                .let {
                    if (it == null) {
                        device.connectType = ConnectType.New
                    }
                    if (it?.connectionType == DeviceConnectType.AUTO_CONNECT) {
                        device.connectType = ConnectType.Loading
                        try {
                            connect(device)
                        } catch (e: Exception) {
                            device.connectType = Fail
                        }
                    }
                }
            // 更新 UI 相关的可观察集合需要在主线程
            withContext(Dispatchers.Main) {
                val index = socketDevices.indexOfFirst { it.id == device.id }
                if (index == -1) {
                    socketDevices.add(device)
                } else {
                    val existing = socketDevices[index]
                    val keepConnection = (existing.connectType == ConnectType.Connect || existing.connectType == ConnectType.Loading) &&
                        existing.httpClient != null
                    val mergedConnectType = if (keepConnection) existing.connectType else device.connectType
                    socketDevices[index] = device.withCopy(
                        connectType = mergedConnectType,
                        host = if (keepConnection) existing.host else device.host,
                        port = if (keepConnection) existing.port else device.port,
                        httpClient = existing.httpClient,
                    )
                }
            }
        }

        return socketDevice
    }

    suspend fun connect(connectDevice: SocketDevice) {
        val httpRouteClientManager = HttpRouteClientManager()
        val fileState = inject<FileState>()
        httpRouteClientManager.onCancelConnect {
            // 401 或连接被取消时，移除该设备的连接状态
            devices.removeAll { it.id == connectDevice.id }
            val updatedDevices = socketDevices.map {
                if (it.id == connectDevice.id) it.withCopy(connectType = Fail, httpClient = null) else it
            }
            socketDevices.clear()
            socketDevices.addAll(updatedDevices)
            fileState.value.updateDesk(FileProtocol.Local, Local())
            // 取消并移除对应心跳任务
            heartbeatJobs.remove(connectDevice.id)?.cancel()
        }
        // 使用独立的 SupervisorJob，避免因 UI 组合作用域取消而中断连接建立
        withContext(Dispatchers.Default + SupervisorJob()) {
            httpRouteClientManager.connect(connectDevice)
        }
        // 在长生命周期作用域中启动心跳任务，避免受 UI 组合作用域取消影响
        heartbeatJobs[connectDevice.id]?.cancel()
        heartbeatJobs[connectDevice.id] = mainScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    httpRouteClientManager.deviceRouteClient.heartbeat()
                }
            } catch (_: Exception) {
                // 401 或连接被取消时，移除该设备的连接状态
                devices.removeAll { it.id == connectDevice.id }
                val updatedDevices = socketDevices.map {
                    if (it.id == connectDevice.id) it.withCopy(connectType = Fail, httpClient = null) else it
                }
                socketDevices.clear()
                socketDevices.addAll(updatedDevices)
                fileState.value.updateDesk(FileProtocol.Local, Local())
                // 取消并移除对应心跳任务
                heartbeatJobs.remove(connectDevice.id)?.cancel()
                // 心跳异常结束，无需额外处理（onCancelConnect/服务端清理会同步状态）
            } finally {
                // 结束即移除记录
                heartbeatJobs.remove(connectDevice.id)
            }
        }
    }


    val shares = mutableStateListOf<Share>()

    // Map<设备id, Pair<设备链接类型, 结束倒计时>>
    val shareRequest = mutableStateMapOf<String, Pair<DeviceConnectType, Long>>()

    @OptIn(ExperimentalTime::class)
    fun updateShareRequest(
        deviceId: String,
        connectionType: DeviceConnectType,
        requestedAt: Long,
        deviceName: String? = null
    ) {
        shareRequest[deviceId] = Pair(connectionType, requestedAt)
        if (connectionType == DeviceConnectType.WAITING) {
            scheduleShareTimeout(deviceId, requestedAt)
            postShareRequestNotification(deviceId, deviceName, requestedAt)
        } else {
            clearShareTimeout(deviceId)
            clearShareRequestNotification(deviceId)
        }
    }

    fun removeShareRequest(deviceId: String) {
        shareRequest.remove(deviceId)
        clearShareTimeout(deviceId)
        clearShareRequestNotification(deviceId)
    }

    // 允许远程设备连接分享服务
    val allowDeviceShareConnection = mutableSetOf<String>()

    // 设置连接状态 Map<设备Id， 设备连接类型>
    val shareConnectionStates = mutableStateMapOf<String, FileShareStatus>()

    // 设备分享会话任务
    private val shareJobs = mutableMapOf<String, Job>()

    private fun resolveDeviceName(deviceId: String, deviceName: String?): String {
        return deviceName
            ?: socketDevices.firstOrNull { it.id == deviceId }?.name
            ?: deviceId
    }

    @OptIn(ExperimentalTime::class)
    private fun postConnectionRequestNotification(deviceId: String, deviceName: String?, requestedAt: Long) {
        val resolvedName = resolveDeviceName(deviceId, deviceName)
        val bundle = RequestNotificationFactory.buildDeviceConnectNotification(
            deviceId = deviceId,
            deviceName = resolvedName,
            timestamp = requestedAt,
            config = notificationConfig
        )
        RequestNotificationDispatcher.post(notificationState, bundle)
    }

    private fun clearConnectionRequestNotification(deviceId: String) {
        val requestId = RequestNotificationFactory.requestId(RequestNotificationKind.DeviceConnect, deviceId)
        RequestNotificationDispatcher.remove(notificationState, requestId)
    }

    @OptIn(ExperimentalTime::class)
    private fun postShareRequestNotification(deviceId: String, deviceName: String?, requestedAt: Long) {
        val resolvedName = resolveDeviceName(deviceId, deviceName)
        val bundle = RequestNotificationFactory.buildDeviceShareNotification(
            deviceId = deviceId,
            deviceName = resolvedName,
            timestamp = requestedAt,
            config = notificationConfig
        )
        RequestNotificationDispatcher.post(notificationState, bundle)
    }

    private fun clearShareRequestNotification(deviceId: String) {
        val requestId = RequestNotificationFactory.requestId(RequestNotificationKind.DeviceShare, deviceId)
        RequestNotificationDispatcher.remove(notificationState, requestId)
    }

    @OptIn(ExperimentalTime::class)
    private fun scheduleConnectionTimeout(deviceId: String, requestedAt: Long) {
        connectionTimeoutJobs.remove(deviceId)?.cancel()
        val deadline = requestedAt + CONNECT_TIMEOUT * 1000L
        connectionTimeoutJobs[deviceId] = mainScope.launch {
            while (connectionRequest[deviceId]?.first == DeviceConnectType.WAITING) {
                val remaining = deadline - Clock.System.now().toEpochMilliseconds()
                if (remaining <= 0) {
                    connectionRequest[deviceId] = Pair(
                        DeviceConnectType.REJECTED,
                        Clock.System.now().toEpochMilliseconds()
                    )
                    clearConnectionRequestNotification(deviceId)
                    break
                }
                delay(1000)
            }
            clearConnectionTimeout(deviceId)
        }
    }

    private fun clearConnectionTimeout(deviceId: String) {
        connectionTimeoutJobs.remove(deviceId)?.cancel()
    }

    @OptIn(ExperimentalTime::class)
    private fun scheduleShareTimeout(deviceId: String, requestedAt: Long) {
        shareTimeoutJobs.remove(deviceId)?.cancel()
        val deadline = requestedAt + CONNECT_TIMEOUT * 1000L
        shareTimeoutJobs[deviceId] = mainScope.launch {
            while (shareRequest[deviceId]?.first == DeviceConnectType.WAITING) {
                val remaining = deadline - Clock.System.now().toEpochMilliseconds()
                if (remaining <= 0) {
                    shareRequest[deviceId] = Pair(
                        DeviceConnectType.REJECTED,
                        Clock.System.now().toEpochMilliseconds()
                    )
                    shareConnectionStates[deviceId] = FileShareStatus.REJECTED
                    clearShareRequestNotification(deviceId)
                    break
                }
                delay(1000)
            }
            clearShareTimeout(deviceId)
        }
    }

    private fun clearShareTimeout(deviceId: String) {
        shareTimeoutJobs.remove(deviceId)?.cancel()
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun share(device: SocketDevice) {
        // 若已存在任务则先取消，确保最新会话
        shareJobs.remove(device.id)?.cancel()

        shareJobs[device.id] = mainScope.launch(Dispatchers.Default) {
            var httpClient: HttpClient? = null
            try {
                LogKit.i("发起共享短轮询: deviceId=${device.id}, host=${device.host}:${device.port}")
                val requestDevice = getSocketDevice()
                val baseUrl = "http://${device.host.replace("[", "").replace("]", "")}:${device.port}"
                httpClient = HttpClient {
                    expectSuccess = false
                    install(HttpTimeout) {
                        requestTimeoutMillis = 2000
                        connectTimeoutMillis = 2000
                        socketTimeoutMillis = 2000
                    }
                }

                var recordedWaiting = false
                while (isActive) {
                    val response = httpClient.post("$baseUrl/api/share/heartbeat") {
                        contentType(ContentType.Application.ProtoBuf)
                        setBody(CryptoProtoBuf.encode(ShareRequestPollRequest(requestDevice)))
                    }

                    if (!response.status.isSuccess()) {
                        val text = response.bodyAsText()
                        LogKit.w("共享短轮询失败: HTTP ${response.status.value} $text")
                        fileShareState.value.sendFile[device.id] = FileShareStatus.ERROR
                        break
                    }

                    val fileShareStatus = try {
                        val bytes = response.bodyAsBytes()
                        CryptoProtoBuf.decode<ShareRequestPollResponse>(bytes).status
                    } catch (e: Exception) {
                        LogKit.e("共享短轮询解析失败: ${e.message}", e)
                        fileShareState.value.sendFile[device.id] = FileShareStatus.ERROR
                        break
                    }

                    LogKit.d("共享短轮询状态: status=$fileShareStatus, deviceId=${device.id}")
                    when (fileShareStatus) {
                        FileShareStatus.SENDING -> {}
                        FileShareStatus.REJECTED -> {}
                        FileShareStatus.ERROR -> {}
                        FileShareStatus.COMPLETED -> {
                            LogKit.i("共享短轮询完成，允许对方连接: deviceId=${device.id}")
                            allowDeviceShareConnection.add(device.id)
                        }

                        FileShareStatus.WAITING -> {
                            LogKit.d("共享短轮询等待对方确认: deviceId=${device.id}")
                            allowDeviceShareConnection.add(device.id)
                            if (!recordedWaiting) {
                                recordedWaiting = true
                                fileShareState.value.shareToDevices[device.id]?.second?.forEach { fileSimpleInfo ->
                                    database.shareHistoryQueries.insert(
                                        fileName = fileSimpleInfo.name,
                                        filePath = fileSimpleInfo.path,
                                        fileSize = fileSimpleInfo.size,
                                        isDirectory = fileSimpleInfo.isDirectory,
                                        sourceDeviceId = getSocketDevice().id,
                                        targetDeviceId = device.id,
                                        isOutgoing = true,
                                        status = fileShareStatus,
                                        errorMessage = "",
                                        savePath = ""
                                    ).awaitDatabaseReady()
                                }
                            }
                        }
                    }
                    fileShareState.value.sendFile[device.id] = fileShareStatus

                    if (fileShareStatus != FileShareStatus.WAITING && fileShareStatus != FileShareStatus.SENDING) {
                        break
                    }
                    delay(1000L)
                }
            } catch (_: CancellationException) {
                // 取消分享会话：重置状态
                LogKit.d("共享短轮询会话已取消: deviceId=${device.id}")
            } catch (e: Exception) {
                LogKit.e("共享短轮询会话异常: ${e.message}", e)
                fileShareState.value.sendFile[device.id] = FileShareStatus.ERROR
            } finally {
                // 关闭本次会话的 HttpClient
                runCatching { httpClient?.close() }
                LogKit.d("共享短轮询会话已结束并关闭: deviceId=${device.id}")
            }
        }
    }

    fun cancelShare(deviceId: String) {
        // 取消共享轮询任务
        shareJobs.remove(deviceId)?.cancel()
        // 撤销允许连接标记，避免对方继续访问
        allowDeviceShareConnection.remove(deviceId)
        // 清理状态，恢复为未开始
        fileShareState.value.sendFile.remove(deviceId)
    }


    fun connectShare(device: SocketDevice) {
        mainScope.launch(Dispatchers.Default) {
            try {
                val clientManager = HttpShareRouteClientManager()
                clientManager.share(device)
            } catch (e: Exception) {
                LogKit.e("连接共享失败: ${e.message}", e)
            }
        }
    }
}
