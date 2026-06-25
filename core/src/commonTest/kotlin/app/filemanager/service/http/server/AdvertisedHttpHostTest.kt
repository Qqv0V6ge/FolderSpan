package app.filemanager.service.http.server

import kotlin.test.Test
import kotlin.test.assertEquals

class AdvertisedHttpHostTest {
    @Test
    fun advertisedHostReplacesLoopbackWithReachableInterface() {
        val host = selectAdvertisedHttpHost(
            currentHost = "127.0.0.1",
            targetHost = "192.168.50.9",
            candidateHosts = listOf("10.0.0.5", "192.168.50.10"),
        )

        assertEquals("192.168.50.10", host)
    }

    @Test
    fun advertisedHostFallsBackToAnyReachableInterfaceWhenNoSubnetMatch() {
        val host = selectAdvertisedHttpHost(
            currentHost = "localhost",
            targetHost = "192.168.50.9",
            candidateHosts = listOf("10.0.0.5"),
        )

        assertEquals("10.0.0.5", host)
    }

    @Test
    fun discoveredHostKeepsAdvertisedHostWhenRemoteHostIsLoopback() {
        val host = resolveDiscoveredHttpDeviceHost(
            advertisedHost = "192.168.1.11",
            remoteHost = "127.0.0.1",
        )

        assertEquals("192.168.1.11", host)
    }

    @Test
    fun discoveredHostPrefersNonLoopbackRemoteHost() {
        val host = resolveDiscoveredHttpDeviceHost(
            advertisedHost = "127.0.0.1",
            remoteHost = "192.168.1.11",
        )

        assertEquals("192.168.1.11", host)
    }
}
