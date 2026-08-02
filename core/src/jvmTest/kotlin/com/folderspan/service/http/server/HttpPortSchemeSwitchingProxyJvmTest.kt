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
import kotlin.test.assertTrue

class HttpPortSchemeSwitchingProxyJvmTest {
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
