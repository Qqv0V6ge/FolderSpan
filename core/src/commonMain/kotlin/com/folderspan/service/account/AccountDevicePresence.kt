package com.folderspan.service.account

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AccountDeviceHttpsEndpoint(
    val host: String,
    val port: Int,
    val tlsFingerprintSha256: String,
) {
    fun normalized(): AccountDeviceHttpsEndpoint = copy(
        host = host.trim(),
        tlsFingerprintSha256 = tlsFingerprintSha256.normalizedFingerprint(),
    )

    fun isValid(): Boolean =
        host.isNotBlank() && port in 1..65535 && tlsFingerprintSha256.normalizedFingerprint().length == 64
}

data class AccountDevicePresence(
    val deviceKey: String,
    val name: String,
    val type: String,
    val pathSeparator: String,
    val appVersion: String,
    val capabilities: Set<String>,
    val httpsEndpoint: AccountDeviceHttpsEndpoint? = null,
    val sessionId: String,
    val onlineAt: Long,
    val lastSeenAt: Long,
) {
    fun normalized(): AccountDevicePresence = copy(
        deviceKey = deviceKey.trim(),
        name = name.trim(),
        type = type.trim(),
        pathSeparator = pathSeparator.ifBlank { "/" },
        appVersion = appVersion.trim(),
        capabilities = capabilities.mapTo(linkedSetOf()) { item -> item.trim().lowercase() },
        httpsEndpoint = httpsEndpoint?.normalized(),
        sessionId = sessionId.trim(),
    )
}

data class AccountDevicePresenceSnapshot(
    val sessionGeneration: String? = null,
    val localDeviceKey: String? = null,
    val authoritative: Boolean = false,
    val revision: Long? = null,
    val devices: Map<String, AccountDevicePresence> = emptyMap(),
)

enum class AccountDevicePresenceUpdateResult {
    Applied,
    Stale,
    RevisionGap,
    WrongSession,
    NotAuthoritative,
}

interface AccountDevicePresenceRegistry {
    val state: StateFlow<AccountDevicePresenceSnapshot>

    fun beginSession(sessionGeneration: String, localDeviceKey: String)

    fun replaceSnapshot(
        sessionGeneration: String,
        revision: Long,
        devices: List<AccountDevicePresence>,
    ): AccountDevicePresenceUpdateResult

    fun upsert(
        sessionGeneration: String,
        revision: Long,
        device: AccountDevicePresence,
    ): AccountDevicePresenceUpdateResult

    fun remove(
        sessionGeneration: String,
        revision: Long,
        deviceKey: String,
    ): AccountDevicePresenceUpdateResult

    fun markNotAuthoritative(sessionGeneration: String)

    fun clear(sessionGeneration: String? = null)
}

class InMemoryAccountDevicePresenceRegistry : AccountDevicePresenceRegistry {
    private val mutableState = MutableStateFlow(AccountDevicePresenceSnapshot())
    override val state: StateFlow<AccountDevicePresenceSnapshot> = mutableState.asStateFlow()

    override fun beginSession(sessionGeneration: String, localDeviceKey: String) {
        mutableState.value = AccountDevicePresenceSnapshot(
            sessionGeneration = sessionGeneration,
            localDeviceKey = localDeviceKey.trim(),
        )
    }

    override fun replaceSnapshot(
        sessionGeneration: String,
        revision: Long,
        devices: List<AccountDevicePresence>,
    ): AccountDevicePresenceUpdateResult {
        var result = AccountDevicePresenceUpdateResult.WrongSession
        mutableState.update { current ->
            if (current.sessionGeneration != sessionGeneration) return@update current
            if (revision < (current.revision ?: Long.MIN_VALUE)) {
                result = AccountDevicePresenceUpdateResult.Stale
                return@update current
            }
            val localDeviceKey = current.localDeviceKey
            val normalized = devices
                .asSequence()
                .map(AccountDevicePresence::normalized)
                .filter { item -> item.deviceKey.isNotBlank() && item.deviceKey != localDeviceKey }
                .associateBy(AccountDevicePresence::deviceKey)
            result = AccountDevicePresenceUpdateResult.Applied
            current.copy(
                authoritative = true,
                revision = revision,
                devices = normalized,
            )
        }
        return result
    }

    override fun upsert(
        sessionGeneration: String,
        revision: Long,
        device: AccountDevicePresence,
    ): AccountDevicePresenceUpdateResult = applyIncremental(sessionGeneration, revision) { current ->
        val normalized = device.normalized()
        if (normalized.deviceKey.isBlank() || normalized.deviceKey == current.localDeviceKey) {
            current.devices
        } else {
            current.devices + (normalized.deviceKey to normalized)
        }
    }

    override fun remove(
        sessionGeneration: String,
        revision: Long,
        deviceKey: String,
    ): AccountDevicePresenceUpdateResult = applyIncremental(sessionGeneration, revision) { current ->
        current.devices - deviceKey.trim()
    }

    override fun markNotAuthoritative(sessionGeneration: String) {
        mutableState.update { current ->
            if (current.sessionGeneration == sessionGeneration) current.copy(authoritative = false) else current
        }
    }

    override fun clear(sessionGeneration: String?) {
        mutableState.update { current ->
            if (sessionGeneration == null || current.sessionGeneration == sessionGeneration) {
                AccountDevicePresenceSnapshot()
            } else {
                current
            }
        }
    }

    private fun applyIncremental(
        sessionGeneration: String,
        revision: Long,
        mutate: (AccountDevicePresenceSnapshot) -> Map<String, AccountDevicePresence>,
    ): AccountDevicePresenceUpdateResult {
        var result = AccountDevicePresenceUpdateResult.WrongSession
        mutableState.update { current ->
            if (current.sessionGeneration != sessionGeneration) return@update current
            if (!current.authoritative || current.revision == null) {
                result = AccountDevicePresenceUpdateResult.NotAuthoritative
                return@update current
            }
            if (revision <= current.revision) {
                result = AccountDevicePresenceUpdateResult.Stale
                return@update current
            }
            if (revision != current.revision + 1L) {
                result = AccountDevicePresenceUpdateResult.RevisionGap
                return@update current.copy(authoritative = false)
            }
            result = AccountDevicePresenceUpdateResult.Applied
            current.copy(
                revision = revision,
                devices = mutate(current),
            )
        }
        return result
    }
}

enum class AccountDeviceConnectionPhase {
    Disabled,
    WaitingForLogin,
    RequestingTicket,
    Connecting,
    Active,
    Backoff,
    LoginRequired,
    DeviceRevoked,
    ProtocolUnsupported,
}

data class AccountDeviceConnectionStatus(
    val phase: AccountDeviceConnectionPhase = AccountDeviceConnectionPhase.Disabled,
    val retryAttempt: Int = 0,
)

class AccountDeviceConnectionStatusStore {
    private val mutableState = MutableStateFlow(AccountDeviceConnectionStatus())
    val state: StateFlow<AccountDeviceConnectionStatus> = mutableState.asStateFlow()

    fun update(status: AccountDeviceConnectionStatus) {
        mutableState.value = status
    }
}

interface AccountDeviceAutomation {
    suspend fun isPermanentlyRejected(deviceKey: String): Boolean

    suspend fun isConnectedOrConnecting(deviceKey: String): Boolean

    suspend fun connect(device: AccountDevicePresence): Result<Unit>

    suspend fun revokeTemporaryTrust(deviceKey: String, disconnect: Boolean)

    suspend fun clearTemporaryTrust(disconnect: Boolean)
}

object NoOpAccountDeviceAutomation : AccountDeviceAutomation {
    override suspend fun isPermanentlyRejected(deviceKey: String): Boolean = false

    override suspend fun isConnectedOrConnecting(deviceKey: String): Boolean = false

    override suspend fun connect(device: AccountDevicePresence): Result<Unit> = Result.success(Unit)

    override suspend fun revokeTemporaryTrust(deviceKey: String, disconnect: Boolean) = Unit

    override suspend fun clearTemporaryTrust(disconnect: Boolean) = Unit
}

enum class AccountDeviceTransport {
    Https,
    OfficialWebRtc,
}

enum class AccountDeviceAuthorizationDecision {
    AutoApprove,
    DeferToExistingFlow,
    Reject,
}

data class AccountDeviceAuthorizationInput(
    val featureEnabled: Boolean,
    val sessionValid: Boolean,
    val requestDeviceKey: String,
    val transport: AccountDeviceTransport,
    val tlsFingerprintSha256: String? = null,
    val officialWebRtcIdentityVerified: Boolean = false,
    val permanentlyRejected: Boolean = false,
)

fun resolveAccountDeviceAuthorization(
    input: AccountDeviceAuthorizationInput,
    snapshot: AccountDevicePresenceSnapshot,
): AccountDeviceAuthorizationDecision {
    if (input.permanentlyRejected) return AccountDeviceAuthorizationDecision.Reject
    if (!input.featureEnabled || !input.sessionValid || !snapshot.authoritative) {
        return AccountDeviceAuthorizationDecision.DeferToExistingFlow
    }
    val device = snapshot.devices[input.requestDeviceKey.trim()]
        ?: return AccountDeviceAuthorizationDecision.DeferToExistingFlow
    return when (input.transport) {
        AccountDeviceTransport.Https -> {
            val expected = device.httpsEndpoint?.tlsFingerprintSha256?.normalizedFingerprint()
            val actual = input.tlsFingerprintSha256.normalizedFingerprint()
            if (expected.isNullOrBlank() || actual.isBlank() || expected != actual) {
                AccountDeviceAuthorizationDecision.Reject
            } else {
                AccountDeviceAuthorizationDecision.AutoApprove
            }
        }

        AccountDeviceTransport.OfficialWebRtc -> {
            if (input.officialWebRtcIdentityVerified) {
                AccountDeviceAuthorizationDecision.AutoApprove
            } else {
                AccountDeviceAuthorizationDecision.Reject
            }
        }
    }
}

fun selectAccountDeviceAutoConnectCandidates(
    snapshot: AccountDevicePresenceSnapshot,
    featureEnabled: Boolean,
    localDeviceKey: String,
    permanentlyRejectedDeviceKeys: Set<String> = emptySet(),
    connectedDeviceKeys: Set<String> = emptySet(),
    connectingDeviceKeys: Set<String> = emptySet(),
): List<AccountDevicePresence> {
    if (!featureEnabled || !snapshot.authoritative) return emptyList()
    val localKey = localDeviceKey.trim()
    return snapshot.devices.values
        .asSequence()
        .filter { item -> item.deviceKey != localKey }
        .filter { item -> localKey < item.deviceKey }
        .filterNot { item -> item.deviceKey in permanentlyRejectedDeviceKeys }
        .filterNot { item -> item.deviceKey in connectedDeviceKeys || item.deviceKey in connectingDeviceKeys }
        .filter { item ->
            item.httpsEndpoint?.isValid() == true || "webrtc" in item.capabilities
        }
        .sortedBy(AccountDevicePresence::deviceKey)
        .toList()
}

private fun String?.normalizedFingerprint(): String =
    this.orEmpty().filterNot { item -> item == ':' || item.isWhitespace() }.lowercase()
