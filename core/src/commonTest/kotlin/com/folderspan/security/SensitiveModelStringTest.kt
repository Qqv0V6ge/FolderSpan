package com.folderspan.security

import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkProtocol
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SensitiveModelStringTest {
    @Test
    fun deviceStringRedactsBearerTokenAndConnectionObjects() {
        val secret = "device-bearer-secret"
        val device = Device(
            id = "device-id",
            name = "Device",
            pathSeparator = "/",
            host = mutableMapOf(),
            type = DeviceType.JVM,
            token = secret,
        )

        val rendered = device.toString()

        assertFalse(rendered.contains(secret))
        assertTrue(rendered.contains("token=<redacted>"))
    }

    @Test
    fun networkStringRedactsCredentialsAndProtocolExtras() {
        val username = "credential-user"
        val password = "credential-password"
        val network = Network(
            name = "SFTP",
            pathSeparator = "/",
            protocol = NetworkProtocol.SFTP.name,
            host = "sftp.example.invalid",
            username = username,
            password = password,
        )

        val rendered = network.toString()

        assertFalse(rendered.contains(username))
        assertFalse(rendered.contains(password))
        assertTrue(rendered.contains("credentials=<redacted>"))
    }
}
