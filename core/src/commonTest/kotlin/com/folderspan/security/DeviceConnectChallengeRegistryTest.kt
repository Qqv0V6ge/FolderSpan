package com.folderspan.security

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DeviceConnectChallengeRegistryTest {
    @Test
    fun validProofIsConsumedExactlyOnce() = runTest {
        val clock = MutableEpochClock(1_000L)
        val registry = DeviceConnectChallengeRegistry(
            nowEpochMillis = clock::now,
            randomBytes = ::deterministicBytes,
        )
        val challenge = registry.issue(
            deviceId = "device-a",
            expectedFingerprint = FINGERPRINT_A,
            requestBinding = "192.0.2.10",
        )
        val payload = buildDeviceConnectChallengePayload(challenge)

        assertIs<DeviceConnectChallengeResult.Verified>(
            registry.consume(
                challengeId = challenge.challengeId,
                deviceId = "device-a",
                claimedFingerprint = FINGERPRINT_A,
                requestBinding = "192.0.2.10",
                certificate = byteArrayOf(1),
                signature = payload,
                verifyProof = { signedPayload, _, signature ->
                    if (signedPayload.contentEquals(signature)) FINGERPRINT_A else null
                },
            )
        )
        assertNull(
            registry.consume(
                challengeId = challenge.challengeId,
                deviceId = "device-a",
                claimedFingerprint = FINGERPRINT_A,
                requestBinding = "192.0.2.10",
                certificate = byteArrayOf(1),
                signature = payload,
                verifyProof = { _, _, _ -> FINGERPRINT_A },
            )
        )
    }

    @Test
    fun copiedFingerprintWithoutMatchingPrivateKeyIsRejected() = runTest {
        val registry = registry()
        val challenge = registry.issue("device-a", FINGERPRINT_A, "192.0.2.10")

        assertEquals(
            DeviceConnectChallengeFailure.INVALID_PROOF,
            registry.consume(
                challenge.challengeId,
                "device-a",
                FINGERPRINT_A,
                "192.0.2.10",
                byteArrayOf(1),
                byteArrayOf(2),
            ) { _, _, _ -> null },
        )
    }

    @Test
    fun deviceIdAndRequestBindingSubstitutionAreRejected() = runTest {
        val registry = registry()
        val deviceChallenge = registry.issue("device-a", FINGERPRINT_A, "192.0.2.10")
        assertEquals(
            DeviceConnectChallengeFailure.OWNER_MISMATCH,
            registry.consume(
                deviceChallenge.challengeId,
                "device-b",
                FINGERPRINT_A,
                "192.0.2.10",
                byteArrayOf(1),
                byteArrayOf(2),
            ) { _, _, _ -> FINGERPRINT_A },
        )

        val bindingChallenge = registry.issue("device-a", FINGERPRINT_A, "192.0.2.10")
        assertEquals(
            DeviceConnectChallengeFailure.OWNER_MISMATCH,
            registry.consume(
                bindingChallenge.challengeId,
                "device-a",
                FINGERPRINT_A,
                "192.0.2.11",
                byteArrayOf(1),
                byteArrayOf(2),
            ) { _, _, _ -> FINGERPRINT_A },
        )
    }

    @Test
    fun expiredChallengeAndFingerprintMismatchAreRejected() = runTest {
        val clock = MutableEpochClock(1_000L)
        val registry = DeviceConnectChallengeRegistry(
            ttlMillis = 50L,
            nowEpochMillis = clock::now,
            randomBytes = ::deterministicBytes,
        )
        val expired = registry.issue("device-a", FINGERPRINT_A, "192.0.2.10")
        clock.value = 1_051L
        assertEquals(
            DeviceConnectChallengeFailure.EXPIRED,
            registry.consume(
                expired.challengeId,
                "device-a",
                FINGERPRINT_A,
                "192.0.2.10",
                byteArrayOf(1),
                byteArrayOf(2),
            ) { _, _, _ -> FINGERPRINT_A },
        )

        val mismatch = registry.issue("device-a", FINGERPRINT_A, "192.0.2.10")
        assertEquals(
            DeviceConnectChallengeFailure.FINGERPRINT_MISMATCH,
            registry.consume(
                mismatch.challengeId,
                "device-a",
                FINGERPRINT_B,
                "192.0.2.10",
                byteArrayOf(1),
                byteArrayOf(2),
            ) { _, _, _ -> FINGERPRINT_B },
        )
    }

    @Test
    fun capacityRejectsFloodWithoutEvictingActiveChallenge() = runTest {
        val registry = DeviceConnectChallengeRegistry(
            maxPending = 1,
            nowEpochMillis = { 1_000L },
            randomBytes = ::deterministicBytes,
        )
        val active = registry.issue("device-a", FINGERPRINT_A, "192.0.2.10")

        val capacityFailure = runCatching {
            registry.issue("device-b", FINGERPRINT_B, "192.0.2.11")
        }.exceptionOrNull()

        assertEquals(
            "DEVICE_CONNECT_CHALLENGE_CAPACITY",
            assertIs<SecurityBoundaryException>(capacityFailure).code,
        )
        val payload = buildDeviceConnectChallengePayload(active)
        assertIs<DeviceConnectChallengeResult.Verified>(
            registry.consume(
                challengeId = active.challengeId,
                deviceId = "device-a",
                claimedFingerprint = FINGERPRINT_A,
                requestBinding = "192.0.2.10",
                certificate = byteArrayOf(1),
                signature = payload,
                verifyProof = { signedPayload, _, signature ->
                    if (signedPayload.contentEquals(signature)) FINGERPRINT_A else null
                },
            )
        )
    }

    private fun registry() = DeviceConnectChallengeRegistry(
        nowEpochMillis = { 1_000L },
        randomBytes = ::deterministicBytes,
    )

    private class MutableEpochClock(var value: Long) {
        fun now(): Long = value
    }

    private companion object {
        val FINGERPRINT_A = "AA".repeat(32)
        val FINGERPRINT_B = "BB".repeat(32)

        fun deterministicBytes(size: Int): ByteArray =
            ByteArray(size) { index -> (index + 1).toByte() }
    }
}
