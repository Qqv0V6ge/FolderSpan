package app.filemanager.ui.state.main

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.SocketDevice
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceShareConnectionGrantTest {
    @Test
    fun matchesDeviceFingerprintAndNonceBeforeExpiry() {
        val device = testDevice()
        val grant = DeviceShareConnectionGrant(
            deviceId = device.id,
            tlsFingerprintSha256 = device.tlsFingerprintSha256,
            nonce = "nonce-1",
            expiresAtMillis = 2_000L,
        )

        assertTrue(grant.matches(device, "nonce-1", nowMillis = 1_000L))
    }

    @Test
    fun rejectsWrongNonceFingerprintDeviceOrExpiredGrant() {
        val device = testDevice()
        val grant = DeviceShareConnectionGrant(
            deviceId = device.id,
            tlsFingerprintSha256 = device.tlsFingerprintSha256,
            nonce = "nonce-1",
            expiresAtMillis = 2_000L,
        )

        assertFalse(grant.matches(device, "nonce-2", nowMillis = 1_000L))
        assertFalse(grant.matches(device.withCopy(tlsFingerprintSha256 = "different"), "nonce-1", nowMillis = 1_000L))
        assertFalse(grant.matches(device.withCopy(id = "other-device"), "nonce-1", nowMillis = 1_000L))
        assertFalse(grant.matches(device, "nonce-1", nowMillis = 2_001L))
    }

    private fun testDevice(): SocketDevice {
        return SocketDevice(
            id = "device-1",
            name = "Device",
            pathSeparator = "/",
            host = "10.0.0.2",
            port = 12040,
            type = DeviceType.JVM,
            httpsPort = 12040,
            tlsFingerprintSha256 = "AA:BB:CC",
        )
    }
}
