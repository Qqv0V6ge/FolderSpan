package com.folderspan.service.http.tls

import com.folderspan.security.DeviceConnectChallenge
import com.folderspan.security.buildDeviceConnectChallengePayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DeviceTlsChallengeProofJvmTest {
    @Test
    fun persistedDeviceIdentityProducesVerifiableProof() {
        val identity = DeviceTlsIdentity.loadOrCreate()
        val payload = buildDeviceConnectChallengePayload(
            DeviceConnectChallenge(
                challengeId = "01".repeat(24),
                deviceId = "saved-device",
                expectedFingerprint = identity.fingerprintSha256,
                challenge = ByteArray(32) { it.toByte() },
                expiresAtEpochMillis = 10_000L,
            )
        )
        val proof = assertNotNull(DeviceTlsIdentity.signChallengePayload(payload))

        assertEquals(
            normalizeTlsFingerprintSha256(identity.fingerprintSha256),
            DeviceTlsIdentity.verifyChallengeProof(payload, proof.certificate, proof.signature),
        )
        assertNull(
            DeviceTlsIdentity.verifyChallengeProof(
                payload + 1,
                proof.certificate,
                proof.signature,
            )
        )
    }
}
