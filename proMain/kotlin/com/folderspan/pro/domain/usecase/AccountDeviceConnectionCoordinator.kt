package com.folderspan.pro.domain.usecase

import com.folderspan.getSocketDevice
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.network.AccountDeviceDeclarationPayload
import com.folderspan.pro.core.network.AccountDeviceHttpsEndpointPayload
import com.folderspan.pro.core.network.AccountDeviceServerMessage
import com.folderspan.service.account.AccountDeviceAutomation
import com.folderspan.service.account.AccountDeviceConnectionPhase
import com.folderspan.service.account.AccountDeviceConnectionStatus
import com.folderspan.service.account.AccountDeviceConnectionStatusStore
import com.folderspan.service.account.AccountDevicePresence
import com.folderspan.service.account.AccountDevicePresenceRegistry
import com.folderspan.service.account.AccountDevicePresenceUpdateResult
import com.folderspan.service.account.NoOpAccountDeviceAutomation
import com.folderspan.service.account.selectAccountDeviceAutoConnectCandidates
import com.folderspan.service.http.tls.currentDeviceTlsFingerprint
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.LogKit
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

enum class AccountDeviceChannelFailureKind {
    Transient,
    LoginRequired,
    DeviceRevoked,
    ProtocolUnsupported,
}

class AccountDeviceChannelFailure(
    val kind: AccountDeviceChannelFailureKind,
    val safeMessage: String,
    cause: Throwable? = null,
) : IllegalStateException(safeMessage, cause)

interface AccountDeviceChannelListener {
    suspend fun onConnecting()

    /** 返回 true 时请求一份新的在线设备快照。 */
    suspend fun onMessage(message: AccountDeviceServerMessage): Boolean
}

interface AccountDeviceChannel {
    suspend fun run(
        token: String,
        declaration: AccountDeviceDeclarationPayload,
        listener: AccountDeviceChannelListener,
    )
}

class AccountDeviceConnectionCoordinator(
    private val settingsState: SettingsState,
    private val registry: AccountDevicePresenceRegistry,
    private val statusStore: AccountDeviceConnectionStatusStore,
    private val channel: AccountDeviceChannel,
    private val automation: AccountDeviceAutomation = NoOpAccountDeviceAutomation,
    private val sessionFlow: StateFlow<AuthSession?> = SessionManager.session,
    private val declarationProvider: () -> AccountDeviceDeclarationPayload = ::currentAccountDeviceDeclaration,
    private val localDeviceKeyProvider: () -> String = { getSocketDevice().id },
    private val nowEpochSeconds: () -> Long = { Clock.System.now().epochSeconds },
    private val delayMillis: suspend (Long) -> Unit = { value -> delay(value) },
    private val jitterMillis: () -> Long = { Random.nextLong(0L, 501L) },
) {
    private var lifecycleJob: Job? = null
    private var sessionCounter = 0L

    fun start(scope: CoroutineScope) {
        if (lifecycleJob?.isActive == true) return
        lifecycleJob = scope.launch {
            combine(
                settingsState.fileShareAccountDeviceAutoConnectEnabled,
                sessionFlow,
            ) { enabled, session -> Eligibility(enabled, session) }
                .distinctUntilChanged()
                .collectLatest { eligibility ->
                    when {
                        !eligibility.enabled -> {
                            registry.clear()
                            automation.clearTemporaryTrust(disconnect = true)
                            statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.Disabled))
                        }

                        eligibility.session.activeTokenOrNull(nowEpochSeconds()) == null -> {
                            registry.clear()
                            automation.clearTemporaryTrust(disconnect = true)
                            statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.WaitingForLogin))
                        }

                        else -> runEligibleSession(eligibility.session!!)
                    }
                }
        }
    }

    suspend fun stop() {
        lifecycleJob?.cancel()
        lifecycleJob?.join()
        lifecycleJob = null
        registry.clear()
        automation.clearTemporaryTrust(disconnect = true)
        statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.Disabled))
    }

    fun cancel() {
        lifecycleJob?.cancel()
        lifecycleJob = null
        registry.clear()
        statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.Disabled))
    }

    private suspend fun runEligibleSession(session: AuthSession) = coroutineScope {
        val token = session.activeTokenOrNull(nowEpochSeconds()) ?: return@coroutineScope
        val declaration = declarationProvider()
        val localDeviceKey = localDeviceKeyProvider().trim()
        require(localDeviceKey.isNotBlank()) { "本机设备尚未完成注册" }
        val sessionGeneration = "account-device-${++sessionCounter}"
        val autoConnectJobs = mutableMapOf<String, Job>()
        val connectSemaphore = Semaphore(2)
        var retryAttempt = 0

        suspend fun cancelAutomaticWork(deviceKey: String, disconnect: Boolean) {
            autoConnectJobs.remove(deviceKey)?.cancel()
            automation.revokeTemporaryTrust(deviceKey, disconnect)
        }

        fun scheduleAutoConnect(device: AccountDevicePresence) {
            if (localDeviceKey >= device.deviceKey) return
            if (autoConnectJobs[device.deviceKey]?.isActive == true) return
            autoConnectJobs[device.deviceKey] = launch {
                try {
                    for (attempt in 0..AUTO_CONNECT_RETRY_DELAYS_MS.size) {
                        val current = registry.state.value
                        val currentDevice = current.devices[device.deviceKey]
                        if (!current.authoritative || currentDevice == null) return@launch
                        if (automation.isPermanentlyRejected(device.deviceKey)) return@launch
                        if (automation.isConnectedOrConnecting(device.deviceKey)) return@launch
                        val result = connectSemaphore.withPermit { automation.connect(currentDevice) }
                        if (result.isSuccess) return@launch
                        if (attempt < AUTO_CONNECT_RETRY_DELAYS_MS.size) {
                            delayMillis(AUTO_CONNECT_RETRY_DELAYS_MS[attempt] + jitterMillis())
                        }
                    }
                } finally {
                    autoConnectJobs.remove(device.deviceKey)
                }
            }
        }

        fun scheduleAllCandidates() {
            val current = registry.state.value
            selectAccountDeviceAutoConnectCandidates(
                snapshot = current,
                featureEnabled = true,
                localDeviceKey = localDeviceKey,
            ).forEach(::scheduleAutoConnect)
        }

        val listener = object : AccountDeviceChannelListener {
            override suspend fun onConnecting() {
                statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.Connecting))
            }

            override suspend fun onMessage(message: AccountDeviceServerMessage): Boolean {
                val revision = message.envelope.revision
                return when (message) {
                    is AccountDeviceServerMessage.Ready -> {
                        val readyRevision = revision
                            ?: throw protocolFailure("session.ready 缺少 revision")
                        registry.replaceSnapshot(
                            sessionGeneration,
                            readyRevision,
                            message.payload.devices.map { item -> item.toPresence() },
                        )
                        statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.Active))
                        retryAttempt = 0
                        scheduleAllCandidates()
                        false
                    }

                    is AccountDeviceServerMessage.Snapshot -> {
                        val snapshotRevision = revision
                            ?: throw protocolFailure("presence.snapshot 缺少 revision")
                        registry.replaceSnapshot(
                            sessionGeneration,
                            snapshotRevision,
                            message.payload.devices.map { item -> item.toPresence() },
                        )
                        scheduleAllCandidates()
                        false
                    }

                    is AccountDeviceServerMessage.Online -> applyChangedDevice(
                        sessionGeneration,
                        revision,
                        message.payload.device.toPresence(),
                        ::scheduleAutoConnect,
                    )

                    is AccountDeviceServerMessage.Updated -> applyChangedDevice(
                        sessionGeneration,
                        revision,
                        message.payload.device.toPresence(),
                        ::scheduleAutoConnect,
                    )

                    is AccountDeviceServerMessage.Offline -> {
                        val result = registry.remove(
                            sessionGeneration,
                            revision ?: throw protocolFailure("device.offline 缺少 revision"),
                            message.payload.deviceKey,
                        )
                        if (result == AccountDevicePresenceUpdateResult.Applied) {
                            cancelAutomaticWork(message.payload.deviceKey, disconnect = true)
                        }
                        result == AccountDevicePresenceUpdateResult.RevisionGap
                    }

                    is AccountDeviceServerMessage.Revoked -> {
                        if (message.payload.deviceKey == localDeviceKey) {
                            throw AccountDeviceChannelFailure(
                                AccountDeviceChannelFailureKind.DeviceRevoked,
                                "当前设备已从账号中移除",
                            )
                        }
                        val result = registry.remove(
                            sessionGeneration,
                            revision ?: throw protocolFailure("device.revoked 缺少 revision"),
                            message.payload.deviceKey,
                        )
                        if (result == AccountDevicePresenceUpdateResult.Applied) {
                            cancelAutomaticWork(message.payload.deviceKey, disconnect = true)
                        }
                        result == AccountDevicePresenceUpdateResult.RevisionGap
                    }

                    is AccountDeviceServerMessage.Error -> {
                        throw message.payload.toChannelFailure()
                    }

                    is AccountDeviceServerMessage.Unknown -> false
                }
            }
        }

        try {
            while (isActive) {
                registry.beginSession(sessionGeneration, localDeviceKey)
                statusStore.update(
                    AccountDeviceConnectionStatus(
                        phase = AccountDeviceConnectionPhase.RequestingTicket,
                        retryAttempt = retryAttempt,
                    )
                )
                try {
                    channel.run(token, declaration, listener)
                    throw AccountDeviceChannelFailure(
                        AccountDeviceChannelFailureKind.Transient,
                        "账号设备在线连接已断开",
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: AccountDeviceChannelFailure) {
                    registry.clear(sessionGeneration)
                    autoConnectJobs.values.forEach(Job::cancel)
                    autoConnectJobs.clear()
                    automation.clearTemporaryTrust(disconnect = true)
                    when (error.kind) {
                        AccountDeviceChannelFailureKind.LoginRequired -> {
                            statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.LoginRequired))
                            return@coroutineScope
                        }

                        AccountDeviceChannelFailureKind.DeviceRevoked -> {
                            statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.DeviceRevoked))
                            return@coroutineScope
                        }

                        AccountDeviceChannelFailureKind.ProtocolUnsupported -> {
                            statusStore.update(AccountDeviceConnectionStatus(AccountDeviceConnectionPhase.ProtocolUnsupported))
                            return@coroutineScope
                        }

                        AccountDeviceChannelFailureKind.Transient -> {
                            val delayBase = CONNECTION_RETRY_DELAYS_MS[min(retryAttempt, CONNECTION_RETRY_DELAYS_MS.lastIndex)]
                            retryAttempt++
                            statusStore.update(
                                AccountDeviceConnectionStatus(
                                    phase = AccountDeviceConnectionPhase.Backoff,
                                    retryAttempt = retryAttempt,
                                )
                            )
                            LogKit.w("账号设备在线连接暂时不可用，将稍后重试")
                            delayMillis(delayBase + jitterMillis())
                        }
                    }
                } catch (error: Throwable) {
                    registry.clear(sessionGeneration)
                    autoConnectJobs.values.forEach(Job::cancel)
                    autoConnectJobs.clear()
                    automation.clearTemporaryTrust(disconnect = true)
                    val delayBase = CONNECTION_RETRY_DELAYS_MS[min(retryAttempt, CONNECTION_RETRY_DELAYS_MS.lastIndex)]
                    retryAttempt++
                    statusStore.update(
                        AccountDeviceConnectionStatus(
                            phase = AccountDeviceConnectionPhase.Backoff,
                            retryAttempt = retryAttempt,
                        )
                    )
                    LogKit.w("账号设备在线连接暂时不可用，将稍后重试", error)
                    delayMillis(delayBase + jitterMillis())
                }
            }
        } finally {
            autoConnectJobs.values.forEach(Job::cancel)
            autoConnectJobs.clear()
            registry.clear(sessionGeneration)
            withContext(NonCancellable) {
                automation.clearTemporaryTrust(disconnect = true)
            }
        }
    }

    private fun applyChangedDevice(
        sessionGeneration: String,
        revision: Long?,
        device: AccountDevicePresence,
        scheduleAutoConnect: (AccountDevicePresence) -> Unit,
    ): Boolean {
        val result = registry.upsert(
            sessionGeneration,
            revision ?: throw protocolFailure("设备在线事件缺少 revision"),
            device,
        )
        if (result == AccountDevicePresenceUpdateResult.Applied) scheduleAutoConnect(device)
        return result == AccountDevicePresenceUpdateResult.RevisionGap
    }

    private data class Eligibility(val enabled: Boolean, val session: AuthSession?)
}

private fun currentAccountDeviceDeclaration(): AccountDeviceDeclarationPayload {
    val device = getSocketDevice()
    val fingerprint = currentDeviceTlsFingerprint()
    val endpoint = if (
        device.host.isNotBlank() && device.httpsPort in 1..65535 && fingerprint.isNotBlank()
    ) {
        AccountDeviceHttpsEndpointPayload(
            host = device.host,
            port = device.httpsPort,
            tlsFingerprintSha256 = fingerprint.filterNot { item -> item == ':' || item.isWhitespace() }.lowercase(),
        )
    } else {
        null
    }
    return AccountDeviceDeclarationPayload(
        name = device.name.ifBlank { "FolderSpan" },
        type = device.type.name,
        pathSeparator = device.pathSeparator.ifBlank { "/" },
        appVersion = "1",
        capabilities = buildList {
            if (endpoint != null) add("https")
            add("webrtc")
        },
        httpsEndpoint = endpoint,
    )
}

private fun AuthSession?.activeTokenOrNull(nowEpochSeconds: Long): String? {
    val session = this ?: return null
    if (session.accessToken.isBlank()) return null
    if (session.expiresAtEpochSeconds?.let { value -> value <= nowEpochSeconds } == true) return null
    return session.accessToken
}

private fun protocolFailure(message: String) = AccountDeviceChannelFailure(
    kind = AccountDeviceChannelFailureKind.ProtocolUnsupported,
    safeMessage = message,
)

private fun com.folderspan.pro.core.network.AccountDeviceErrorPayload.toChannelFailure(): AccountDeviceChannelFailure {
    val kind = when (code) {
        "AUTH_REQUIRED", "SESSION_EXPIRED" -> AccountDeviceChannelFailureKind.LoginRequired
        "DEVICE_REVOKED", "INVALID_DEVICE" -> AccountDeviceChannelFailureKind.DeviceRevoked
        "UNSUPPORTED_VERSION", "PROTOCOL_ERROR" -> AccountDeviceChannelFailureKind.ProtocolUnsupported
        else -> AccountDeviceChannelFailureKind.Transient
    }
    return AccountDeviceChannelFailure(
        kind = if (retryable) AccountDeviceChannelFailureKind.Transient else kind,
        safeMessage = "账号设备在线服务返回错误：$code",
    )
}

private val CONNECTION_RETRY_DELAYS_MS = longArrayOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L)
private val AUTO_CONNECT_RETRY_DELAYS_MS = longArrayOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L)
