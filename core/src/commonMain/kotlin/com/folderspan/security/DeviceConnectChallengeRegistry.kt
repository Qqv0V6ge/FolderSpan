package com.folderspan.security

import com.folderspan.service.http.tls.normalizeTlsFingerprintSha256
import com.folderspan.utils.secureRandomBytes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

data class DeviceConnectChallenge(
    val challengeId: String,
    val deviceId: String,
    val expectedFingerprint: String,
    val challenge: ByteArray,
    val expiresAtEpochMillis: Long,
)

sealed interface DeviceConnectChallengeResult {
    data class Verified(val fingerprint: String) : DeviceConnectChallengeResult
}

enum class DeviceConnectChallengeFailure : DeviceConnectChallengeResult {
    OWNER_MISMATCH,
    EXPIRED,
    FINGERPRINT_MISMATCH,
    INVALID_PROOF,
}

class DeviceConnectChallengeRegistry(
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val maxPending: Int = DEFAULT_MAX_PENDING,
    private val maxPendingPerBinding: Int = minOf(DEFAULT_MAX_PENDING_PER_BINDING, maxPending),
    private val nowEpochMillis: () -> Long = {
        Clock.System.now().toEpochMilliseconds()
    },
    private val randomBytes: (Int) -> ByteArray = ::secureRandomBytes,
) {
    private val mutex = Mutex()
    private val pending = linkedMapOf<String, PendingChallenge>()

    init {
        require(ttlMillis in 1L..MAX_TTL_MILLIS)
        require(maxPending in 1..MAX_PENDING_LIMIT)
        require(maxPendingPerBinding in 1..maxPending)
    }

    suspend fun issue(
        deviceId: String,
        expectedFingerprint: String,
        requestBinding: String,
    ): DeviceConnectChallenge = mutex.withLock {
        val normalizedDeviceId = requireBoundedText(deviceId, "deviceId", MAX_DEVICE_ID_CHARS)
        val normalizedFingerprint = normalizeFingerprint(expectedFingerprint)
        val normalizedBinding = requireBoundedText(requestBinding, "requestBinding", MAX_REQUEST_BINDING_CHARS)
        val now = nowEpochMillis()
        purgeExpired(now)
        val bindingPending = pending.values.count { challenge ->
            challenge.requestBinding == normalizedBinding
        }
        if (pending.size >= maxPending || bindingPending >= maxPendingPerBinding) {
            throw SecurityBoundaryException(
                code = "DEVICE_CONNECT_CHALLENGE_CAPACITY",
                message = "Pending device-connect challenge capacity has been reached",
            )
        }
        val expiresAt = safeAdd(now, ttlMillis)
        var challengeId: String
        do {
            challengeId = randomBytes(CHALLENGE_ID_BYTES).toHex()
        } while (pending.containsKey(challengeId))
        val challenge = randomBytes(CHALLENGE_BYTES)
        require(challenge.size == CHALLENGE_BYTES) { "Challenge random source returned the wrong size" }
        val value = DeviceConnectChallenge(
            challengeId = challengeId,
            deviceId = normalizedDeviceId,
            expectedFingerprint = normalizedFingerprint,
            challenge = challenge.copyOf(),
            expiresAtEpochMillis = expiresAt,
        )
        pending[challengeId] = PendingChallenge(
            challenge = value,
            requestBinding = normalizedBinding,
        )
        value.copy(challenge = value.challenge.copyOf())
    }

    suspend fun consume(
        challengeId: String,
        deviceId: String,
        claimedFingerprint: String,
        requestBinding: String,
        certificate: ByteArray,
        signature: ByteArray,
        verifyProof: (payload: ByteArray, certificate: ByteArray, signature: ByteArray) -> String?,
    ): DeviceConnectChallengeResult? {
        val consumed = mutex.withLock {
            if (challengeId.length > MAX_CHALLENGE_ID_CHARS) return@withLock null
            pending.remove(challengeId)
        } ?: return null
        val challenge = consumed.challenge
        val now = nowEpochMillis()
        if (now > challenge.expiresAtEpochMillis) return DeviceConnectChallengeFailure.EXPIRED
        if (
            deviceId != challenge.deviceId ||
            requestBinding != consumed.requestBinding
        ) {
            return DeviceConnectChallengeFailure.OWNER_MISMATCH
        }
        val normalizedClaim = runCatching { normalizeFingerprint(claimedFingerprint) }
            .getOrElse { return DeviceConnectChallengeFailure.FINGERPRINT_MISMATCH }
        if (normalizedClaim != challenge.expectedFingerprint) {
            return DeviceConnectChallengeFailure.FINGERPRINT_MISMATCH
        }
        if (
            certificate.isEmpty() ||
            certificate.size > MAX_CERTIFICATE_BYTES ||
            signature.isEmpty() ||
            signature.size > MAX_SIGNATURE_BYTES
        ) {
            return DeviceConnectChallengeFailure.INVALID_PROOF
        }
        val verifiedFingerprint = runCatching {
            verifyProof(
                buildDeviceConnectChallengePayload(challenge),
                certificate.copyOf(),
                signature.copyOf(),
            )
        }.getOrNull()?.let(::normalizeTlsFingerprintSha256)
        if (verifiedFingerprint != challenge.expectedFingerprint) {
            return if (verifiedFingerprint == null) {
                DeviceConnectChallengeFailure.INVALID_PROOF
            } else {
                DeviceConnectChallengeFailure.FINGERPRINT_MISMATCH
            }
        }
        return DeviceConnectChallengeResult.Verified(verifiedFingerprint)
    }

    private fun purgeExpired(now: Long) {
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            if (now > iterator.next().value.challenge.expiresAtEpochMillis) {
                iterator.remove()
            }
        }
    }

    private data class PendingChallenge(
        val challenge: DeviceConnectChallenge,
        val requestBinding: String,
    )

    companion object {
        const val DEFAULT_TTL_MILLIS = 30_000L
        val DEFAULT_MAX_PENDING: Int = NetworkSecurityDefaults.networkWork.maxPendingActions
        const val DEFAULT_MAX_PENDING_PER_BINDING = 4
        const val MAX_CERTIFICATE_BYTES = 16 * 1024
        const val MAX_SIGNATURE_BYTES = 4 * 1024

        private const val MAX_TTL_MILLIS = 5 * 60_000L
        private const val MAX_PENDING_LIMIT = 8_192
        private const val MAX_DEVICE_ID_CHARS = 256
        private const val MAX_REQUEST_BINDING_CHARS = 512
        private const val CHALLENGE_ID_BYTES = 24
        private const val CHALLENGE_BYTES = 32
        private const val MAX_CHALLENGE_ID_CHARS = CHALLENGE_ID_BYTES * 2
    }
}

fun buildDeviceConnectChallengePayload(challenge: DeviceConnectChallenge): ByteArray {
    return LengthPrefixedPayloadWriter()
        .writeText("folderspan-device-connect-proof-v1")
        .writeText(challenge.challengeId)
        .writeText(challenge.deviceId)
        .writeText(challenge.expectedFingerprint)
        .writeLong(challenge.expiresAtEpochMillis)
        .writeBytes(challenge.challenge)
        .toByteArray()
}

private fun normalizeFingerprint(value: String): String {
    val normalized = normalizeTlsFingerprintSha256(value)
    require(normalized.length == 64 && normalized.all { it in '0'..'9' || it in 'A'..'F' }) {
        "Expected a SHA-256 certificate fingerprint"
    }
    return normalized
}

private fun requireBoundedText(value: String, name: String, maxChars: Int): String {
    require(value.isNotBlank() && value.length <= maxChars) { "Invalid $name" }
    require(value.none { it.code < 0x20 || it.code == 0x7f }) { "Invalid $name" }
    return value
}

private fun safeAdd(value: Long, increment: Long): Long {
    require(value <= Long.MAX_VALUE - increment) { "Challenge expiry overflow" }
    return value + increment
}

private fun ByteArray.toHex(): String = joinToString("") { byte ->
    (byte.toInt() and 0xff).toString(16).padStart(2, '0')
}

private class LengthPrefixedPayloadWriter {
    private val bytes = mutableListOf<Byte>()

    fun writeText(value: String): LengthPrefixedPayloadWriter =
        writeBytes(value.encodeToByteArray())

    fun writeBytes(value: ByteArray): LengthPrefixedPayloadWriter {
        writeInt(value.size)
        value.forEach(bytes::add)
        return this
    }

    fun writeLong(value: Long): LengthPrefixedPayloadWriter {
        for (shift in 56 downTo 0 step 8) {
            bytes += ((value ushr shift) and 0xff).toByte()
        }
        return this
    }

    fun toByteArray(): ByteArray = bytes.toByteArray()

    private fun writeInt(value: Int) {
        for (shift in 24 downTo 0 step 8) {
            bytes += ((value ushr shift) and 0xff).toByte()
        }
    }
}
