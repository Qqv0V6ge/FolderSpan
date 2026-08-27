package com.folderspan.service.session

import com.folderspan.data.main.device.DeviceType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceLanBeaconTest {
    @Test
    fun nativePlatformsUseContinuousBeaconDiscovery() {
        listOf(DeviceType.Android, DeviceType.IOS, DeviceType.JVM).forEach { platformType ->
            assertFalse(platformType.usesTriggeredDeviceDiscovery())
        }
    }

    @Test
    fun browserUsesTriggeredWebRtcDiscovery() {
        assertTrue(DeviceType.JS.usesTriggeredDeviceDiscovery())
    }

    @Test
    fun linkAndSiteLocalHostsAreAccepted() {
        assertTrue(isLinkOrSiteLocalHost("192.168.1.20"))
        assertTrue(isLinkOrSiteLocalHost("10.0.0.8"))
        assertTrue(isLinkOrSiteLocalHost("172.16.0.2"))
        assertTrue(isLinkOrSiteLocalHost("fe80::1"))
        assertFalse(isLinkOrSiteLocalHost("8.8.8.8"))
        assertFalse(isLinkOrSiteLocalHost("1.1.1.1"))
    }

    @Test
    fun unsignedOrWrongProtocolBeaconsAreRejected() {
        val beacon = DeviceLanBeacon(
            deviceId = "dev-1",
            name = "Phone",
            type = com.folderspan.data.main.device.DeviceType.JVM,
            sessionPort = 12040,
            fingerprintSha256 = "ABC",
            protocol = "http/1.1",
            publicKeyPem = "pem",
            issuedAtEpochSeconds = 1L,
            signature = "sig",
        )
        assertFalse(DeviceLanBeacons.verify(beacon, nowEpochSeconds = 1L))
    }

    @Test
    fun incomingBeaconFromPeerIsAcceptedWithoutScanning() {
        assertTrue(
            shouldAcceptLanBeacon(
                host = "192.168.10.20",
                beaconDeviceId = "peer-1",
                localDeviceId = "self-1",
                localIpSet = setOf("192.168.10.8"),
            )
        )
        assertFalse(
            shouldAcceptLanBeacon(
                host = "192.168.10.8",
                beaconDeviceId = "peer-1",
                localDeviceId = "self-1",
                localIpSet = setOf("192.168.10.8"),
            )
        )
        assertFalse(
            shouldAcceptLanBeacon(
                host = "192.168.10.20",
                beaconDeviceId = "self-1",
                localDeviceId = "self-1",
                localIpSet = setOf("192.168.10.8"),
            )
        )
    }

    @Test
    fun remoteBeaconSourceIsNotAddedToLocalHostFallbacks() {
        val localHosts = resolveLanBeaconLocalHosts(
            detectedLocalHosts = setOf("10.0.0.122"),
            localDeviceHost = "10.0.0.122",
        )

        assertFalse("10.0.0.226" in localHosts)
        assertTrue(
            shouldAcceptLanBeacon(
                host = "10.0.0.226",
                beaconDeviceId = "peer-1",
                localDeviceId = "self-1",
                localIpSet = localHosts,
            )
        )
    }
}
