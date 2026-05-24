package app.filemanager.service.http.server

import app.filemanager.utils.NetworkHostUtils
import kotlinx.coroutines.*
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale

internal class HttpSchemeRedirectingTlsProxy {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val activeSockets = mutableSetOf<Socket>()

    fun start(publicHttpsPort: Int, internalTlsPort: Int, httpPort: Int) {
        if (acceptJob?.isActive == true || serverSocket != null) return
        val socket = ServerSocket(publicHttpsPort)
        serverSocket = socket
        acceptJob = scope.launch {
            try {
                while (isActive) {
                    val client = withContext(Dispatchers.IO) { socket.accept() }
                    launch {
                        handleClient(client, internalTlsPort, httpPort)
                    }
                }
            } catch (_: CancellationException) {
                throw CancellationException("HTTP scheme redirecting TLS proxy stopped")
            } catch (_: Throwable) {
                if (isActive) throw CancellationException("HTTP scheme redirecting TLS proxy failed")
            } finally {
                runCatching { socket.close() }
                if (serverSocket === socket) serverSocket = null
            }
        }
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

    private suspend fun handleClient(client: Socket, internalTlsPort: Int, httpPort: Int) {
        trackSocket(client)
        try {
            withContext(Dispatchers.IO) {
                client.use { clientSocket ->
                    clientSocket.soTimeout = SOCKET_TIMEOUT_MS
                    val input = clientSocket.getInputStream()
                    val firstBytes = readInitialBytes(input)
                    if (firstBytes.isEmpty()) return@use
                    val combinedInput = SequenceInputStream(ByteArrayInputStream(firstBytes), input)
                    if (isHttpRequest(firstBytes)) {
                        redirectPlainHttp(clientSocket, combinedInput, httpPort)
                    } else {
                        proxyTls(clientSocket, combinedInput, internalTlsPort)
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

    private fun redirectPlainHttp(client: Socket, input: InputStream, httpPort: Int) {
        val requestLine = input.readHttpLine()
        if (requestLine.isBlank()) throw EOFException("blank request")
        val target = requestLine.split(' ').getOrNull(1).orEmpty().ifBlank { "/" }
        var host = ""
        while (true) {
            val header = input.readHttpLine()
            if (header.isEmpty()) break
            val separator = header.indexOf(':')
            if (separator > 0 && header.substring(0, separator).equals("Host", ignoreCase = true)) {
                host = header.substring(separator + 1).trim()
            }
        }
        val location = buildHttpRedirectLocation(
            hostHeader = host,
            localHost = client.localAddress?.hostAddress.orEmpty(),
            httpPort = httpPort,
            target = target
        )
        val response = buildString {
            append("HTTP/1.1 308 Permanent Redirect\r\n")
            append("Location: ").append(location).append("\r\n")
            append("Connection: close\r\n")
            append("Content-Length: 0\r\n")
            append("\r\n")
        }
        client.getOutputStream().write(response.encodeToByteArray())
        client.getOutputStream().flush()
    }

    private fun proxyTls(client: Socket, clientInput: InputStream, internalTlsPort: Int) {
        Socket("127.0.0.1", internalTlsPort).use { upstream ->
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

    private fun InputStream.readHttpLine(): String {
        val bytes = mutableListOf<Byte>()
        while (bytes.size <= MAX_HEADER_BYTES) {
            val value = read()
            if (value < 0) break
            if (value == '\n'.code) break
            if (value != '\r'.code) bytes.add(value.toByte())
        }
        return bytes.toByteArray().decodeToString()
    }

    companion object {
        private const val INITIAL_BYTES = 8
        private const val SOCKET_TIMEOUT_MS = 3000
        private const val MAX_HEADER_BYTES = 16 * 1024
        private val HTTP_METHOD_PREFIXES = listOf("GET ", "POST ", "HEAD ", "PUT ", "DELETE ", "OPTIONS ", "PATCH ")
    }
}

internal fun buildHttpRedirectLocation(
    hostHeader: String,
    localHost: String,
    httpPort: Int,
    target: String,
): String {
    val host = hostHeader.hostWithoutPort().ifBlank { localHost.ifBlank { "127.0.0.1" } }
    val pathAndQuery = target.toPathAndQuery()
    return "http://${NetworkHostUtils.combineHostPort(host, httpPort)}$pathAndQuery"
}

private fun String.hostWithoutPort(): String {
    val trimmed = trim()
    if (trimmed.startsWith("[")) {
        return trimmed.substringAfter("[").substringBefore("]")
    }
    return trimmed.substringBefore(':')
}

private fun String.toPathAndQuery(): String {
    if (isBlank()) return "/"
    if (startsWith("/")) return this
    return runCatching {
        val uri = URI(this)
        buildString {
            append(uri.rawPath?.takeIf { item -> item.isNotBlank() } ?: "/")
            if (!uri.rawQuery.isNullOrBlank()) append('?').append(uri.rawQuery)
        }
    }.getOrDefault("/")
}
