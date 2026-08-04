package com.folderspan.routes

import com.folderspan.data.main.device.DeviceType
import com.folderspan.exception.AuthorityException
import com.folderspan.service.data.SocketDevice
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RawHttpShareEndpointTest {
    @Test
    fun repeatedEmulatorAdvertisedHostUsesRemotePeerHost() {
        val resolved = resolveShareCallbackDevice(
            advertisedDevice = device(host = "10.0.2.15"),
            remoteHost = "10.0.2.16",
            localHosts = setOf("10.0.2.15", "10.0.2.17"),
        )

        assertEquals("10.0.2.16", resolved.host)
    }

    @Test
    fun natRemoteHostDoesNotOverrideSenderAdvertisedHost() {
        val resolved = resolveShareCallbackDevice(
            advertisedDevice = device(host = "192.168.50.12"),
            remoteHost = "203.0.113.24",
            localHosts = setOf("192.168.80.9"),
        )

        assertEquals("192.168.50.12", resolved.host)
    }

    @Test
    fun receiverLocalRemoteHostDoesNotReplaceAdvertisedHost() {
        val resolved = resolveShareCallbackDevice(
            advertisedDevice = device(host = "10.0.2.15"),
            remoteHost = "10.0.2.17",
            localHosts = setOf("10.0.2.15", "10.0.2.17"),
        )

        assertEquals("10.0.2.15", resolved.host)
    }

    @Test
    fun missingHttpsPortFallsBackToAdvertisedPort() {
        val resolved = resolveShareCallbackDevice(
            advertisedDevice = device(host = "192.168.50.12", port = 12040, httpsPort = 0),
            remoteHost = "203.0.113.24",
            localHosts = setOf("192.168.80.9"),
        )

        assertEquals(12040, resolved.httpsPort)
    }

    @Test
    fun rawSharePathRejectsIntermediateSymbolicLink() {
        val root = Files.createTempDirectory("folderspan-raw-share-root-")
        val outside = Files.createTempDirectory("folderspan-raw-share-outside-")
        val link = root.resolve("escape")
        try {
            Files.writeString(outside.resolve("secret.txt"), "secret")
            Files.createSymbolicLink(link, outside)

            assertFailsWith<AuthorityException> {
                buildValidatedLocalSharePath(
                    rootPath = root.toString(),
                    relativeSegments = listOf("escape", "secret.txt"),
                )
            }
        } finally {
            Files.deleteIfExists(link)
            outside.toFile().deleteRecursively()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun rawSharePathRejectsSymbolicLinkRoot() {
        val outside = Files.createTempDirectory("folderspan-raw-share-root-target-")
        val link = outside.parent.resolve("folderspan-raw-share-link-${System.nanoTime()}")
        try {
            Files.writeString(outside.resolve("secret.txt"), "secret")
            Files.createSymbolicLink(link, outside)

            assertFailsWith<AuthorityException> {
                buildValidatedLocalSharePath(
                    rootPath = link.toString(),
                    relativeSegments = listOf("secret.txt"),
                )
            }
        } finally {
            Files.deleteIfExists(link)
            outside.toFile().deleteRecursively()
        }
    }

    private fun device(
        host: String,
        port: Int = 12040,
        httpsPort: Int = port,
    ): SocketDevice {
        return SocketDevice(
            id = "sender-device",
            name = "Sender",
            pathSeparator = "/",
            host = host,
            port = port,
            httpsPort = httpsPort,
            type = DeviceType.Android,
        )
    }
}
