package com.folderspan.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SftpCredentialReleaseGateTest {
    @Test
    fun `mismatched host key never receives password`() {
        val server = FakeSftpServer(hostKeyMatches = false)

        assertFailsWith<SecurityBoundaryException> {
            server.authenticate("secret")
        }

        assertEquals(0, server.receivedCredentials)
    }

    @Test
    fun `unverified host never receives private key`() {
        val server = FakeSftpServer(hostKeyMatches = false)

        assertFailsWith<SecurityBoundaryException> {
            server.authenticate("private-key")
        }

        assertEquals(0, server.receivedCredentials)
    }

    @Test
    fun `verified host receives credential only after host authentication`() {
        val server = FakeSftpServer(hostKeyMatches = true)

        server.authenticate("secret")

        assertEquals(listOf("host-authenticated", "credential-received"), server.events)
        assertEquals(1, server.receivedCredentials)
    }

    private class FakeSftpServer(
        private val hostKeyMatches: Boolean,
    ) {
        val events = mutableListOf<String>()
        var receivedCredentials: Int = 0
            private set

        fun authenticate(credential: String) {
            val gate = SftpCredentialReleaseGate()
            if (hostKeyMatches) {
                events += "host-authenticated"
                gate.markHostAuthenticated()
            }
            gate.releaseCredential {
                require(credential.isNotBlank())
                events += "credential-received"
                receivedCredentials += 1
            }
        }
    }
}
