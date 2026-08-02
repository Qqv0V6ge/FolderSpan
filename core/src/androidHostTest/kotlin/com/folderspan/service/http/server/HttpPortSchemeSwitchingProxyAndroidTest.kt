package com.folderspan.service.http.server

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpPortSchemeSwitchingProxyAndroidTest {
    @Test
    fun preclassificationSocketIsRejectedAtAdmissionLimit() = runBlocking {
        val publicPort = allocateLocalPort()
        val internalTlsPort = allocateLocalPort(publicPort)
        val proxy = HttpPortSchemeSwitchingProxy(maxConnections = 1)

        try {
            proxy.start(publicHttpPort = publicPort, internalTlsPort = internalTlsPort)
            Socket("127.0.0.1", publicPort).use {
                delay(100)
                Socket("127.0.0.1", publicPort).use { rejected ->
                    rejected.soTimeout = 1_000
                    assertEquals(-1, rejected.getInputStream().read())
                }
            }
        } finally {
            proxy.stop()
        }
    }

    @Test
    fun stopBetweenAcceptAndWorkerLaunchDoesNotLeakCapacityAcrossRestarts() = runBlocking {
        val accepted = CountDownLatch(1)
        val continueAfterAccept = CountDownLatch(1)
        val gateFirstAccept = AtomicBoolean(true)
        val proxy = HttpPortSchemeSwitchingProxy(
            maxConnections = 1,
            afterAcceptForTests = {
                if (gateFirstAccept.compareAndSet(true, false)) {
                    accepted.countDown()
                    check(continueAfterAccept.await(5, TimeUnit.SECONDS))
                }
            },
        )
        var racingClient: Socket? = null

        try {
            val racingPublicPort = allocateLocalPort()
            val racingInternalTlsPort = allocateLocalPort(racingPublicPort)
            proxy.start(racingPublicPort, racingInternalTlsPort)
            racingClient = Socket("127.0.0.1", racingPublicPort)
            assertTrue(accepted.await(2, TimeUnit.SECONDS))

            val stopping = async(start = CoroutineStart.UNDISPATCHED) {
                proxy.stop()
            }
            continueAfterAccept.countDown()
            withTimeout(5_000) {
                stopping.await()
            }
            racingClient.close()
            racingClient = null

            repeat(RESTART_STRESS_ITERATIONS) {
                val publicPort = allocateLocalPort()
                val internalTlsPort = allocateLocalPort(publicPort)
                proxy.start(publicPort, internalTlsPort)
                Socket("127.0.0.1", publicPort).use { admitted ->
                    admitted.soTimeout = ADMITTED_SOCKET_PROBE_TIMEOUT_MS
                    assertFailsWith<SocketTimeoutException> {
                        admitted.getInputStream().read()
                    }
                    Socket("127.0.0.1", publicPort).use { rejected ->
                        rejected.soTimeout = 1_000
                        assertEquals(-1, rejected.getInputStream().read())
                    }
                }
                proxy.stop()
            }
        } finally {
            continueAfterAccept.countDown()
            runCatching { racingClient?.close() }
            proxy.stop()
        }
    }

    @Test
    fun plaintextDeviceApiRequestIsRejectedWithoutEchoingSecrets() = runBlocking {
        val publicPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicPort)
        val internalTlsPort = allocateLocalPort(publicPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val canary = "android-plaintext-canary"

        try {
            proxy.start(
                publicHttpPort = publicPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalTlsPort,
            )
            val response = Socket("127.0.0.1", publicPort).use { client ->
                client.soTimeout = 1_000
                client.getOutputStream().apply {
                    write(
                        (
                            "POST /api/files/read HTTP/1.1\r\n" +
                                "Host: 127.0.0.1\r\n" +
                                "Authorization: Bearer $canary\r\n" +
                                "Content-Length: 0\r\n" +
                                "Connection: close\r\n\r\n"
                        ).encodeToByteArray()
                    )
                    flush()
                }
                client.getInputStream().bufferedReader().use { reader -> reader.readText() }
            }

            assertTrue(response.startsWith("HTTP/1.1 426 Upgrade Required\r\n"))
            assertFalse(response.contains(canary))
            assertFalse(response.contains("/api/files/read"))
        } finally {
            proxy.stop()
        }
    }

    private fun allocateLocalPort(vararg excludedPorts: Int): Int {
        var port: Int
        do {
            port = ServerSocket(0).use { socket -> socket.localPort }
        } while (port in excludedPorts)
        return port
    }

    private companion object {
        const val RESTART_STRESS_ITERATIONS = 6
        const val ADMITTED_SOCKET_PROBE_TIMEOUT_MS = 100
    }
}
