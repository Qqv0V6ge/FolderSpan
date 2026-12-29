package com.folderspan.service.mcp.http

import com.folderspan.service.http.server.PlatformHttpCallbacks
import com.folderspan.service.mcp.McpServerSettings
import kotlinx.coroutines.test.runTest
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpListenerLifecycleJvmTest {
    @Test
    fun backgroundReleasesPortAndSessionsAndForegroundRespectsDisabledSetting() = runTest {
        val address = InetAddress.getByName("127.0.0.1")
        val port = ServerSocket(0, 1, address).use { it.localPort }
        val sessions = McpHttpSessionStore()
        val service = McpHttpService(
            PlatformHttpCallbacks(handle = { error("Unexpected request") }, clearSessions = sessions::clear),
        )
        var settings = McpServerSettings(enabled = true, port = port)
        val lifecycle = McpHttpServiceLifecycle(service) { settings }
        try {
            val started = lifecycle.enterForeground()
            assertTrue(started.running, started.errorMessage)
            assertEquals(setOf("localhost", "127.0.0.1"), started.endpoints.map { it.host }.toSet())
            val session = sessions.create("test")

            assertFalse(lifecycle.enterBackground().running)
            assertFalse(sessions.contains(session.id, "test"))
            settings = settings.copy(enabled = false)
            assertFalse(lifecycle.enterForeground().running)
            ServerSocket(port, 1, address).use { assertTrue(it.isBound) }
        } finally {
            service.stop()
        }
    }

    @Test
    fun lanSwitchChangesBothEndpointUrlsAndAllowedHostsButNeverAllowsLanOrigins() {
        val lan = "192.0.2.10"
        var hosts = mcpAdvertisedHosts(lanAccess = false, lanAddresses = listOf(lan))
        val policy = McpHttpSecurityPolicy { hosts.toSet() }
        assertFalse(policy.allows(lan, null))

        hosts = mcpAdvertisedHosts(lanAccess = true, lanAddresses = listOf(lan))
        val endpoint = buildMcpAdvertisedEndpoints(hosts, 52137).single { it.host == lan }
        assertEquals("https://$lan:52137/mcp", endpoint.statefulUrl)
        assertEquals("https://$lan:52137/mcp/stateless", endpoint.statelessUrl)
        assertTrue(policy.allows(lan, null))
        assertFalse(policy.allows(lan, "https://$lan"))
        assertFalse(policy.allows("unknown.example", "https://localhost"))

        hosts = mcpAdvertisedHosts(lanAccess = false, lanAddresses = listOf(lan))
        assertFalse(policy.allows(lan, null))
        assertTrue(policy.allows("127.0.0.1", "https://localhost"))
    }
}
