package com.folderspan.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SftpTrustEnrollmentTest {
    private val endpoint = NormalizedRemoteEndpoint("files.example.test", 22)
    private val knownHosts = "files.example.test ssh-ed25519 aGVsbG8="
    private val fingerprint =
        "SHA256:2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"

    @Test
    fun matchingKnownHostExposesBoundedSha256Fingerprint() {
        val inspection = SftpTrustPolicy.inspect(endpoint, knownHosts)

        assertEquals("ssh-ed25519", inspection.identity?.keyType)
        assertEquals(fingerprint, inspection.identity?.fingerprint)
        assertFalse(inspection.ready)
        assertEquals(SftpTrustFailure.Unconfirmed, inspection.failure)
    }

    @Test
    fun enrollmentRequiresFingerprintAndEndpointBinding() {
        assertFalse(
            SftpTrustPolicy.evaluateEnrollment(
                endpoint = endpoint,
                knownHosts = knownHosts,
                confirmedFingerprint = fingerprint,
                confirmedEndpoint = "other.example.test:22",
            ).ready,
        )
        assertFalse(
            SftpTrustPolicy.evaluateEnrollment(
                endpoint = endpoint,
                knownHosts = knownHosts,
                confirmedFingerprint = "SHA256:${"0".repeat(64)}",
                confirmedEndpoint = endpoint.canonicalAddress,
            ).ready,
        )
        assertTrue(
            SftpTrustPolicy.evaluateEnrollment(
                endpoint = endpoint,
                knownHosts = knownHosts,
                confirmedFingerprint = fingerprint,
                confirmedEndpoint = endpoint.canonicalAddress,
            ).ready,
        )
    }

    @Test
    fun malformedOrOversizedKeyMaterialFailsClosed() {
        assertEquals(
            SftpTrustFailure.Malformed,
            SftpTrustPolicy.inspect(
                endpoint,
                "files.example.test ssh-ed25519 not-base64!",
            ).failure,
        )
        assertEquals(
            SftpTrustFailure.Malformed,
            SftpTrustPolicy.inspect(
                endpoint,
                "files.example.test ssh-ed25519 ${"A".repeat(65_537)}",
            ).failure,
        )
    }

    @Test
    fun fingerprintComparisonAcceptsReadableHexFormattingOnly() {
        val readable = fingerprint
            .removePrefix("SHA256:")
            .chunked(2)
            .joinToString(":")

        assertTrue(SftpTrustPolicy.fingerprintsMatch(readable, fingerprint))
        assertFalse(SftpTrustPolicy.fingerprintsMatch("SHA256:not-a-fingerprint", fingerprint))
    }
}
