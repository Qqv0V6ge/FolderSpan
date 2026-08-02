package com.folderspan.service.http.server

import com.folderspan.security.NetworkSecurityDefaults
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.*

internal class HttpPortSchemeSwitchingProxy(
    maxConnections: Int = NetworkSecurityDefaults.networkWork.maxConnections,
    private val afterAcceptForTests: (() -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clientAdmission = Semaphore(maxConnections)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val activeSockets = mutableSetOf<Socket>()

    fun start(publicHttpPort: Int, internalTlsPort: Int) {
        if (acceptJob?.isActive == true || serverSocket != null) return
        val socket = ServerSocket(publicHttpPort)
        serverSocket = socket
        acceptJob = scope.launch {
            try {
                while (isActive) {
                    val client = withContext(Dispatchers.IO) { socket.accept() }
                    afterAcceptForTests?.invoke()
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        if (!clientAdmission.tryAcquire()) {
                            runCatching { client.close() }
                            return@launch
                        }
                        try {
                            yield()
                            handleClient(client, internalTlsPort)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                        } finally {
                            runCatching { client.close() }
                            clientAdmission.release()
                        }
                    }
                }
            } catch (_: CancellationException) {
                throw CancellationException("HTTP port scheme switching proxy stopped")
            } catch (_: Throwable) {
                if (isActive) throw CancellationException("HTTP port scheme switching proxy failed")
            } finally {
                runCatching { socket.close() }
                if (serverSocket === socket) serverSocket = null
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun start(publicHttpPort: Int, internalHttpPort: Int, internalTlsPort: Int) {
        start(publicHttpPort, internalTlsPort)
    }

    suspend fun stop() {
        val socket = serverSocket
        serverSocket = null
        runCatching { socket?.close() }
        closeActiveSockets()
        acceptJob?.cancelAndJoin()
        acceptJob = null
        closeActiveSockets()
    }

    private suspend fun handleClient(client: Socket, internalTlsPort: Int) {
        trackSocket(client)
        try {
            withContext(Dispatchers.IO) {
                client.use { clientSocket ->
                    clientSocket.soTimeout = SOCKET_TIMEOUT_MS
                    val input = clientSocket.getInputStream()
                    val firstBytes = readInitialBytes(input)
                    if (firstBytes.isEmpty()) return@use
                    if (isHttpRequest(firstBytes)) {
                        writePlaintextUpgradeRequired(clientSocket)
                    } else {
                        val combinedInput = SequenceInputStream(ByteArrayInputStream(firstBytes), input)
                        proxyTcp(clientSocket, combinedInput, internalTlsPort)
                    }
                }
            }
        } finally {
            untrackSocket(client)
        }
    }

    private fun readInitialBytes(input: InputStream): ByteArray {
        val buffer = ByteArray(INITIAL_BYTES)
        var offset = 0
        while (offset < buffer.size) {
            val value = try {
                input.read()
            } catch (_: SocketTimeoutException) {
                break
            } catch (error: SocketException) {
                if (error.message == "Socket closed") break else throw error
            }
            if (value < 0) break
            buffer[offset] = value.toByte()
            offset++
        }
        return buffer.copyOf(offset)
    }

    private fun isHttpRequest(bytes: ByteArray): Boolean {
        val prefix = bytes.decodeToString().uppercase(Locale.ROOT)
        return HTTP_METHOD_PREFIXES.any { method -> prefix.startsWith(method) }
    }

    private fun writePlaintextUpgradeRequired(client: Socket) {
        runCatching { client.shutdownInput() }
        client.getOutputStream().apply {
            write(PLAINTEXT_UPGRADE_RESPONSE)
            flush()
        }
        runCatching { client.shutdownOutput() }
    }

    private fun proxyTcp(client: Socket, clientInput: InputStream, upstreamPort: Int) {
        Socket("127.0.0.1", upstreamPort).use { upstream ->
            trackSocket(upstream)
            try {
                client.soTimeout = 0
                upstream.soTimeout = 0
                val closeBoth = {
                    runCatching { upstream.close() }
                    runCatching { client.close() }
                }
                val clientToUpstream = scope.async(Dispatchers.IO) {
                    try {
                        runCatching { clientInput.copyTo(upstream.getOutputStream()) }
                        runCatching { upstream.shutdownOutput() }
                    } finally {
                        closeBoth()
                    }
                }
                val upstreamToClient = scope.async(Dispatchers.IO) {
                    try {
                        runCatching { upstream.getInputStream().copyTo(client.getOutputStream()) }
                        runCatching { client.shutdownOutput() }
                    } finally {
                        closeBoth()
                    }
                }
                runBlocking {
                    awaitAll(clientToUpstream, upstreamToClient)
                }
            } finally {
                untrackSocket(upstream)
            }
        }
    }

    private fun trackSocket(socket: Socket) {
        synchronized(activeSockets) {
            activeSockets += socket
        }
    }

    private fun untrackSocket(socket: Socket) {
        synchronized(activeSockets) {
            activeSockets -= socket
        }
    }

    private fun closeActiveSockets() {
        val sockets = synchronized(activeSockets) { activeSockets.toList() }
        sockets.forEach { socket -> runCatching { socket.close() } }
    }

    companion object {
        private const val INITIAL_BYTES = 8
        private const val SOCKET_TIMEOUT_MS = 3000
        private const val PLAINTEXT_UPGRADE_BODY = "HTTPS required\n"
        private val PLAINTEXT_UPGRADE_RESPONSE = (
            "HTTP/1.1 426 Upgrade Required\r\n" +
                "Connection: close\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Cache-Control: no-store\r\n" +
                "Upgrade: TLS/1.2\r\n" +
                "Content-Length: ${PLAINTEXT_UPGRADE_BODY.encodeToByteArray().size}\r\n" +
                "\r\n" +
                PLAINTEXT_UPGRADE_BODY
        ).encodeToByteArray()
        private val HTTP_METHOD_PREFIXES = listOf(
            "GET ",
            "POST ",
            "HEAD ",
            "PUT ",
            "DELETE ",
            "OPTIONS ",
            "PATCH ",
        )
    }
}
