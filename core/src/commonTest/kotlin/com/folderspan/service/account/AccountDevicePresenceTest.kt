package com.folderspan.service.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountDevicePresenceTest {
    private val fingerprint = "ab".repeat(32)

    @Test
    fun snapshotExcludesLocalDeviceAndBecomesAuthoritative() {
        val registry = InMemoryAccountDevicePresenceRegistry()
        registry.beginSession("session-1", "device-a")

        val result = registry.replaceSnapshot(
            sessionGeneration = "session-1",
            revision = 3L,
            devices = listOf(device("device-a"), device("device-b")),
        )

        assertEquals(AccountDevicePresenceUpdateResult.Applied, result)
        assertTrue(registry.state.value.authoritative)
        assertEquals(setOf("device-b"), registry.state.value.devices.keys)
    }

    @Test
    fun incrementalEventsAreOrderedAndGapRemovesAuthority() {
        val registry = InMemoryAccountDevicePresenceRegistry()
        registry.beginSession("session-1", "device-a")
        registry.replaceSnapshot("session-1", 8L, listOf(device("device-b")))

        assertEquals(
            AccountDevicePresenceUpdateResult.Applied,
            registry.upsert("session-1", 9L, device("device-c")),
        )
        assertEquals(
            AccountDevicePresenceUpdateResult.Stale,
            registry.remove("session-1", 9L, "device-b"),
        )
        assertEquals(
            AccountDevicePresenceUpdateResult.RevisionGap,
            registry.remove("session-1", 11L, "device-b"),
        )
        assertFalse(registry.state.value.authoritative)
        assertEquals(
            AccountDevicePresenceUpdateResult.Stale,
            registry.replaceSnapshot("session-1", 8L, listOf(device("device-b"))),
        )
        assertFalse(registry.state.value.authoritative)
        assertEquals(
            AccountDevicePresenceUpdateResult.Applied,
            registry.replaceSnapshot("session-1", 12L, listOf(device("device-b"))),
        )
        assertTrue(registry.state.value.authoritative)
    }

    @Test
    fun oldSessionCannotMutateNewSession() {
        val registry = InMemoryAccountDevicePresenceRegistry()
        registry.beginSession("new-session", "device-a")

        assertEquals(
            AccountDevicePresenceUpdateResult.WrongSession,
            registry.replaceSnapshot("old-session", 1L, listOf(device("device-b"))),
        )
        assertTrue(registry.state.value.devices.isEmpty())
    }

    @Test
    fun authorizationRequiresAuthoritativeMatchingIdentity() {
        val snapshot = authoritativeSnapshot(device("device-b"))
        val input = AccountDeviceAuthorizationInput(
            featureEnabled = true,
            sessionValid = true,
            requestDeviceKey = "device-b",
            transport = AccountDeviceTransport.Https,
            tlsFingerprintSha256 = fingerprint.uppercase(),
        )

        assertEquals(AccountDeviceAuthorizationDecision.AutoApprove, resolveAccountDeviceAuthorization(input, snapshot))
        assertEquals(
            AccountDeviceAuthorizationDecision.Reject,
            resolveAccountDeviceAuthorization(input.copy(tlsFingerprintSha256 = "cd".repeat(32)), snapshot),
        )
        assertEquals(
            AccountDeviceAuthorizationDecision.DeferToExistingFlow,
            resolveAccountDeviceAuthorization(input, snapshot.copy(authoritative = false)),
        )
    }

    @Test
    fun permanentRejectTakesPriority() {
        val decision = resolveAccountDeviceAuthorization(
            AccountDeviceAuthorizationInput(
                featureEnabled = true,
                sessionValid = true,
                requestDeviceKey = "device-b",
                transport = AccountDeviceTransport.OfficialWebRtc,
                officialWebRtcIdentityVerified = true,
                permanentlyRejected = true,
            ),
            authoritativeSnapshot(device("device-b")),
        )

        assertEquals(AccountDeviceAuthorizationDecision.Reject, decision)
    }

    @Test
    fun authorizationMatrixRejectsMismatchedIdentityAndLosesTrustAfterRemovalOrGap() {
        val registry = InMemoryAccountDevicePresenceRegistry()
        registry.beginSession("session-1", "device-a")
        registry.replaceSnapshot("session-1", 1L, listOf(device("device-b")))
        val httpsInput = AccountDeviceAuthorizationInput(
            featureEnabled = true,
            sessionValid = true,
            requestDeviceKey = "device-b",
            transport = AccountDeviceTransport.Https,
            tlsFingerprintSha256 = fingerprint,
        )

        assertEquals(
            AccountDeviceAuthorizationDecision.AutoApprove,
            resolveAccountDeviceAuthorization(httpsInput, registry.state.value),
        )
        assertEquals(
            AccountDeviceAuthorizationDecision.DeferToExistingFlow,
            resolveAccountDeviceAuthorization(
                httpsInput.copy(requestDeviceKey = "forged-device"),
                registry.state.value,
            ),
        )
        assertEquals(
            AccountDeviceAuthorizationDecision.Reject,
            resolveAccountDeviceAuthorization(
                httpsInput.copy(tlsFingerprintSha256 = "cd".repeat(32)),
                registry.state.value,
            ),
        )
        assertEquals(
            AccountDeviceAuthorizationDecision.AutoApprove,
            resolveAccountDeviceAuthorization(
                httpsInput.copy(
                    transport = AccountDeviceTransport.OfficialWebRtc,
                    tlsFingerprintSha256 = null,
                    officialWebRtcIdentityVerified = true,
                ),
                registry.state.value,
            ),
        )
        assertEquals(
            AccountDeviceAuthorizationDecision.Reject,
            resolveAccountDeviceAuthorization(
                httpsInput.copy(
                    transport = AccountDeviceTransport.OfficialWebRtc,
                    tlsFingerprintSha256 = null,
                    officialWebRtcIdentityVerified = false,
                ),
                registry.state.value,
            ),
        )

        registry.remove("session-1", 2L, "device-b")
        assertEquals(
            AccountDeviceAuthorizationDecision.DeferToExistingFlow,
            resolveAccountDeviceAuthorization(httpsInput, registry.state.value),
        )

        registry.replaceSnapshot("session-1", 3L, listOf(device("device-b")))
        registry.remove("session-1", 5L, "device-b")
        assertFalse(registry.state.value.authoritative)
        assertEquals(
            AccountDeviceAuthorizationDecision.DeferToExistingFlow,
            resolveAccountDeviceAuthorization(httpsInput, registry.state.value),
        )
    }

    @Test
    fun disabledFeaturePreservesExistingManualDecisionFlow() {
        val snapshot = authoritativeSnapshot(device("device-b"))
        val input = AccountDeviceAuthorizationInput(
            featureEnabled = false,
            sessionValid = true,
            requestDeviceKey = "device-b",
            transport = AccountDeviceTransport.Https,
            tlsFingerprintSha256 = fingerprint,
        )

        assertEquals(
            AccountDeviceAuthorizationDecision.DeferToExistingFlow,
            resolveAccountDeviceAuthorization(input, snapshot),
        )
        assertTrue(
            selectAccountDeviceAutoConnectCandidates(
                snapshot = snapshot,
                featureEnabled = false,
                localDeviceKey = "device-a",
            ).isEmpty(),
        )
    }

    @Test
    fun candidatesAreDeterministicAndExcludeRejectedOrConnectedDevices() {
        val snapshot = authoritativeSnapshot(
            device("device-b"),
            device("device-c"),
            device("device-d"),
        )

        val candidates = selectAccountDeviceAutoConnectCandidates(
            snapshot = snapshot,
            featureEnabled = true,
            localDeviceKey = "device-a",
            permanentlyRejectedDeviceKeys = setOf("device-b"),
            connectedDeviceKeys = setOf("device-c"),
        )

        assertEquals(listOf("device-d"), candidates.map(AccountDevicePresence::deviceKey))
    }

    private fun authoritativeSnapshot(vararg devices: AccountDevicePresence) = AccountDevicePresenceSnapshot(
        sessionGeneration = "session-1",
        localDeviceKey = "device-a",
        authoritative = true,
        revision = 1L,
        devices = devices.associateBy(AccountDevicePresence::deviceKey),
    )

    private fun device(key: String) = AccountDevicePresence(
        deviceKey = key,
        name = key,
        type = "JVM",
        pathSeparator = "/",
        appVersion = "1.0",
        capabilities = setOf("https", "webrtc"),
        httpsEndpoint = AccountDeviceHttpsEndpoint("192.168.1.2", 12040, fingerprint),
        sessionId = "session-$key",
        onlineAt = 1L,
        lastSeenAt = 1L,
    )
}
