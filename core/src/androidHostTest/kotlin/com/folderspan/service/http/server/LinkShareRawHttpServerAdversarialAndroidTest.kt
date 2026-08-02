package com.folderspan.service.http.server

import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

class LinkShareRawHttpServerAdversarialAndroidTest {
    @Test
    fun slowlorisCannotExtendAbsoluteConnectionDeadline() = runBlocking {
        withServer(socketTimeoutMs = 120, connectionDeadlineMs = 260) { port, _, dispatchCount ->
            Socket("127.0.0.1", port).use { client ->
                val request = "GET /health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                request.forEach { char ->
                    runCatching {
                        client.getOutputStream().write(char.code)
                        client.getOutputStream().flush()
                    }
                    delay(45.milliseconds)
                }
                awaitClosed(client)
            }
            assertEquals(0, dispatchCount.get())
        }
    }

    @Test
    fun partialHeaderIsClosedByIdleDeadlineBeforeDispatch() = runBlocking {
        withServer { port, _, dispatchCount ->
            Socket("127.0.0.1", port).use { client ->
                client.send("GET /health HTTP/1.1\r\nX-Test: unfinished")
                awaitClosed(client)
            }
            assertEquals(0, dispatchCount.get())
        }
    }

    @Test
    fun stalledBodyIsClosedBeforeDispatch() = runBlocking {
        withServer { port, _, dispatchCount ->
            Socket("127.0.0.1", port).use { client ->
                client.send(
                    "POST /api/share/auth HTTP/1.1\r\n" +
                        "Host: localhost\r\nContent-Length: 8\r\nConnection: close\r\n\r\nab"
                )
                awaitClosed(client)
            }
            assertEquals(0, dispatchCount.get())
        }
    }

    @Test
    fun oversizedHeaderIsRejectedBeforeDispatch() = runBlocking {
        withServer { port, _, dispatchCount ->
            Socket("127.0.0.1", port).use { client ->
                client.send(
                    "GET /health HTTP/1.1\r\nX-Oversized: " +
                        "a".repeat(17 * 1024) +
                        "\r\n\r\n"
                )
                awaitClosed(client)
            }
            assertEquals(0, dispatchCount.get())
        }
    }

    @Test
    fun oversizedChunkedBodyIsRejectedBeforeAllocationAndDispatch() = runBlocking {
        withServer { port, _, dispatchCount ->
            Socket("127.0.0.1", port).use { client ->
                client.send(
                    "POST /api/share/auth HTTP/1.1\r\n" +
                        "Host: localhost\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                        "8000000\r\n"
                )
                awaitClosed(client)
            }
            assertEquals(0, dispatchCount.get())
        }
    }

    @Test
    fun chunkedUploadAboveBufferedBudgetIsRejectedBeforeAllocation() = runBlocking {
        withServer { port, _, dispatchCount ->
            Socket("127.0.0.1", port).use { client ->
                client.send(
                    "POST /api/share/upload HTTP/1.1\r\n" +
                        "Host: localhost\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                        "800001\r\n"
                )
                awaitClosed(client)
            }
            assertEquals(0, dispatchCount.get())
        }
    }

    @Test
    fun stopClosesActiveClientImmediately() = runBlocking {
        withServer { port, server, dispatchCount ->
            Socket("127.0.0.1", port).use { client ->
                client.send("GET /health HTTP/1.1\r\nX-Test: unfinished")
                delay(40.milliseconds)
                withTimeout(800.milliseconds) {
                    server.stop()
                }
                awaitClosed(client)
            }
            assertEquals(0, dispatchCount.get())
        }
    }

    @Test
    fun timedOutClientReleasesConnectionPermit() = runBlocking {
        withServer(maxConcurrentClients = 1) { port, _, dispatchCount ->
            Socket("127.0.0.1", port).use { stalled ->
                stalled.send("GET /health HTTP/1.1\r\nX-Test: unfinished")
                awaitClosed(stalled)
            }

            val response = Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 1_000
                client.send(
                    "GET /health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                )
                client.getInputStream().bufferedReader().readText()
            }

            assertContains(response, "200 OK")
            assertContains(response, "ok")
            assertEquals(1, dispatchCount.get())
        }
    }

    private suspend fun withServer(
        socketTimeoutMs: Int = 120,
        connectionDeadlineMs: Long = 800,
        maxConcurrentClients: Int = 4,
        block: suspend (Int, LinkShareRawHttpServer, AtomicInteger) -> Unit,
    ) {
        val port = ServerSocket(0).use { socket -> socket.localPort }
        val dispatchCount = AtomicInteger()
        val server = LinkShareRawHttpServer(
            scheme = "http",
            socketTimeoutMs = socketTimeoutMs,
            connectionDeadlineMs = connectionDeadlineMs,
            maxConcurrentClients = maxConcurrentClients,
        ) {
            dispatchCount.incrementAndGet()
            LinkShareHttpResponse.text(text = "ok")
        }
        try {
            server.start(port, host = "127.0.0.1")
            block(port, server, dispatchCount)
        } finally {
            server.stop()
        }
    }

    private fun Socket.send(value: String) {
        getOutputStream().write(value.encodeToByteArray())
        getOutputStream().flush()
    }

    private suspend fun awaitClosed(client: Socket) {
        client.soTimeout = 50
        withTimeout(1_500.milliseconds) {
            while (true) {
                try {
                    if (client.getInputStream().read() < 0) return@withTimeout
                } catch (_: SocketTimeoutException) {
                    delay(10.milliseconds)
                } catch (_: Exception) {
                    return@withTimeout
                }
            }
        }
    }
}
