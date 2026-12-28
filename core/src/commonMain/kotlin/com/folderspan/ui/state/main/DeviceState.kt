package com.folderspan.ui.state.main

import com.folderspan.ui.state.sharedSnapshotState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import app.cash.sqldelight.db.SqlDriver
import com.folderspan.runtime.RuntimeServiceFailures
import com.folderspan.PlatformType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.ShareHistoryInput
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.share.Share
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.extensions.randomString
import com.folderspan.getSocketDevice
import com.folderspan.localization.LocalizedMessage
import com.folderspan.localization.LocalizedMessageKeys
import com.folderspan.notification.*
import com.folderspan.service.account.AccountDeviceAutomation
import com.folderspan.service.account.AccountDeviceLanDecision
import com.folderspan.service.account.AccountDeviceNonceReplayCache
import com.folderspan.service.account.AccountDeviceProofContext
import com.folderspan.service.account.AccountDeviceProofVerification
import com.folderspan.service.account.AccountDeviceTrustRefreshTrigger
import com.folderspan.service.account.AccountDeviceTrustRegistry
import com.folderspan.service.account.ACCOUNT_DEVICE_CHALLENGE_HEADER
import com.folderspan.service.account.ACCOUNT_DEVICE_DISCOVERY_PURPOSE
import com.folderspan.service.account.accountDeviceProofFromHeaders
import com.folderspan.service.account.accountDeviceSha256
import com.folderspan.service.account.newAccountDeviceNonce
import com.folderspan.service.account.resolveAccountDeviceLanDecision
import com.folderspan.service.account.verifyAccountDeviceProof
import com.folderspan.service.data.*
import com.folderspan.service.data.ConnectType.Fail
import com.folderspan.service.http.client.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import com.folderspan.service.http.getNetworkInterfacesInfo
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.service.http.server.getLocalIpv4Set
import com.folderspan.service.http.server.selectAdvertisedHttpHost
import com.folderspan.service.http.tls.DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import com.folderspan.service.http.tls.containsMessage
import com.folderspan.service.http.tls.normalizeTlsFingerprintSha256
import com.folderspan.service.message.DeviceMessageLiveEndpointRegistry
import com.folderspan.service.message.DeviceConversationSummary
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageService
import com.folderspan.service.message.DeviceMessageFilter
import com.folderspan.service.message.DeviceStoredMessage
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.IncomingDeviceMessageCoordinator
import com.folderspan.service.message.SqlDelightDeviceMessageStore
import com.folderspan.service.session.DeviceIdentityTrust
import com.folderspan.service.session.DeviceLanBeaconListener
import com.folderspan.service.session.DeviceLanBeacons
import com.folderspan.service.session.DeviceSessionClientManager
import com.folderspan.service.session.ReadOnlyShareSessionAdapter
import com.folderspan.service.session.identifyDeviceSessionEndpoint
import com.folderspan.service.session.resolveLanBeaconLocalHosts
import com.folderspan.service.session.shouldAcceptLanBeacon
import com.folderspan.service.session.usesTriggeredDeviceDiscovery
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DeviceSharePathGrant
import com.folderspan.ui.state.device.DeviceSharePathScope
import com.folderspan.ui.state.device.DeviceTokenFingerprint
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileShareStatus
import com.folderspan.ui.state.file.FileState
import com.folderspan.utils.*
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.utils.io.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.component.inject
import strings.AppStrings
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private const val ACCOUNT_AUTO_CONNECT_RETRY_MILLIS = 5_000L
private const val DISCOVERY_REQUEST_TIMEOUT_MILLIS = 3_000L
private const val DISCOVERY_CONNECT_TIMEOUT_MILLIS = 1_000L
private const val FIRST_SHARE_HEARTBEAT_TIMEOUT_MILLIS = 5_000L
private const val SHARE_HEARTBEAT_TIMEOUT_MILLIS = 2_000L

data class HttpDeviceConnectionFailure(
    val device: SocketDevice,
    val error: Throwable,
)

internal suspend fun resolveManualSessionDevice(
    host: String,
    port: Int,
    knownDevices: List<SocketDevice>,
    identify: suspend (host: String, port: Int) -> SocketDevice,
): SocketDevice {
    val normalizedHost = host.trim()
    val knownDevice = knownDevices.firstOrNull { device ->
        device.transportType == DeviceTransportType.Session &&
            device.id.isNotBlank() &&
            device.normalizedTlsFingerprint().isNotBlank() &&
            device.host.trim().equals(normalizedHost, ignoreCase = true) &&
            device.httpsPortOrFallback() == port
    }
    return knownDevice?.withCopy(
        host = normalizedHost,
        httpsPort = port,
    ) ?: identify(normalizedHost, port)
}

internal fun resolveDeviceMessageEndpointSelection(
    selected: DeviceMessageEndpointIdentity?,
    preferred: Pair<String, DeviceMessageTransport>?,
    liveEndpoints: Set<DeviceMessageEndpointIdentity>,
): DeviceMessageEndpointIdentity? {
    if (selected != null && selected in liveEndpoints) return selected
    val (peerDeviceId, transport) = preferred ?: return null
    return liveEndpoints.singleOrNull { identity ->
        identity.peerDeviceId == peerDeviceId && identity.transport == transport
    }
}

abstract class LocalDeviceState internal constructor() : KoinComponent, AccountDeviceAutomation {
    internal val database by inject<FolderSpanDatabase>()
    private val shareHistoryStore by inject<ShareHistoryStore>()
    private val deviceCertificateState by inject<DeviceCertificateState>()
    private val fileShareState by inject<FileShareState>()
    internal val notificationState by inject<NotificationState>()
    private val taskState by inject<TaskState>()
    private val mainState by inject<MainState>()
    private val accountDeviceTrustRegistry by inject<AccountDeviceTrustRegistry>()
    private val accountDeviceTrustRefreshTrigger by inject<AccountDeviceTrustRefreshTrigger>()
    private val accountDeviceNonceReplayCache by inject<AccountDeviceNonceReplayCache>()
    internal val mainScope = MainScope() + CoroutineExceptionHandler { _, error ->
        RuntimeServiceFailures.report("devices", error)
    }
    internal val deviceMessageStore by lazy { SqlDelightDeviceMessageStore(database) { get<SqlDriver>() } }
    internal val deviceMessageEndpointRegistry = DeviceMessageLiveEndpointRegistry()
    val conversationTransfers = ConversationTransfers(this) { peer -> _openDeviceMessageConversationId.value == peer }
    val textShares = DeviceTextShares(this) { peer -> _openDeviceMessageConversationId.value == peer }
    private val _deviceMessageConversations = MutableStateFlow<List<DeviceConversationSummary>>(emptyList())
    val deviceMessageConversations: StateFlow<List<DeviceConversationSummary>> = _deviceMessageConversations
    private val _deviceMessageRevision = MutableStateFlow(0L)
    val deviceMessageRevision: StateFlow<Long> = _deviceMessageRevision
    val deviceMessageLiveEndpoints: StateFlow<Set<DeviceMessageEndpointIdentity>> =
        deviceMessageEndpointRegistry.liveEndpoints
    private val _selectedDeviceMessageEndpoint = MutableStateFlow<DeviceMessageEndpointIdentity?>(null)
    val selectedDeviceMessageEndpoint: StateFlow<DeviceMessageEndpointIdentity?> =
        _selectedDeviceMessageEndpoint
    private var selectedDeviceMessageTransport: Pair<String, DeviceMessageTransport>? = null
    private val _openDeviceMessageConversationId = MutableStateFlow<String?>(null)
    internal val incomingDeviceMessageCoordinator by lazy {
        IncomingDeviceMessageCoordinator(
            store = deviceMessageStore,
            endpointRegistry = deviceMessageEndpointRegistry,
            isConversationOpen = { peerDeviceId ->
                _openDeviceMessageConversationId.value == peerDeviceId
            },
            onIncomingPersisted = {
                mainScope.launch { refreshDeviceMessageConversations() }
            },
        )
    }
    internal val deviceMessageService by lazy {
        DeviceMessageService(
            store = deviceMessageStore,
            endpointRegistry = deviceMessageEndpointRegistry,
            onOutgoingChanged = {
                mainScope.launch { refreshDeviceMessageConversations() }
            },
        )
    }

    suspend fun refreshDeviceMessageConversations() {
        try {
            _deviceMessageConversations.value = deviceMessageStore.conversations()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            LogKit.e(AppStrings.device_message_storage_failed, error)
        }
        _deviceMessageRevision.value += 1L
    }

    suspend fun loadDeviceMessagePage(
        peerDeviceId: String,
        limit: Long = 50L,
        offset: Long = 0L,
    ): List<DeviceStoredMessage> = deviceMessageStore.page(peerDeviceId, limit, offset)

    suspend fun searchDeviceMessages(
        peer: String, query: String, offset: Long, filter: DeviceMessageFilter, limit: Long,
    ): List<DeviceStoredMessage> {
        val live = conversationTransfers.activeBatches(peer)
        return withContext(Dispatchers.Default) {
            deviceMessageStore.search(peer, query, limit, offset, filter, live)
        }
    }

    suspend fun conversationMatches(query: String): Map<String, Long> = withContext(Dispatchers.Default) {
        deviceMessageStore.conversationMatches(query)
    }

    suspend fun deviceMessageOffset(message: DeviceStoredMessage): Long =
        deviceMessageStore.pageOffset(message.peerDeviceId, message.sentAtMillis, message.localId)

    suspend fun loadOlderDeviceMessages(
        peerDeviceId: String,
        beforeSentAtMillis: Long,
        beforeLocalId: Long,
        limit: Long = 50L,
    ): List<DeviceStoredMessage> = deviceMessageStore.pageBefore(
        peerDeviceId = peerDeviceId,
        beforeSentAtMillis = beforeSentAtMillis,
        beforeLocalId = beforeLocalId,
        limit = limit,
    )

    fun availableDeviceMessageEndpoints(peerDeviceId: String): List<DeviceMessageEndpointIdentity> =
        deviceMessageLiveEndpoints.value
            .filter { identity -> identity.peerDeviceId == peerDeviceId }
            .sortedWith(compareBy<DeviceMessageEndpointIdentity> { it.transport.name }.thenBy { it.connectionId })

    fun resolveDeviceMessageEndpoint(device: SocketDevice): DeviceMessageEndpointIdentity? {
        return deviceMessageLiveEndpoints.value.singleOrNull { identity ->
            identity.peerDeviceId == device.id && identity.transport == DeviceMessageTransport.Session
        }
    }

    fun selectDeviceMessageEndpoint(identity: DeviceMessageEndpointIdentity?): Boolean {
        if (identity != null && identity !in deviceMessageLiveEndpoints.value) return false
        _selectedDeviceMessageEndpoint.value = identity
        selectedDeviceMessageTransport = identity?.let { it.peerDeviceId to it.transport }
        return true
    }

    fun selectDeviceMessageEndpoint(device: SocketDevice): DeviceMessageEndpointIdentity? =
        resolveDeviceMessageEndpoint(device)?.also { identity ->
            _selectedDeviceMessageEndpoint.value = identity
            selectedDeviceMessageTransport = identity.peerDeviceId to identity.transport
        }

    fun openDeviceMessageConversation(
        peerDeviceId: String,
        endpointIdentity: DeviceMessageEndpointIdentity?,
    ) {
        _openDeviceMessageConversationId.value = peerDeviceId
        _selectedDeviceMessageEndpoint.value = endpointIdentity?.takeIf { identity ->
            identity.peerDeviceId == peerDeviceId && identity in deviceMessageLiveEndpoints.value
        }
        selectedDeviceMessageTransport = _selectedDeviceMessageEndpoint.value?.let { identity ->
            identity.peerDeviceId to identity.transport
        }
        mainScope.launch {
            deviceMessageStore.markConversationRead(peerDeviceId)
            refreshDeviceMessageConversations()
        }
    }

    fun closeDeviceMessageConversation(peerDeviceId: String) {
        if (_openDeviceMessageConversationId.value == peerDeviceId) {
            _openDeviceMessageConversationId.value = null
            _selectedDeviceMessageEndpoint.value = null
            selectedDeviceMessageTransport = null
        }
    }

    suspend fun sendDeviceMessage(
        endpointIdentity: DeviceMessageEndpointIdentity,
        body: String,
    ): Result<DeviceStoredMessage> = deviceMessageService.send(endpointIdentity, body)

    suspend fun retryDeviceMessage(
        endpointIdentity: DeviceMessageEndpointIdentity,
        messageId: String,
    ): Result<DeviceStoredMessage> = deviceMessageService.retry(endpointIdentity, messageId)

    suspend fun deleteDeviceMessageConversation(peerDeviceId: String) {
        deviceMessageStore.deleteConversation(peerDeviceId)
        if (_openDeviceMessageConversationId.value == peerDeviceId) {
            _openDeviceMessageConversationId.value = null
            _selectedDeviceMessageEndpoint.value = null
            selectedDeviceMessageTransport = null
        }
        refreshDeviceMessageConversations()
    }
    private val notificationConfig = NotificationFactoryConfig(
        showInBell = true,
        showInBanner = true,
        sendSystemNotification = true
    )
    private val connectionTimeoutJobs = mutableMapOf<String, Job>()
    private val shareTimeoutJobs = mutableMapOf<String, Job>()
    internal val accountAuthorizedDeviceIds = mutableSetOf<String>()
    private val accountAutoConnectMutex = Mutex()
    private val accountAutoConnectInFlight = mutableSetOf<String>()
    private val accountAutoConnectRetryAfter = mutableMapOf<String, Long>()
    private val discoveryClientConfig: HttpClientConfig<*>.() -> Unit = {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = DISCOVERY_REQUEST_TIMEOUT_MILLIS
            connectTimeoutMillis = DISCOVERY_CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = DISCOVERY_REQUEST_TIMEOUT_MILLIS
        }
    }
    private val discoveryPingPool = DiscoveryCapturingClientPool(config = discoveryClientConfig)
    private val client = createDiscoveryNoProxyHttpClient(LeafCertificateCapture(), discoveryClientConfig)
    internal open fun onConnectionDecision(deviceId: String, connectionType: DeviceConnectType) = Unit
    internal open fun revokeConnectionApproval(deviceId: String) = Unit
    internal open suspend fun onNetworkChanged() = Unit
    internal open fun startAdditionalTransports() = Unit
    internal open suspend fun stopAdditionalTransports() = Unit
    internal open suspend fun refreshDiscoveredDevices() = Unit
    internal open fun connectAdditionalTransport(device: SocketDevice): Boolean = false
    internal open fun disconnectShareTransport(deviceId: String) = Unit
    internal open suspend fun connectAlternateShare(device: SocketDevice, sessionFailure: Throwable?): Share? = null

    private val _isDeviceAdd: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isDeviceAdd: StateFlow<Boolean> = _isDeviceAdd
    fun updateDeviceAdd(value: Boolean) {
        if (value && !SettingsUtils.ensureSoftwareConsent()) return
        _isDeviceAdd.value = value
    }

    private val _pendingConnectNewDevice: MutableStateFlow<SocketDevice?> = MutableStateFlow(null)
    val pendingConnectNewDevice: StateFlow<SocketDevice?> = _pendingConnectNewDevice

    private val _httpDeviceConnectionFailure: MutableStateFlow<HttpDeviceConnectionFailure?> =
        MutableStateFlow(null)
    val httpDeviceConnectionFailure: StateFlow<HttpDeviceConnectionFailure?> =
        _httpDeviceConnectionFailure

    fun consumeHttpDeviceConnectionFailure() {
        _httpDeviceConnectionFailure.value = null
    }

    fun trustHttpDeviceConnectionFailureNewCertificateAndConnect() {
        val failure = _httpDeviceConnectionFailure.value ?: return
        if (!failure.error.containsMessage(DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)) return
        val device = failure.device
        if (device.normalizedTlsFingerprint().isBlank()) return

        _httpDeviceConnectionFailure.value = null
        updateSocketDeviceConnectType(device, ConnectType.Loading)
        mainScope.launch {
            try {
                connectHttpDevice(device, allowChangedTrustedCertificate = true)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                LogKit.e(AppStrings.ui_device_connection_failed_arg0.format(arg0 = (device.id)), error)
                updateSocketDeviceConnectType(device, Fail)
            }
        }
    }

    fun requestConnectNewDevice(device: SocketDevice) {
        _pendingConnectNewDevice.value = device
    }

    fun consumeConnectNewDevice() {
        _pendingConnectNewDevice.value = null
    }

    val devices = sharedSnapshotState { mutableStateListOf<Device>() }

    val socketDevices = sharedSnapshotState { mutableStateListOf<SocketDevice>() }

    // 存储已连接的远程设备ID和连接时间的映射，key为设备ID，value为连接时间戳
    val remoteDeviceConnections = sharedSnapshotState { mutableStateMapOf<String, Long>() }
    private val remoteDeviceLastSeenMutex = Mutex()
    private val remoteDeviceLastSeen = mutableMapOf<String, Long>()

    private val remoteDeviceConnectionMonitor = RemoteDeviceConnectionMonitor(
        scope = mainScope,
        getConnections = { remoteDeviceLastSeenMutex.withLock { remoteDeviceLastSeen.toMap() } },
        onStale = { candidateIds ->
            val staleIds = remoteDeviceLastSeenMutex.withLock {
                findStaleRemoteDeviceConnectionIds(
                    connections = remoteDeviceLastSeen
                        .filterKeys { deviceId -> deviceId in candidateIds },
                    nowMs = Clock.System.now().toEpochMilliseconds(),
                ).also { confirmedIds ->
                    confirmedIds.forEach(remoteDeviceLastSeen::remove)
                }
            }
            if (staleIds.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    staleIds.forEach { deviceId ->
                        remoteDeviceConnections.remove(deviceId)
                        deviceCertificateState.removeDeviceToken(deviceId)
                    }
                }
            }
        },
    )

    suspend fun registerRemoteDeviceConnection(
        deviceId: String,
        token: String,
        roleId: Long,
        fingerprint: DeviceTokenFingerprint,
    ) {
        val connectedAt = Clock.System.now().toEpochMilliseconds()
        remoteDeviceLastSeenMutex.withLock {
            remoteDeviceLastSeen[deviceId] = connectedAt
        }
        withContext(Dispatchers.Main) {
            deviceCertificateState.addDeviceSessionTokenAndPermission(deviceId, token, roleId, fingerprint)
            remoteDeviceConnections[deviceId] = connectedAt
        }
    }

    suspend fun markRemoteDeviceConnected(deviceId: String) {
        val connectedAt = Clock.System.now().toEpochMilliseconds()
        remoteDeviceLastSeenMutex.withLock {
            remoteDeviceLastSeen[deviceId] = connectedAt
        }
    }

    private val _loadingDevices: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val loadingDevices: StateFlow<Boolean> = _loadingDevices
    fun updateLoadingDevices(value: Boolean) {
        _loadingDevices.value = value
    }
    private val _scannerPaused: MutableStateFlow<Boolean> = MutableStateFlow(false)
    private var scannerJob: Job? = null
    private val lanBeaconListener = DeviceLanBeaconListener(mainScope, ::handleIncomingLanBeacon)

    fun pauseScanner() {
        if (!PlatformType.usesTriggeredDeviceDiscovery()) return
        _scannerPaused.value = true
        scannerJob?.cancel()
        updateLoadingDevices(false)
    }

    // Map<设备id, Pair<设备链接类型, 结束倒计时>>
    val connectionRequest = sharedSnapshotState { mutableStateMapOf<String, Pair<DeviceConnectType, Long>>() }
    val connectionRequestsMissingNotification = sharedSnapshotState { mutableStateMapOf<String, Long>() }

    fun updateConnectionRequest(
        deviceId: String,
        connectionType: DeviceConnectType,
        requestedAt: Long,
        deviceName: String? = null
    ) {
        connectionRequest[deviceId] = Pair(connectionType, requestedAt)
        if (connectionType == DeviceConnectType.WAITING) {
            scheduleConnectionTimeout(deviceId, requestedAt)
            val notificationResult = postConnectionRequestNotification(deviceId, deviceName, requestedAt)
            if (notificationResult.needsFallbackHandling()) {
                connectionRequestsMissingNotification[deviceId] = requestedAt
                LogKit.w(
                    AppStrings.ui_connection_request_does_not_establish_visible_notification_remains_waiting.format(arg0 = deviceId) +
                        "inAppStored=${notificationResult.inAppStored}, " +
                        "inAppVisible=${notificationResult.inAppVisible}, " +
                        "systemRequested=${notificationResult.systemNotificationRequested}, " +
                        "systemSuppressed=${notificationResult.systemNotificationSuppressed}, " +
                        "systemPosted=${notificationResult.systemNotificationPosted}"
                )
            } else {
                connectionRequestsMissingNotification.remove(deviceId)
            }
        } else {
            clearConnectionTimeout(deviceId)
            clearConnectionRequestNotification(deviceId)
            connectionRequestsMissingNotification.remove(deviceId)
            onConnectionDecision(deviceId, connectionType)
        }
    }

    fun removeConnectionRequest(deviceId: String) {
        connectionRequest.remove(deviceId)
        clearConnectionTimeout(deviceId)
        clearConnectionRequestNotification(deviceId)
        connectionRequestsMissingNotification.remove(deviceId)
    }

    // 管理每台设备的心跳任务
    private val heartbeatJobs = mutableMapOf<String, Job>()
    private val sessionConnectionAttempts = mutableMapOf<String, Deferred<Unit>>()
    private val sessionConnectionManagers = mutableMapOf<String, DeviceSessionClientManager>()

    private val presenceMonitor = DevicePresenceMonitor(
        scope = mainScope,
        client = client,
        getProbeTargets = {
            withContext(Dispatchers.Main) {
                sessionPresenceProbeTargets(socketDevices)
            }
        },
        onStale = ::handleStaleHttpDevices,
        getNetworkSignature = { localNetworkSignature(getNetworkInterfacesInfo()) },
        onNetworkChanged = ::handleLocalNetworkChanged,
    )

    private suspend fun handleStaleHttpDevices(staleIds: Set<String>) {
        removeSessionSocketDevices(candidateIds = staleIds)
    }

    private val localNetworkRevision = MutableStateFlow(0L)
    internal val networkChanges: StateFlow<Long> = localNetworkRevision

    private suspend fun handleLocalNetworkChanged() {
        localNetworkRevision.update { it + 1 }
        onNetworkChanged()
        val removedIds = removeSessionSocketDevices(onlyInactive = true)
        removedIds.forEach { deviceId -> presenceMonitor.forget(deviceId) }
    }

    private suspend fun removeSessionSocketDevices(
        candidateIds: Set<String>? = null,
        onlyInactive: Boolean = false,
    ): Set<String> {
        val fileState = inject<FileState>().value
        return withContext(Dispatchers.Main) {
            val staleDevices = socketDevices.filter { item ->
                (candidateIds == null || item.id in candidateIds) &&
                    item.canExpireFromDiscovery(connectionRequest[item.id]?.first) &&
                    (!onlyInactive || !item.hasActiveConnection())
            }
            staleDevices.forEach { item ->
                item.httpClient?.disconnect(notifyCancel = false)
            }
            val removableIds = staleDevices.map { item -> item.id }.toSet()
            socketDevices.removeAll { item ->
                item.transportType == DeviceTransportType.Session && item.id in removableIds
            }
            if (_pendingConnectNewDevice.value?.id in removableIds) {
                _pendingConnectNewDevice.value = null
            }
            removableIds.forEach { deviceId ->
                heartbeatJobs.remove(deviceId)?.cancel()
                restoreDeviceAfterDisconnect(deviceId)
                syncCurrentDeskAfterHttpDisconnect(deviceId, fileState)
            }
            removableIds
        }
    }

    suspend fun markHttpDeviceSeen(deviceId: String) {
        presenceMonitor.markSeen(deviceId)
    }

    suspend fun snapshotSocketDevices(
        transportType: DeviceTransportType? = null,
    ): List<SocketDevice> = withContext(Dispatchers.Main) {
        socketDevices
            .filter { item -> transportType == null || item.transportType == transportType }
            .map { item -> item.withCopy() }
    }

    suspend fun snapshotConnectionRequests(): Map<String, Pair<DeviceConnectType, Long>> =
        withContext(Dispatchers.Main) { connectionRequest.toMap() }

    suspend fun connectDiscoveredDevice(
        deviceId: String,
        transportType: DeviceTransportType,
    ): SocketDevice {
        val device = withContext(Dispatchers.Main) {
            socketDevices.firstOrNull { item ->
                item.id == deviceId && item.transportType == transportType
            }?.withCopy()
        } ?: throw NoSuchElementException("online device was not found")
        connect(device)
        return snapshotSocketDevices(transportType)
            .firstOrNull { item -> item.id == deviceId }
            ?: device
    }

    private var started = false

    suspend fun start() = withContext(Dispatchers.Main) {
        if (!SettingsUtils.isWelcomeAgreementAccepted()) return@withContext
        check(mainScope.isActive) { "Device services have stopped" }
        if (started) return@withContext
        started = true
        presenceMonitor.start()
        mainScope.launch {
            deviceMessageStore.recoverInterruptedSends()
            refreshDeviceMessageConversations()
        }
        deviceMessageLiveEndpoints
            .onEach { endpoints ->
                _selectedDeviceMessageEndpoint.value = resolveDeviceMessageEndpointSelection(
                    selected = _selectedDeviceMessageEndpoint.value,
                    preferred = selectedDeviceMessageTransport,
                    liveEndpoints = endpoints,
                )
            }
            .launchIn(mainScope)
        remoteDeviceConnectionMonitor.start()
        lanBeaconListener.start()
        startAdditionalTransports()
    }

    suspend fun stop() = withContext(Dispatchers.Main) {
        val sessionClients = (socketDevices.mapNotNull { it.sessionClient } + shareSessionManagers.values).distinct()
        val httpClients = socketDevices.mapNotNull { it.httpClient }.distinct()
        RuntimeServiceFailures.observe("device-presence-stop") { presenceMonitor.stop() }
        RuntimeServiceFailures.observe("device-monitor-stop") { remoteDeviceConnectionMonitor.stop() }
        RuntimeServiceFailures.observe("device-beacon-stop") { lanBeaconListener.stop() }
        mainScope.coroutineContext[Job]?.cancelAndJoin()
        stopAdditionalTransports()
        sessionClients.forEach { session -> RuntimeServiceFailures.observe("device-session-stop") { session.stop() } }
        httpClients.forEach { http -> RuntimeServiceFailures.observe("device-http-stop") { http.disconnect(notifyCancel = false) } }
        client.close()
    }

    suspend fun scanner(resumeIfPaused: Boolean = false) {
        if (!SettingsUtils.ensureSoftwareConsent()) return
        if (!PlatformType.usesTriggeredDeviceDiscovery()) return
        if (resumeIfPaused) {
            _scannerPaused.value = false
        }
        if (_scannerPaused.value || scannerJob?.isActive == true) return

        val currentJob = currentCoroutineContext().job
        scannerJob = currentJob
        updateLoadingDevices(true)
        try {
            refreshDiscoveredDevices()
        } finally {
            if (scannerJob == currentJob) {
                scannerJob = null
                updateLoadingDevices(false)
            }
        }
    }

    open suspend fun getRemoteDeviceTheme(device: Device, isDark: Boolean): Result<DeviceThemeResponse>? {
        device.host.values.firstOrNull()?.deviceRouteClient?.getDeviceTheme(isDark)?.let { return it }
        val sessionClient = withContext(Dispatchers.Main) {
            socketDevices.firstOrNull { item ->
                item.id == device.id && item.sessionClient != null
            }?.sessionClient
        }
        sessionClient?.deviceRouteClient?.getDeviceTheme(isDark)?.let { return it }
        return null
    }

    fun updateSocketDeviceConnectType(device: SocketDevice, connectType: ConnectType) {
        if (device.transportType == DeviceTransportType.Session ||
            socketDevices.none { it.id == device.id && it.transportType == DeviceTransportType.Session && it.hasActiveConnection() }
        ) {
            devices.removeAll { item -> item.id == device.id }
        }
        val updatedDevices = socketDevices.map { item ->
            if (!item.matchesRecord(device)) return@map item
            val keepHttpClient =
                item.transportType == DeviceTransportType.Session &&
                    (connectType == ConnectType.Connect || connectType == ConnectType.Loading)
            item.withCopy(
                connectType = connectType,
                httpClient = if (keepHttpClient) item.httpClient else null,
                sessionClient = if (keepHttpClient) item.sessionClient else null,
            )
        }
        socketDevices.clear()
        socketDevices.addAll(updatedDevices)
    }

    open fun disconnectSocketDevice(device: SocketDevice): Boolean {
        val attempt = sessionConnectionAttempts.remove(device.id)
        attempt?.cancel()
        val manager = sessionConnectionManagers[device.id] ?: device.sessionClient
        val disconnected = manager?.disconnect() == true || device.httpClient?.disconnect() == true || attempt != null
        if (return disconnected || device.connectType == ConnectType.Loading) {
            updateSocketDeviceConnectType(device, ConnectType.UnConnect)
        }
        return disconnected || device.connectType == ConnectType.Loading
    }

    // 手动指定发现地址，设备保存和连接策略与自动发现共用同一流程。
    suspend fun connectDeviceByAddress(ip: String, port: Int): SocketDevice? {
        if (!SettingsUtils.ensureSoftwareConsent()) return null
        LogKit.i(AppStrings.ui_manual_ip_session_connection_host_arg0_port_arg1.format(arg0 = ip, arg1 = port.toString()))
        val socketDevice = resolveManualSessionDevice(
            host = ip,
            port = port,
            knownDevices = snapshotSocketDevices(DeviceTransportType.Session),
            identify = ::identifyDeviceSessionEndpoint,
        )
        ingestDiscoveredLanDevice(socketDevice, getLocalIpv4Set())
        return socketDevice
    }

    private suspend fun handleIncomingLanBeacon(host: String, payload: ByteArray) {
        val self = runCatching { getSocketDevice() }.getOrNull()
        val localDeviceId = self?.id.orEmpty()
        val localIpSet = resolveLanBeaconLocalHosts(
            detectedLocalHosts = getLocalIpv4Set(),
            localDeviceHost = self?.host,
        )
        val beacon = DeviceLanBeacons.decode(payload) ?: return
        if (!shouldAcceptLanBeacon(host, beacon.deviceId, localDeviceId, localIpSet)) {
            return
        }
        val status = DeviceLanBeacons.discoveryStatus(beacon) ?: return
        ingestDiscoveredLanDevice(
            DeviceLanBeacons.toSocketDevice(beacon, host).withCopy(discoveryStatus = status),
            localIpSet,
        )
    }

    private suspend fun ingestDiscoveredLanDevice(device: SocketDevice, localIpSet: Set<String>) {
        if (device.id.isBlank()) return
        if (device.host in localIpSet) {
            return
        }
        if (device.discoveryStatus == DeviceDiscoveryStatus.Unverified) {
            // Discovery is visible, but cannot persist peer metadata or trigger saved auto-connect policies.
            withContext(Dispatchers.Main) {
                device.connectType = ConnectType.UnConnect
                val stored = upsertDiscoveredSocketDevice(socketDevices, device)
                if (stored === device) presenceMonitor.markSeen(device.id)
            }
            return
        }
        presenceMonitor.markSeen(device.id)
        val deviceData = database.deviceQueries.queryById(device.id).executeAsOneOrNullAwait()
        if (deviceData == null) {
            database.deviceQueries.insert(
                id = device.id,
                name = device.name,
                host = device.host,
                port = device.httpsPort.toLong(),
                type = device.type
            ).awaitDatabaseReady()
            SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
        } else if ((deviceData.name != device.name && deviceData.hasRemarks == false) || deviceData.type != device.type) {
            database.deviceQueries.updateNameAndTypeById(device.name, device.type, device.id)
                .awaitDatabaseReady()
            SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
        }
        val savedPolicy = database.deviceConnectQueries
            .queryByIdAndCategory(device.id, DeviceCategory.CLIENT)
            .executeAsOneOrNullAwait()
        applyDiscoveredConnectType(device, savedPolicy?.connectionType)
        val nowEpochMillis = Clock.System.now().toEpochMilliseconds()
        val accountFeatureEnabled = SettingsUtils.fileShare.isAccountDeviceAutoConnectEnabled()
        val snapshot = accountDeviceTrustRegistry.state.value
        val accountDecision = resolveAccountDeviceLanDecision(
            featureEnabled = accountFeatureEnabled,
            snapshot = snapshot,
            nowEpochMillis = nowEpochMillis,
            deviceKey = device.id,
            proofVerification = AccountDeviceProofVerification.Missing,
            permanentlyRejected = savedPolicy?.connectionType == DeviceConnectType.PERMANENTLY_BANNED,
            connectedOrConnecting = isConnectedOrConnecting(device.id),
        )
        val shouldAutoConnect = savedPolicy?.connectionType == DeviceConnectType.AUTO_CONNECT ||
            accountDecision == AccountDeviceLanDecision.AutoConnect
        if (shouldAutoConnect && !isConnectedOrConnecting(device.id) && beginAccountAutoConnect(device.id, nowEpochMillis)) {
            LogKit.i(AppStrings.ui_device_auto_connected_id_arg0_policy_arg1_account_arg2.format(arg0 = (device.id), arg1 = (savedPolicy?.connectionType).toString(), arg2 = (accountDecision).toString()))
            device.connectType = ConnectType.Loading
            try {
                connect(connectDevice = device)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LogKit.e(AppStrings.ui_account_device_connection_failed_arg0.format(arg0 = (device.id)), error)
                device.connectType = Fail
                recordAccountAutoConnectFailure(device.id, nowEpochMillis)
            } finally {
                finishAccountAutoConnect(device.id)
            }
        }
        withContext(Dispatchers.Main) {
            upsertDiscoveredSocketDevice(
                socketDevices = socketDevices,
                device = device,
            )
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun pingDevice(ip: String, port: Int, localIpSet: Set<String>? = null): SocketDevice? {
        // 构造将要发送的本机设备信息：若本机 host 与目标 ip 不在同一网段(/24)，
        // 则选择一个与目标 ip 同网段的本机 IPv4 地址作为 host。
        val localAddresses = getAllIPAddresses(SocketClientIPEnum.IPV4_UP)
        val selfDevice = getSocketDevice()
        val requestDevice = selfDevice.withCopy(
            host = selectAdvertisedHttpHost(
                currentHost = selfDevice.host,
                targetHost = ip,
                candidateHosts = localAddresses,
            )
        )
        val resolvedLocalIps = localIpSet ?: getLocalIpv4Set(listOf(requestDevice.host))
        if (ip in resolvedLocalIps) {
            // 避免向本机或本地地址发送 Ping。
            return null
        }

        val accountFeatureEnabled = SettingsUtils.fileShare.isAccountDeviceAutoConnectEnabled()
        if (accountFeatureEnabled && accountDeviceTrustRegistry.state.value.isNearExpiry(Clock.System.now().toEpochMilliseconds())) {
            accountDeviceTrustRefreshTrigger.refreshIfNeeded(force = false)
        }
        val discoveryChallenge = if (accountFeatureEnabled) newAccountDeviceNonce() else ""
        val encryptedTransport = usePlainHttpDeviceTransport()
        val pingHttp = discoveryPingPool.withClient { pingClient, capture ->
            val response = pingClient.post {
                url {
                    host = ip
                    path("/ping")
                    this.port = port
                    protocol = deviceApiProtocol(plainHttpTransport = encryptedTransport)
                }

                contentType(ContentType.Application.ProtoBuf)
                header(HttpHeaders.Connection, "close")
                header(DISCOVERY_PING_HEADER, "true")
                if (discoveryChallenge.isNotBlank()) {
                    header(ACCOUNT_DEVICE_CHALLENGE_HEADER, discoveryChallenge)
                }
                setFolderSpanRequestBody(
                    ProtoBuf.encodeToByteArray(SocketDevice.serializer(), requestDevice),
                    encryptedTransport
                )
            }
            CapturedDiscoveryPing(
                body = response.folderSpanBodyBytes(),
                handshakeFingerprint = capture.take(),
                headers = response.headers.names().associateWith { name -> response.headers[name] },
            )
        }

        val responseBody = pingHttp.body
        val socketDevice = responseBody.takeIf { item -> item.isNotEmpty() }?.let { item ->
            ProtoBuf.decodeFromByteArray(SocketDevice.serializer(), item)
        }?.takeIf { item -> item.id != requestDevice.id } ?: return null

        val handshakeTlsPin = requireHandshakeTlsPin(pingHttp.handshakeFingerprint) ?: return null
        socketDevice.tlsFingerprintSha256 = handshakeTlsPin

        socketDevice.let { device ->
            device.host = ip
            device.httpsPort = device.httpsPortOrFallback()
            presenceMonitor.markSeen(device.id)

            val deviceData = database.deviceQueries.queryById(device.id).executeAsOneOrNullAwait()
            if (deviceData == null) {
                database.deviceQueries.insert(
                    id = device.id,
                    name = device.name,
                    host = device.host,
                    port = device.httpsPort.toLong(),
                    type = device.type
                ).awaitDatabaseReady()
                SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
            } else {
                if ((deviceData.name != device.name && deviceData.hasRemarks == false) || deviceData.type != device.type) {
                    database.deviceQueries.updateNameAndTypeById(device.name, device.type, device.id)
                        .awaitDatabaseReady()
                    SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
                }
            }

            val savedPolicy = database.deviceConnectQueries
                .queryByIdAndCategory(device.id, DeviceCategory.CLIENT)
                .executeAsOneOrNullAwait()
            applyDiscoveredConnectType(device, savedPolicy?.connectionType)

            val nowEpochMillis = Clock.System.now().toEpochMilliseconds()
            val snapshot = accountDeviceTrustRegistry.state.value
            val proof = accountDeviceProofFromHeaders { name -> pingHttp.headers[name] }
            val proofVerification = if (discoveryChallenge.isBlank()) {
                AccountDeviceProofVerification.Missing
            } else {
                verifyAccountDeviceProof(
                    proof = proof,
                    snapshot = snapshot,
                    context = AccountDeviceProofContext(
                        purpose = ACCOUNT_DEVICE_DISCOVERY_PURPOSE,
                        signerDeviceKey = device.id,
                        targetDeviceKey = requestDevice.id,
                        targetPath = "/ping",
                        nonce = discoveryChallenge,
                        issuedAtEpochSeconds = proof?.issuedAtEpochSeconds ?: 0L,
                        payloadSha256 = responseBody.accountDeviceSha256(),
                    ),
                    nowEpochMillis = nowEpochMillis,
                    replayCache = accountDeviceNonceReplayCache,
                )
            }
            val accountDecision = resolveAccountDeviceLanDecision(
                featureEnabled = accountFeatureEnabled,
                snapshot = snapshot,
                nowEpochMillis = nowEpochMillis,
                deviceKey = device.id,
                proofVerification = proofVerification,
                permanentlyRejected = savedPolicy?.connectionType == DeviceConnectType.PERMANENTLY_BANNED,
                connectedOrConnecting = isConnectedOrConnecting(device.id),
            )

            val shouldAutoConnect = savedPolicy?.connectionType == DeviceConnectType.AUTO_CONNECT ||
                accountDecision == AccountDeviceLanDecision.AutoConnect
            if (shouldAutoConnect && !isConnectedOrConnecting(device.id) && beginAccountAutoConnect(device.id, nowEpochMillis)) {
                device.connectType = ConnectType.Loading
                try {
                    connect(
                        connectDevice = device,
                        accountDeviceAuthorization = accountDecision == AccountDeviceLanDecision.AutoConnect,
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LogKit.e(AppStrings.ui_account_device_connection_failed_arg0.format(arg0 = (device.id)), error)
                    device.connectType = Fail
                    recordAccountAutoConnectFailure(device.id, nowEpochMillis)
                } finally {
                    finishAccountAutoConnect(device.id)
                }
            }
            // 更新 UI 相关的可观察集合需要在主线程
            withContext(Dispatchers.Main) {
                upsertDiscoveredSocketDevice(
                    socketDevices = socketDevices,
                    device = device,
                )
            }
        }

        return socketDevice
    }

    fun connectInBackground(connectDevice: SocketDevice) {
        if (!SettingsUtils.ensureSoftwareConsent()) return
        mainScope.launch {
            try {
                connect(connectDevice)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                updateSocketDeviceConnectType(connectDevice, Fail)
                inject<FileState>().value.updateDesk(FileProtocol.Local, Local())
            }
        }
    }

    suspend fun confirmNewDeviceConnection(device: SocketDevice, autoConnect: Boolean) {
        database.deviceConnectQueries.upsert(
            id = device.id,
            connectionType = if (autoConnect) DeviceConnectType.AUTO_CONNECT else DeviceConnectType.WAITING,
            category = DeviceCategory.CLIENT,
            roleId = -1L,
        ).awaitDatabaseReady()
        updateSocketDeviceConnectType(device, ConnectType.Loading)
        connectInBackground(device)
    }

    suspend fun connect(
        connectDevice: SocketDevice,
        accountDeviceAuthorization: Boolean = false,
    ) {
        if (!SettingsUtils.ensureSoftwareConsent()) return
        LogKit.i(
            AppStrings.ui_device_connection_id_arg0_transport_arg1.format(arg0 = (connectDevice.id), arg1 = (connectDevice.transportType).toString()) +
                "host=${connectDevice.host}:${connectDevice.httpsPort} accountAuth=$accountDeviceAuthorization"
        )
        if (connectAdditionalTransport(connectDevice)) return
        LogKit.i(AppStrings.ui_device_connection_via_tls_session_id_arg0.format(arg0 = (connectDevice.id)))
        connectHttpDevice(
            connectDevice = connectDevice,
            accountDeviceAuthorization = accountDeviceAuthorization,
        )
    }

    override suspend fun isPermanentlyRejected(deviceKey: String): Boolean {
        val clientDecision = database.deviceConnectQueries
            .queryByIdAndCategory(deviceKey, DeviceCategory.CLIENT)
            .executeAsOneOrNullAwait()
        val serverDecision = database.deviceConnectQueries
            .queryByIdAndCategory(deviceKey, DeviceCategory.SERVER)
            .executeAsOneOrNullAwait()
        return clientDecision?.connectionType == DeviceConnectType.PERMANENTLY_BANNED ||
            serverDecision?.connectionType == DeviceConnectType.PERMANENTLY_BANNED
    }

    override suspend fun isConnectedOrConnecting(deviceKey: String): Boolean = withContext(Dispatchers.Main) {
        socketDevices.any { item ->
            item.id == deviceKey &&
                (item.connectType == ConnectType.Connect || item.connectType == ConnectType.Loading)
        }
    }

    private fun applyDiscoveredConnectType(device: SocketDevice, savedConnectionType: DeviceConnectType?) {
        device.connectType = when (savedConnectionType) {
            null -> ConnectType.New
            DeviceConnectType.PERMANENTLY_BANNED -> ConnectType.Rejected
            else -> ConnectType.UnConnect
        }
    }

    private suspend fun beginAccountAutoConnect(deviceKey: String, nowEpochMillis: Long): Boolean =
        accountAutoConnectMutex.withLock {
            if (deviceKey in accountAutoConnectInFlight) return@withLock false
            if ((accountAutoConnectRetryAfter[deviceKey] ?: Long.MIN_VALUE) > nowEpochMillis) return@withLock false
            accountAutoConnectInFlight += deviceKey
            true
        }

    private suspend fun finishAccountAutoConnect(deviceKey: String) {
        accountAutoConnectMutex.withLock { accountAutoConnectInFlight -= deviceKey }
    }

    private suspend fun recordAccountAutoConnectFailure(deviceKey: String, nowEpochMillis: Long) {
        accountAutoConnectMutex.withLock {
            accountAutoConnectRetryAfter[deviceKey] = nowEpochMillis + ACCOUNT_AUTO_CONNECT_RETRY_MILLIS
        }
    }

    suspend fun markAccountDeviceAutoAuthorized(deviceKey: String) {
        withContext(Dispatchers.Main) {
            accountAuthorizedDeviceIds.add(deviceKey)
        }
    }

    override suspend fun revokeTemporaryTrust(deviceKey: String, disconnect: Boolean) {
        remoteDeviceLastSeenMutex.withLock {
            remoteDeviceLastSeen.remove(deviceKey)
        }
        withContext(Dispatchers.Main) {
            if (!accountAuthorizedDeviceIds.remove(deviceKey)) return@withContext
            deviceCertificateState.removeDeviceToken(deviceKey)
            revokeConnectionApproval(deviceKey)
            remoteDeviceConnections.remove(deviceKey)
            if (disconnect) {
                socketDevices.filter { item -> item.id == deviceKey }.toList().forEach(::disconnectSocketDevice)
            }
        }
    }

    override suspend fun clearTemporaryTrust(disconnect: Boolean) {
        val deviceKeys = withContext(Dispatchers.Main) { accountAuthorizedDeviceIds.toList() }
        deviceKeys.forEach { deviceKey -> revokeTemporaryTrust(deviceKey, disconnect) }
        accountAutoConnectMutex.withLock {
            accountAutoConnectInFlight.clear()
            accountAutoConnectRetryAfter.clear()
        }
    }

    fun resolveConnectedDevice(
        deviceId: String,
        preferredDevice: Device? = null,
    ): Device? {
        if (preferredDevice != null && (deviceId.isBlank() || preferredDevice.id == deviceId)) {
            return preferredDevice
        }
        if (deviceId.isBlank()) return null

        devices.firstOrNull { item -> item.id == deviceId }?.let { return it }

        return socketDevices.firstNotNullOfOrNull { item ->
            if (item.id != deviceId) null else connectedDevice(item)
        }
    }

    internal open fun connectedDevice(device: SocketDevice): Device? {
        if (device.sessionClient == null && device.httpClient == null) return null
        return device.toDevice()
    }

    fun hasActiveDeviceConnection(deviceId: String): Boolean {
        return socketDevices.any { device -> device.id == deviceId && device.hasActiveConnection() }
    }

    open fun hasActiveShareConnection(deviceId: String): Boolean {
        if (deviceId in pendingShareConnectionIds.value) return true
        if (shareSessionManagers[deviceId]?.isActive == true) return true
        if (shares.any { share ->
                share.id == deviceId && (share.session?.isActive != false)
            }
        ) {
            return true
        }
        return false
    }

    private suspend fun connectHttpDevice(
        connectDevice: SocketDevice,
        allowChangedTrustedCertificate: Boolean = false,
        accountDeviceAuthorization: Boolean = false,
    ) {
        val connection = withContext(Dispatchers.Main) {
            if (!allowChangedTrustedCertificate && socketDevices.any {
                    it.id == connectDevice.id && it.transportType == DeviceTransportType.Session && it.sessionClient?.isActive == true
                }) return@withContext null
            sessionConnectionAttempts[connectDevice.id]?.takeIf { it.isActive } ?: mainScope.async(
                Dispatchers.Default, start = CoroutineStart.LAZY,
            ) {
                establishHttpDeviceConnection(connectDevice, allowChangedTrustedCertificate, accountDeviceAuthorization)
            }.also { attempt ->
                sessionConnectionAttempts[connectDevice.id] = attempt
                attempt.invokeOnCompletion {
                    mainScope.launch {
                        if (sessionConnectionAttempts[connectDevice.id] === attempt) sessionConnectionAttempts.remove(connectDevice.id)
                    }
                }
                attempt.start()
            }
        } ?: return
        connection.await()
    }

    private suspend fun establishHttpDeviceConnection(
        connectDevice: SocketDevice,
        allowChangedTrustedCertificate: Boolean,
        accountDeviceAuthorization: Boolean,
    ) {
        val fileState = inject<FileState>().value
        val sessionClientManager = DeviceSessionClientManager()
        withContext(Dispatchers.Main) { sessionConnectionManagers[connectDevice.id] = sessionClientManager }
        LogKit.i(AppStrings.ui_create_device_session_client_id_arg0.format(arg0 = (connectDevice.id)))
        sessionClientManager.onCancelConnect { reason ->
            val connectType = when (reason) {
                HttpRouteDisconnectReason.Unauthorized, HttpRouteDisconnectReason.ConnectionLost -> Fail
                HttpRouteDisconnectReason.Explicit -> ConnectType.UnConnect
            }
            clearHttpDeviceConnection(
                deviceId = connectDevice.id,
                expectedManager = sessionClientManager,
                fileState = fileState,
                connectType = connectType,
            )
        }

        try {
            val connected = sessionClientManager.connect(
                connectDevice = connectDevice,
                allowChangedTrustedCertificate = allowChangedTrustedCertificate,
                accountDeviceAuthorization = accountDeviceAuthorization,
            )
            if (!connected) {
                withContext(Dispatchers.Main) {
                    if (sessionConnectionManagers[connectDevice.id] === sessionClientManager) sessionConnectionManagers.remove(connectDevice.id)
                }
                sessionClientManager.stop()
                return
            }
            startSessionHeartbeat(connectDevice.id, sessionClientManager, fileState)
        } catch (error: Throwable) {
            if (error !is CancellationException) {
                LogKit.e(
                    AppStrings.ui_http_device_connection_failed_id_arg0_host_arg1_arg2.format(arg0 = connectDevice.id, arg1 = connectDevice.host, arg2 = (connectDevice.httpsPort).toString()) +
                        "message=${error.message}",
                    error
                )
                recordHttpDeviceConnectionFailure(connectDevice, error)
                clearHttpDeviceConnection(
                    deviceId = connectDevice.id,
                    expectedManager = sessionClientManager,
                    fileState = fileState,
                    connectType = Fail,
                )
            }
            withContext(NonCancellable) {
                sessionClientManager.stop()
                withContext(Dispatchers.Main) {
                    if (sessionConnectionManagers[connectDevice.id] === sessionClientManager) sessionConnectionManagers.remove(connectDevice.id)
                }
            }
            throw error
        }
    }

    private suspend fun recordHttpDeviceConnectionFailure(
        connectDevice: SocketDevice,
        error: Throwable,
    ) {
        withContext(Dispatchers.Main) {
            _httpDeviceConnectionFailure.value = HttpDeviceConnectionFailure(connectDevice, error)
        }
    }

    private suspend fun clearHttpDeviceConnection(
        deviceId: String,
        expectedManager: DeviceSessionClientManager,
        fileState: FileState,
        connectType: ConnectType,
        cancelHeartbeat: Boolean = true,
    ) {
        withContext(Dispatchers.Main) {
            if (sessionConnectionManagers[deviceId] !== expectedManager) return@withContext
            sessionConnectionManagers.remove(deviceId)
            val updatedDevices = socketDevices.map { item ->
                if (item.id == deviceId && item.transportType == DeviceTransportType.Session) {
                    item.withCopy(connectType = connectType, token = "", httpClient = null, sessionClient = null)
                } else {
                    item
                }
            }
            socketDevices.clear()
            socketDevices.addAll(updatedDevices)
            restoreDeviceAfterDisconnect(deviceId)
            syncCurrentDeskAfterHttpDisconnect(deviceId, fileState)
            // 取消并移除对应心跳任务
            if (cancelHeartbeat) {
                heartbeatJobs.remove(deviceId)?.cancel()
            }
        }
    }

    private fun restoreDeviceAfterDisconnect(deviceId: String) {
        devices.removeAll { it.id == deviceId }
        socketDevices.firstNotNullOfOrNull {
            if (it.id == deviceId && it.transportType != DeviceTransportType.Session) connectedDevice(it) else null
        }?.let(devices::add)
    }

    private fun syncCurrentDeskAfterHttpDisconnect(deviceId: String, fileState: FileState) {
        val currentDesk = fileState.deskType.value as? Device ?: return
        if (currentDesk.id != deviceId || currentDesk.transportType != DeviceTransportType.Session) return

        val replacement = devices.firstOrNull { item -> item.id == deviceId }
        if (replacement != null) {
            fileState.updateDesk(FileProtocol.Device, replacement)
        } else {
            fileState.updateDesk(FileProtocol.Local, Local())
        }
    }

    private suspend fun startSessionHeartbeat(
        deviceId: String,
        sessionClientManager: DeviceSessionClientManager,
        fileState: FileState,
    ) {
        withContext(Dispatchers.Main) {
            if (sessionConnectionManagers[deviceId] !== sessionClientManager) return@withContext
            heartbeatJobs[deviceId]?.cancel()
            LogKit.i(AppStrings.ui_device_session_heartbeat_start_id_arg0.format(arg0 = (deviceId)))
            val heartbeat = mainScope.launch(start = CoroutineStart.LAZY) {
                val heartbeatJob = currentCoroutineContext().job
                try {
                    sessionClientManager.deviceRouteClient.heartbeat()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LogKit.e(AppStrings.ui_http_device_heartbeat_failed_disconnected_id_arg0_message_arg1.format(arg0 = deviceId, arg1 = (error.message).toString()), error)
                    clearHttpDeviceConnection(
                        deviceId = deviceId,
                        expectedManager = sessionClientManager,
                        fileState = fileState,
                        connectType = Fail,
                        cancelHeartbeat = false,
                    )
                } finally {
                    if (heartbeatJobs[deviceId] === heartbeatJob) heartbeatJobs.remove(deviceId)
                }
            }
            heartbeatJobs[deviceId] = heartbeat
            heartbeat.start()
        }
    }

    val shares = sharedSnapshotState { mutableStateListOf<Share>() }

    // Map<设备id, Pair<设备链接类型, 结束倒计时>>
    val shareRequest = sharedSnapshotState { mutableStateMapOf<String, Pair<DeviceConnectType, Long>>() }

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
        shareRequestDevices.remove(deviceId)
        clearShareTimeout(deviceId)
        clearShareRequestNotification(deviceId)
    }

    // 允许远程设备连接快捷分享服务
    val allowDeviceShareConnection = sharedSnapshotState { mutableStateMapOf<String, DeviceShareConnectionGrant>() }

    private val shareRequestDevices = sharedSnapshotState { mutableStateMapOf<String, SocketDevice>() }

    // 共享连接结果 Map<设备Id, 共享连接结果>
    private val shareConnectionResults = sharedSnapshotState { mutableStateMapOf<String, DeviceShareConnectionResult>() }

    fun publishShareConnectionResult(
        deviceId: String,
        status: FileShareStatus,
        message: String = ""
    ) {
        shareConnectionResults[deviceId] = DeviceShareConnectionResult(status, message)
    }

    fun consumeShareConnectionResult(deviceId: String): DeviceShareConnectionResult? {
        return shareConnectionResults.remove(deviceId)
    }

    // 设备分享会话任务
    private val shareJobs = mutableMapOf<String, Job>()
    private val shareGrantExpiryJobs = mutableMapOf<String, Job>()
    private val shareSessionManagers = mutableMapOf<String, DeviceSessionClientManager>()
    private val shareSessionHeartbeatJobs = mutableMapOf<String, Job>()
    private val shareSessionLifecycleJobs = mutableMapOf<String, Job>()
    private val pendingShareConnectionIds = MutableStateFlow<Set<String>>(emptySet())

    private fun resolveDeviceName(deviceId: String, deviceName: String?): String {
        return deviceName
            ?: socketDevices.firstOrNull { item -> item.id == deviceId }?.name
            ?: deviceId
    }

    fun rememberShareRequestDevice(device: SocketDevice, connectNonce: String) {
        shareRequestDevices[device.id] = device.withCopy(shareConnectNonce = connectNonce)
    }

    fun resolveShareRequestDevice(deviceId: String): SocketDevice? {
        return shareRequestDevices[deviceId]
            ?: socketDevices.firstOrNull { item -> item.id == deviceId }
    }

    private fun allowDeviceShareConnection(device: SocketDevice, nonce: String) {
        if (device.id.isBlank() || nonce.isBlank()) return
        val allowedPaths = fileShareState.shareToDevices[device.id]
            ?.second
            .orEmpty()
            .map { file -> DeviceSharePathGrant(file.path, file.isDirectory, displayName = file.name) }
        if (allowedPaths.isEmpty()) return
        val grant = DeviceShareConnectionGrant(
            deviceId = device.id,
            tlsFingerprintSha256 = device.normalizedTlsFingerprint(),
            nonce = nonce,
            expiresAtMillis = Clock.System.now().toEpochMilliseconds() + CONNECT_TIMEOUT * 1000L,
            allowedPaths = allowedPaths,
        )
        allowDeviceShareConnection[device.id] = grant
        shareGrantExpiryJobs.remove(device.id)?.cancel()
        shareGrantExpiryJobs[device.id] = mainScope.launch {
            val remaining = (grant.expiresAtMillis - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0L)
            delay(remaining.milliseconds)
            if (allowDeviceShareConnection[device.id] == grant) {
                allowDeviceShareConnection.remove(device.id)
            }
            shareGrantExpiryJobs.remove(device.id)
        }
    }

    fun consumeAllowedDeviceShareConnection(device: SocketDevice, nonce: String): DeviceShareConnectionGrant? {
        val grant = allowDeviceShareConnection[device.id] ?: return null
        val now = Clock.System.now().toEpochMilliseconds()
        if (now > grant.expiresAtMillis) {
            allowDeviceShareConnection.remove(device.id)
            shareGrantExpiryJobs.remove(device.id)?.cancel()
            return null
        }
        if (!grant.matches(device, nonce, now)) {
            return null
        }
        allowDeviceShareConnection.remove(device.id)
        shareGrantExpiryJobs.remove(device.id)?.cancel()
        return grant
    }

    private fun postConnectionRequestNotification(
        deviceId: String,
        deviceName: String?,
        requestedAt: Long
    ): RequestNotificationPostResult {
        val resolvedName = resolveDeviceName(deviceId, deviceName)
        val bundle = RequestNotificationFactory.buildDeviceConnectNotification(
            deviceId = deviceId,
            deviceName = resolvedName,
            timestamp = requestedAt,
            config = notificationConfig
        )
        return RequestNotificationDispatcher.post(notificationState, bundle)
    }

    private fun clearConnectionRequestNotification(deviceId: String) {
        val requestId = RequestNotificationFactory.requestId(RequestNotificationKind.DeviceConnect, deviceId)
        RequestNotificationDispatcher.remove(notificationState, requestId)
    }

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

    private fun scheduleConnectionTimeout(deviceId: String, requestedAt: Long) {
        connectionTimeoutJobs.remove(deviceId)?.cancel()
        val deadline = requestedAt + CONNECT_TIMEOUT * 1000L
        connectionTimeoutJobs[deviceId] = mainScope.launch {
            while (connectionRequest[deviceId]?.first == DeviceConnectType.WAITING) {
                val remaining = deadline - Clock.System.now().toEpochMilliseconds()
                if (remaining <= 0) {
                    updateConnectionRequest(
                        deviceId = deviceId,
                        connectionType = DeviceConnectType.REJECTED,
                        requestedAt = Clock.System.now().toEpochMilliseconds(),
                    )
                    break
                }
                delay(1000.milliseconds)
            }
            clearConnectionTimeout(deviceId)
        }
    }

    private fun clearConnectionTimeout(deviceId: String) {
        connectionTimeoutJobs.remove(deviceId)?.cancel()
    }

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
                    publishShareConnectionResult(
                        deviceId = deviceId,
                        status = FileShareStatus.REJECTED,
                        message = AppStrings.ui_other_party_did_not_receive
                    )
                    clearShareRequestNotification(deviceId)
                    break
                }
                delay(1000.milliseconds)
            }
            clearShareTimeout(deviceId)
        }
    }

    private fun clearShareTimeout(deviceId: String) {
        shareTimeoutJobs.remove(deviceId)?.cancel()
    }

    fun share(device: SocketDevice) {
        // 若已存在任务则先取消，确保最新会话
        shareJobs.remove(device.id)?.cancel()
        fileShareState.sendFileMessage.remove(device.id)

        shareJobs[device.id] = mainScope.launch {
            var httpClient: HttpClient? = null
            var completedOnce = false
            var completedPollFailures = 0

            suspend fun keepCompletedSessionAfterPollFailure(message: String): Boolean {
                if (!completedOnce) return false
                completedPollFailures++
                fileShareState.sendFile[device.id] = FileShareStatus.COMPLETED
                LogKit.w(
                    "${AppStrings.ui_share_short_poll_failed}: " +
                        "deviceId=${device.id} consecutive=$completedPollFailures message=$message",
                )
                delay((completedPollFailures * 1_000L).coerceAtMost(30_000L).milliseconds)
                return true
            }

            try {
                val trustedDevice = DeviceIdentityTrust.shared.resolve(device)
                if (trustedDevice !== device) {
                    val index = socketDevices.indexOfFirst { it.matchesRecord(device) }
                    if (index >= 0 && socketDevices[index].discoveryStatus == DeviceDiscoveryStatus.Unverified) {
                        socketDevices[index] = trustedDevice.withCopy(connectType = socketDevices[index].connectType)
                    }
                }
                LogKit.i(AppStrings.ui_initiate_shared_short_polling_deviceid_arg0_host_arg1_arg2.format(arg0 = trustedDevice.id, arg1 = trustedDevice.host, arg2 = (trustedDevice.port).toString()))
                val shareConnectNonce = 32.randomString(includeSpecial = false)
                val selfDevice = getSocketDevice()
                val requestDevice = selfDevice.withCopy(
                    host = selectAdvertisedHttpHost(
                        currentHost = selfDevice.host,
                        targetHost = trustedDevice.host,
                        candidateHosts = getAllIPAddresses(SocketClientIPEnum.IPV4_UP),
                    )
                )
                val tlsFingerprint = trustedDevice.normalizedTlsFingerprint()
                val encryptedTransport = usePlainHttpDeviceTransport()
                val baseUrl = trustedDevice.deviceShareApprovalBaseUrl()
                httpClient = createPinnedNoProxyHttpClient(tlsFingerprint) {
                    expectSuccess = false
                    install(HttpTimeout)
                }

                // The first poll can establish a new TLS connection.
                var heartbeatTimeoutMillis = FIRST_SHARE_HEARTBEAT_TIMEOUT_MILLIS
                var recordedWaiting = false
                while (isActive) {
                    val response = try {
                        httpClient.post("$baseUrl/api/share/heartbeat") {
                            timeout {
                                requestTimeoutMillis = heartbeatTimeoutMillis
                                connectTimeoutMillis = heartbeatTimeoutMillis
                                socketTimeoutMillis = heartbeatTimeoutMillis
                            }
                            contentType(ContentType.Application.ProtoBuf)
                            applyFileShareAccessKey()
                            setFolderSpanRequestBody(
                                ProtoBufCodec.encode(
                                    ShareRequestPollRequest(
                                        device = requestDevice,
                                        checkOnly = completedOnce,
                                        connectNonce = shareConnectNonce
                                    )
                                ),
                                encryptedTransport
                            )
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (keepCompletedSessionAfterPollFailure(error.message.orEmpty())) continue
                        throw error
                    }
                    heartbeatTimeoutMillis = SHARE_HEARTBEAT_TIMEOUT_MILLIS

                    if (!response.status.isSuccess()) {
                        val error = readHttpResponseException(response)
                        LogKit.w(
                            "${AppStrings.ui_share_short_poll_failed}: " +
                                "HTTP ${response.status.value} ${error.message}"
                        )
                        if (keepCompletedSessionAfterPollFailure("HTTP ${response.status.value} ${error.message}")) continue
                        fileShareState.sendFile[trustedDevice.id] = FileShareStatus.ERROR
                        break
                    }

                    val pollResponse = try {
                        val bytes = response.folderSpanBodyBytes()
                        ProtoBufCodec.decode<ShareRequestPollResponse>(bytes)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (e: Exception) {
                        LogKit.e(AppStrings.ui_shared_short_poll_parsing_failed_arg0.format(arg0 = (e.message).toString()), e)
                        if (keepCompletedSessionAfterPollFailure(e.message.orEmpty())) continue
                        fileShareState.sendFile[trustedDevice.id] = FileShareStatus.ERROR
                        break
                    }
                    completedPollFailures = 0

                    val fileShareStatus = pollResponse.status
                    val responseMessage = pollResponse.message
                    LogKit.d(AppStrings.ui_shared_short_polling_status_status_arg0_deviceid_arg1.format(arg0 = (fileShareStatus).toString(), arg1 = trustedDevice.id))
                    if (completedOnce && fileShareStatus != FileShareStatus.COMPLETED) {
                        LogKit.i(AppStrings.ui_shared_connection_has_been_disconnected_clean_up_session_deviceid.format(arg0 = trustedDevice.id))
                        markShareDisconnected(trustedDevice.id)
                        return@launch
                    }
                    if (fileShareStatus == FileShareStatus.REJECTED) {
                        LogKit.i(AppStrings.ui_sharing_request_denied_clearing_session_deviceid_arg0.format(arg0 = trustedDevice.id))
                        markShareRejected(
                            deviceId = trustedDevice.id,
                            message = responseMessage.ifBlank { AppStrings.ui_other_party_did_not_receive }
                        )
                        return@launch
                    }
                    when (fileShareStatus) {
                        FileShareStatus.SENDING -> {}
                        FileShareStatus.ERROR -> {
                            if (responseMessage.isNotBlank()) {
                                fileShareState.sendFileMessage[trustedDevice.id] = responseMessage
                            }
                        }

                        FileShareStatus.COMPLETED -> {
                            if (!completedOnce) {
                                LogKit.i(AppStrings.ui_shared_short_polling_completed_other_party_allowed_connect_deviceid.format(arg0 = trustedDevice.id))
                                allowDeviceShareConnection(trustedDevice, shareConnectNonce)
                                completedOnce = true
                            }
                        }

                        FileShareStatus.WAITING -> {
                            LogKit.d(AppStrings.ui_shared_short_polling_waiting_confirmation_other_party_deviceid_arg0.format(arg0 = trustedDevice.id))
                            if (!recordedWaiting) {
                                recordedWaiting = true
                                withContext(Dispatchers.Default) {
                                    fileShareState.shareToDevices[trustedDevice.id]?.second?.forEach { fileSimpleInfo ->
                                        shareHistoryStore.add(
                                            ShareHistoryInput(
                                                fileName = fileSimpleInfo.name,
                                                filePath = fileSimpleInfo.path,
                                                fileSize = fileSimpleInfo.size,
                                                isDirectory = fileSimpleInfo.isDirectory,
                                                sourceDeviceId = "",
                                                sourceDeviceName = AppStrings.ui_me,
                                                sourceDeviceType = DeviceType.JS,
                                                targetDeviceId = trustedDevice.id,
                                                targetDeviceName = trustedDevice.name,
                                                targetDeviceType = trustedDevice.type,
                                                isOutgoing = true,
                                                status = fileShareStatus,
                                                errorMessage = "",
                                                savePath = "",
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    fileShareState.sendFile[trustedDevice.id] = fileShareStatus

                    if (!completedOnce &&
                        fileShareStatus != FileShareStatus.WAITING &&
                        fileShareStatus != FileShareStatus.SENDING
                    ) {
                        break
                    }
                    delay(if (completedOnce) 2000.milliseconds else 1000.milliseconds)
                }
            } catch (_: CancellationException) {
                // 取消分享会话：重置状态
                LogKit.d(AppStrings.ui_shared_short_polling_session_canceled_deviceid_arg0.format(arg0 = device.id))
            } catch (e: Exception) {
                LogKit.e(AppStrings.ui_shared_short_polling_session_exception_arg0.format(arg0 = (e.message).toString()), e)
                if (completedOnce) {
                    markShareDisconnected(device.id)
                } else {
                    fileShareState.sendFile[device.id] = FileShareStatus.ERROR
                }
            } finally {
                // 关闭本次会话的 HttpClient
                runCatching { httpClient?.close() }
                LogKit.d(AppStrings.ui_shared_short_polling_session_ended_closed_deviceid_arg0.format(arg0 = device.id))
            }
        }
    }

    fun cancelShare(deviceId: String) {
        // 取消共享轮询任务
        shareJobs.remove(deviceId)?.cancel()
        // 撤销允许连接标记，避免对方继续访问
        allowDeviceShareConnection.remove(deviceId)
        shareGrantExpiryJobs.remove(deviceId)?.cancel()
        deviceCertificateState.removeDeviceShareTokens(deviceId)
        disconnectShareTransport(deviceId)
        revokeConnectionApproval(deviceId)
        shareRequestDevices.remove(deviceId)
        // 清理状态与数据，恢复为未开始
        fileShareState.clearShareToDevice(deviceId)
    }

    fun markShareDisconnected(deviceId: String) {
        // 对端断开后发送端恢复为未分享，不保留 ERROR / 文件列表残留。
        cancelShare(deviceId)
    }

    fun markShareRejected(deviceId: String, message: String = AppStrings.ui_other_party_did_not_receive) {
        cancelShare(deviceId)
        val shareState = fileShareState
        shareState.sendFile[deviceId] = FileShareStatus.REJECTED
        if (message.isNotBlank()) {
            shareState.sendFileMessage[deviceId] = message
        }
    }

    fun connectShare(
        device: SocketDevice,
        action: DeviceShareRequestAction = DeviceShareRequestAction.View,
        savePath: String? = null
    ) {
        if (!SettingsUtils.ensureSoftwareConsent()) return
        mainScope.launch(Dispatchers.Default) {
            if (action == DeviceShareRequestAction.Reject || action == DeviceShareRequestAction.AutoReject) return@launch
            val shouldSave = action == DeviceShareRequestAction.Save || action == DeviceShareRequestAction.AutoSave
            val resolvedSavePath = if (shouldSave) resolveDeviceShareSavePath(device.id, savePath) else ""
            pendingShareConnectionIds.update { ids -> ids + device.id }
            try {
                runDeviceShareConnectionAttempt(
                    block = {
                        DeviceShareTransferCoordinator(
                            connectShare = ::connectShareGrantedSession,
                            loadSharedEntries = ::loadShareEntries,
                            copyEntriesToLocal = ::copyShareEntriesToLocal,
                            openShareDesk = ::openShareDesk,
                            disconnectShare = ::disconnectShareConnection,
                        ).execute(
                            device = device,
                            action = action,
                            savePath = resolvedSavePath,
                        )
                        if (shouldSave) {
                            postDeviceShareSaveNotification(
                                deviceName = device.name,
                                savePath = resolvedSavePath,
                                isAutoSave = action == DeviceShareRequestAction.AutoSave,
                                success = true,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { e ->
                        publishShareConnectionResult(device.id, FileShareStatus.ERROR, e.message.orEmpty())
                        disconnectPendingShareConnection(device.id)
                        if (shouldSave) {
                            postDeviceShareSaveNotification(
                                deviceName = device.name,
                                savePath = resolvedSavePath,
                                isAutoSave = action == DeviceShareRequestAction.AutoSave,
                                success = false,
                                errorMessage = e.message,
                            )
                        } else {
                            postDeviceShareViewFailureNotification(device.name, e.message)
                        }
                        LogKit.e(AppStrings.ui_connection_sharing_failed_arg0.format(arg0 = (e.message).toString()), e)
                    },
                    onCancelled = { disconnectPendingShareConnection(device.id) },
                )
            } finally {
                pendingShareConnectionIds.update { ids -> ids - device.id }
            }
        }
    }

    private suspend fun connectShareGrantedSession(device: SocketDevice): Share {
        val sessionDevice = device.withCopy(
            transportType = DeviceTransportType.Session,
            shareConnectNonce = device.shareConnectNonce,
        )
        var sessionFailure: Throwable? = null
        for (attempt in 0 until 12) {
            val manager = DeviceSessionClientManager(
                registerInDeviceState = false,
                enableMessaging = false,
            )
            try {
                if (manager.connect(sessionDevice)) {
                    shareSessionManagers.remove(device.id)?.disconnect(notifyCancel = false)
                    shareSessionManagers[device.id] = manager
                    startShareSessionHeartbeat(device.id, manager)
                    return device.toShare(
                        ReadOnlyShareSessionAdapter(
                            devicePathClient = manager.pathRouteClient,
                            deviceFileClient = manager.fileRouteClient,
                            active = { manager.isActive },
                            disconnectSession = {
                                closeLanShareSession(device.id, manager)
                            },
                        )
                    )
                }
                manager.disconnect(notifyCancel = false)
            } catch (error: CancellationException) {
                manager.disconnect(notifyCancel = false)
                throw error
            } catch (error: Throwable) {
                manager.disconnect(notifyCancel = false)
                sessionFailure = error
                break
            }
            if (attempt < 11) delay(250.milliseconds)
        }

        connectAlternateShare(device, sessionFailure)?.let { return it }
        throw sessionFailure ?: IllegalStateException(AppStrings.ui_not_connected)
    }

    internal suspend fun resolveDeviceShareSavePath(
        deviceId: String,
        preferredPath: String?,
        defaultDirectory: () -> String = PathUtils::getHomePath,
    ): String {
        val requested = preferredPath?.trim().orEmpty()
        if (requested.isNotEmpty()) return requested
        return database.deviceReceiveShareQueries.selectById(deviceId)
            .executeAsOneOrNullAwait()
            ?.path
            .orEmpty()
            .ifBlank(defaultDirectory)
    }

    private suspend fun loadShareEntries(share: Share): List<FileSimpleInfo> {
        return share.getRootList().getOrThrow()
    }

    private suspend fun copyShareEntriesToLocal(
        share: Share,
        entries: List<FileSimpleInfo>,
        savePath: String,
    ) {
        val destinationRoot = withContext(Dispatchers.Default) {
            FileUtils.getFile(FileAccessPermission.Allowed, savePath)
        }.getOrThrow()
        check(destinationRoot.isDirectory) { AppStrings.ui_save_path_unavailable }
        val sources = entries.map { entry ->
            entry.withCopy(protocol = FileProtocol.Share, protocolId = share.id)
        }
        // 保存与查看后粘贴走同一条整批入队链路；runtime 要从 shares 解析源，但不打开桌面。
        registerShareSession(share)
        val destinationChildren = withContext(Dispatchers.Default) {
            PathUtils.getFileAndFolder(FileAccessPermission.Allowed, destinationRoot.path)
        }.getOrDefault(emptyList())
        inject<FileState>().value.pasteCopyFilesWithReplace(
            destFileInfo = destinationRoot.withCopy(protocol = FileProtocol.Local, protocolId = ""),
            srcFiles = sources,
            listDestinationChildren = { Result.success(destinationChildren) },
            awaitCompletion = true,
        )
    }

    private fun registerShareSession(share: Share) {
        shares.filter { item -> item.id == share.id && item !== share }.forEach { existing ->
            existing.disconnect()
        }
        if (shares.none { item -> item === share }) {
            shares.removeAll { item -> item.id == share.id }
            shares.add(share)
        }
    }

    internal fun openShareDesk(share: Share, entries: List<FileSimpleInfo>) {
        check(entries.all { entry -> entry.protocol == FileProtocol.Share && entry.protocolId == share.id }) {
            AppStrings.ui_failed_to_retrieve
        }
        val fileState = inject<FileState>().value
        registerShareSession(share)
        fileState.updateDesk(
            protocol = FileProtocol.Share,
            type = share,
            pathOverride = "/",
        )
        shareSessionLifecycleJobs.remove(share.id)?.cancel()
        val lifecycle = mainScope.launch(start = CoroutineStart.LAZY) {
            val lifecycleJob = currentCoroutineContext().job
            while (share.session?.isActive == true) delay(500.milliseconds)
            if (shares.remove(share) && (fileState.deskType.value as? Share) === share) {
                fileState.updateDesk(FileProtocol.Local, Local())
            }
            if (shareSessionLifecycleJobs[share.id] === lifecycleJob) shareSessionLifecycleJobs.remove(share.id)
        }
        shareSessionLifecycleJobs[share.id] = lifecycle
        lifecycle.start()
    }

    private fun disconnectShareConnection(share: Share) {
        shareSessionLifecycleJobs.remove(share.id)?.cancel()
        share.disconnect()
        shares.remove(share)
        val fileState = inject<FileState>().value
        if ((fileState.deskType.value as? Share) === share) {
            fileState.updateDesk(FileProtocol.Local, Local())
        }
    }

    private fun disconnectPendingShareConnection(deviceId: String) {
        shares.filter { share -> share.id == deviceId }.toList().forEach(::disconnectShareConnection)
        shareSessionManagers.remove(deviceId)?.disconnect(notifyCancel = false)
        shareSessionHeartbeatJobs.remove(deviceId)?.cancel()
        disconnectShareTransport(deviceId)
    }

    private fun closeLanShareSession(
        deviceId: String,
        manager: DeviceSessionClientManager,
    ): Boolean {
        if (shareSessionManagers[deviceId] === manager) {
            shareSessionManagers.remove(deviceId)
            shareSessionHeartbeatJobs.remove(deviceId)?.cancel()
        }
        return manager.disconnect(notifyCancel = false)
    }

    private fun startShareSessionHeartbeat(
        deviceId: String,
        manager: DeviceSessionClientManager,
    ) {
        shareSessionHeartbeatJobs.remove(deviceId)?.cancel()
        val sessionHeartbeat = mainScope.launch(start = CoroutineStart.LAZY) {
            val heartbeatJob = currentCoroutineContext().job
            try {
                coroutineScope {
                    val heartbeat = launch { manager.deviceRouteClient.heartbeat() }
                    try {
                        while (manager.isActive && heartbeat.isActive) delay(100.milliseconds)
                    } finally {
                        heartbeat.cancelAndJoin()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LogKit.w(
                    AppStrings.ui_device_session_heartbeat_failed_consecutive_arg0_message_arg1
                        .format(arg0 = "share", arg1 = (error.message).toString()),
                    error,
                )
            } finally {
                if (shareSessionManagers[deviceId] === manager) {
                    shareSessionManagers.remove(deviceId)
                    shares.filter { share -> share.id == deviceId && share.session?.isActive != true }
                        .toList()
                        .forEach(::disconnectShareConnection)
                }
                if (shareSessionHeartbeatJobs[deviceId] === heartbeatJob) shareSessionHeartbeatJobs.remove(deviceId)
            }
        }
        shareSessionHeartbeatJobs[deviceId] = sessionHeartbeat
        sessionHeartbeat.start()
    }

    private fun postDeviceShareSaveNotification(
        deviceName: String,
        savePath: String,
        isAutoSave: Boolean,
        success: Boolean,
        errorMessage: String?,
    ) {
        val titleKey = if (success) {
            if (isAutoSave) LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_AUTO_SAVE_SUCCESS_TITLE
            else LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_SUCCESS_TITLE
        } else {
            if (isAutoSave) LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_AUTO_SAVE_FAILURE_TITLE
            else LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_FAILURE_TITLE
        }
        val args = mapOf("deviceName" to deviceName, "savePath" to savePath)
        val message = if (success) {
            LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_SUCCESS_BODY, args)
        } else {
            errorMessage?.takeIf(String::isNotBlank)?.let { reason ->
                LocalizedMessage(
                    LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_FAILURE_BODY_WITH_DETAIL,
                    args + ("reason" to reason),
                )
            } ?: LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_SAVE_FAILURE_BODY, args)
        }
        RequestNotificationDispatcher.post(
            notificationState,
            RequestNotificationFactory.buildLocalizedCustomNotification(
                kind = if (isAutoSave) "device_share_auto_save" else "device_share_save",
                localizedTitle = LocalizedMessage(titleKey),
                localizedMessage = message,
                type = if (success) NotificationType.Success else NotificationType.Error,
                localizedCategory = LocalizedMessage(LocalizedMessageKeys.CATEGORY_SHARE),
                config = NotificationFactoryConfig(showInBanner = true, sendSystemNotification = false),
            ),
        )
    }

    private fun postDeviceShareViewFailureNotification(deviceName: String, errorMessage: String?) {
        val args = mapOf("deviceName" to deviceName)
        val message = errorMessage?.takeIf(String::isNotBlank)?.let { reason ->
            LocalizedMessage(
                LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_BODY_WITH_DETAIL,
                args + ("reason" to reason),
            )
        } ?: LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_BODY, args)
        RequestNotificationDispatcher.post(
            notificationState,
            RequestNotificationFactory.buildLocalizedCustomNotification(
                kind = "device_share_view",
                localizedTitle = LocalizedMessage(LocalizedMessageKeys.NOTIFICATION_DEVICE_SHARE_VIEW_FAILURE_TITLE),
                localizedMessage = message,
                type = NotificationType.Error,
                localizedCategory = LocalizedMessage(LocalizedMessageKeys.CATEGORY_SHARE),
                config = notificationConfig,
            ),
        )
    }
}

data class DeviceShareConnectionGrant(
    val deviceId: String,
    val tlsFingerprintSha256: String,
    val nonce: String,
    val expiresAtMillis: Long,
    val allowedPaths: List<DeviceSharePathGrant> = emptyList(),
) {
    val pathScope: DeviceSharePathScope = DeviceSharePathScope(allowedPaths)

    fun matches(device: SocketDevice, requestNonce: String, nowMillis: Long): Boolean {
        if (device.id != deviceId || nowMillis > expiresAtMillis) return false
        val expectedFingerprint = normalizeTlsFingerprintSha256(tlsFingerprintSha256)
        val actualFingerprint = device.normalizedTlsFingerprint()
        return !(expectedFingerprint.isBlank() || actualFingerprint.isBlank() || expectedFingerprint != actualFingerprint) && nonce.constantTimeEquals(requestNonce)
    }
}

data class DeviceShareConnectionResult(
    val status: FileShareStatus,
    val message: String,
)

private fun String.constantTimeEquals(other: String): Boolean {
    val expected = encodeToByteArray()
    val actual = other.encodeToByteArray()
    var diff = expected.size xor actual.size
    val maxSize = maxOf(expected.size, actual.size)
    for (index in 0 until maxSize) {
        val expectedByte = expected.getOrNull(index)?.toInt() ?: 0
        val actualByte = actual.getOrNull(index)?.toInt() ?: 0
        diff = diff or (expectedByte xor actualByte)
    }
    return diff == 0
}
