package com.folderspan.security

import korlibs.crypto.SHA256
import kotlin.io.encoding.Base64

data class NormalizedRemoteEndpoint(
    val host: String,
    val port: Int,
) {
    init {
        require(host.isNotBlank())
        require(port in 1..65535)
    }

    val normalizedHost: String = host.trim().removePrefix("[").removeSuffix("]").lowercase()
    val canonicalAddress: String = if (':' in normalizedHost) {
        "[$normalizedHost]:$port"
    } else {
        "$normalizedHost:$port"
    }
}

enum class SftpTrustFailure {
    Missing,
    Malformed,
    Unsupported,
    HostMismatch,
    Unconfirmed,
}

data class SftpTrustDecision(
    val trusted: Boolean,
    val failure: SftpTrustFailure? = null,
)

data class SftpHostKeyIdentity(
    val keyType: String,
    val fingerprint: String,
)

data class SftpHostKeyEnrollment(
    val identity: SftpHostKeyIdentity? = null,
    val confirmed: Boolean = false,
    val failure: SftpTrustFailure? = null,
) {
    val ready: Boolean
        get() = identity != null && confirmed && failure == null
}

object SftpTrustPolicy {
    private const val MAX_PUBLIC_KEY_BASE64_LENGTH = 65_536

    private val supportedKeyTypes = setOf(
        "ssh-ed25519",
        "rsa-sha2-256",
        "rsa-sha2-512",
        "ecdsa-sha2-nistp256",
        "ecdsa-sha2-nistp384",
        "ecdsa-sha2-nistp521",
    )

    fun evaluate(endpoint: NormalizedRemoteEndpoint, knownHosts: String): SftpTrustDecision {
        if (knownHosts.isBlank()) return SftpTrustDecision(false, SftpTrustFailure.Missing)
        var sawSupportedEntry = false
        knownHosts.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#')) return@forEach
            if (line.startsWith('@')) return SftpTrustDecision(false, SftpTrustFailure.Unsupported)
            val fields = line.split(Regex("\\s+"))
            if (fields.size < 3 || fields[2].isBlank()) {
                return SftpTrustDecision(false, SftpTrustFailure.Malformed)
            }
            if (fields[1] !in supportedKeyTypes) {
                return SftpTrustDecision(false, SftpTrustFailure.Unsupported)
            }
            if (decodeKeyBlob(fields[2]) == null) {
                return SftpTrustDecision(false, SftpTrustFailure.Malformed)
            }
            sawSupportedEntry = true
            if (fields[0].split(',').any { pattern -> matches(endpoint, pattern) }) {
                return SftpTrustDecision(true)
            }
        }
        return if (sawSupportedEntry) {
            SftpTrustDecision(false, SftpTrustFailure.HostMismatch)
        } else {
            SftpTrustDecision(false, SftpTrustFailure.Malformed)
        }
    }

    fun inspect(
        endpoint: NormalizedRemoteEndpoint,
        knownHosts: String,
    ): SftpHostKeyEnrollment {
        val trust = evaluate(endpoint, knownHosts)
        if (!trust.trusted) return SftpHostKeyEnrollment(failure = trust.failure)

        knownHosts.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#') || line.startsWith('@')) return@forEach
            val fields = line.split(Regex("\\s+"))
            if (
                fields.size >= 3 &&
                fields[1] in supportedKeyTypes &&
                fields[0].split(',').any { pattern -> matches(endpoint, pattern) }
            ) {
                val keyBlob = decodeKeyBlob(fields[2])
                    ?: return SftpHostKeyEnrollment(failure = SftpTrustFailure.Malformed)
                val sha256 = SHA256()
                sha256.update(keyBlob)
                return SftpHostKeyEnrollment(
                    identity = SftpHostKeyIdentity(
                        keyType = fields[1],
                        fingerprint = "SHA256:${sha256.digest().hexLower}",
                    ),
                    failure = SftpTrustFailure.Unconfirmed,
                )
            }
        }
        return SftpHostKeyEnrollment(failure = SftpTrustFailure.HostMismatch)
    }

    fun evaluateEnrollment(
        endpoint: NormalizedRemoteEndpoint,
        knownHosts: String,
        confirmedFingerprint: String,
        confirmedEndpoint: String,
    ): SftpHostKeyEnrollment {
        val inspection = inspect(endpoint, knownHosts)
        val identity = inspection.identity ?: return inspection
        val confirmed = confirmedEndpoint.trim().lowercase() == endpoint.canonicalAddress &&
            fingerprintsMatch(confirmedFingerprint, identity.fingerprint)
        return inspection.copy(
            confirmed = confirmed,
            failure = if (confirmed) null else SftpTrustFailure.Unconfirmed,
        )
    }

    fun fingerprintsMatch(expected: String, actual: String): Boolean {
        val normalizedExpected = normalizeFingerprint(expected) ?: return false
        val normalizedActual = normalizeFingerprint(actual) ?: return false
        return normalizedExpected == normalizedActual
    }

    private fun decodeKeyBlob(encoded: String): ByteArray? {
        if (encoded.isBlank() || encoded.length > MAX_PUBLIC_KEY_BASE64_LENGTH) return null
        return runCatching { Base64.Default.decode(encoded) }
            .getOrNull()
            ?.takeIf { bytes -> bytes.isNotEmpty() }
    }

    private fun normalizeFingerprint(value: String): String? {
        val trimmed = value.trim()
        val payload = if (trimmed.startsWith("SHA256:", ignoreCase = true)) {
            trimmed.substringAfter(':')
        } else {
            trimmed
        }
        val normalized = payload.filterNot { char -> char == ':' || char == '-' || char.isWhitespace() }
        return normalized.lowercase().takeIf { fingerprint ->
            fingerprint.length == 64 && fingerprint.all { char -> char in '0'..'9' || char in 'a'..'f' }
        }
    }

    private fun matches(endpoint: NormalizedRemoteEndpoint, rawPattern: String): Boolean {
        val pattern = rawPattern.trim().lowercase()
        if (pattern.isBlank() || pattern.startsWith('|') || '*' in pattern || '?' in pattern || pattern.startsWith('!')) {
            return false
        }
        val bracketed = "[${endpoint.normalizedHost}]:${endpoint.port}"
        return pattern == bracketed || (endpoint.port == 22 && pattern == endpoint.normalizedHost)
    }
}
