package com.folderspan.service.http.server.raw

import strings.AppStrings

import com.folderspan.routes.*
import com.folderspan.security.checkedBufferedChunkCount
import com.folderspan.service.http.crypto.HTTP_ENCRYPTED_PAYLOAD_HEADER
import com.folderspan.service.http.crypto.HTTP_ENCRYPTED_PAYLOAD_VERSION
import com.folderspan.service.http.tls.DeviceTlsIdentity
import com.folderspan.service.operation.HttpTransferRuntimeTuning
import com.folderspan.utils.LogKit
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import platform.openssl.SSL
import platform.openssl.SSL_CTX
import platform.openssl.SSL_accept
import platform.openssl.SSL_free
import platform.openssl.SSL_new
import platform.openssl.SSL_read
import platform.openssl.SSL_set_fd
import platform.openssl.SSL_write
import platform.posix.*

@OptIn(ExperimentalForeignApi::class)
class RawTlsHttpServer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dispatcher = RawHttpApiDispatcher()
    private val clientSemaphore = Semaphore(MAX_CONCURRENT_CLIENTS)
    private val routeCapacity = RawHttpRouteCapacity(
        maxControlRequests = MAX_CONCURRENT_CONTROL_REQUESTS,
        maxDataRequests = MAX_CONCURRENT_DATA_REQUESTS,
        maxIdleDataKeepAliveConnections = MAX_IDLE_DATA_KEEP_ALIVE_CONNECTIONS,
    )
    private var serverFd: Int = INVALID_FD
    private var acceptJob: Job? = null
    private var serverContext: DeviceTlsIdentity.ServerContext? = null
    private val activeClientFds = mutableSetOf<Int>()
    private val activeClientFdsMutex = Mutex()

    fun start(port: Int) {
        if (acceptJob?.isActive == true || serverFd >= 0) {
            LogKit.i(AppStrings.ui_ios_raw_tls_file_sharing_service_already_running_skip)
            return
        }
        val context = DeviceTlsIdentity.createServerContext()
        val fd = try {
            createListeningSocket(port)
        } catch (error: Throwable) {
            context.close()
            throw error
        }
        serverContext = context
        serverFd = fd
        acceptJob = scope.launch {
            try {
                LogKit.i(AppStrings.ui_ios_raw_tls_file_sharing_service_starts_listening_arg0.format(arg0 = (port).toString()))
                while (isActive) {
                    val client = withContext(Dispatchers.Default) { acceptClient(fd) }
                    if (client.fd < 0) {
                        if (isActive) throw posixException("接受客户端连接失败")
                        break
                    }
                    if (!clientSemaphore.tryAcquire()) {
                        LogKit.w(AppStrings.ui_number_ios_raw_tls_connections_has_reached_upper_limit)
                        close(client.fd)
                        continue
                    }
                    trackClientFd(client.fd)
                    launch {
                        try {
                            handleClient(context.pointer, client.fd, client.remoteHost)
                        } finally {
                            untrackClientFd(client.fd)
                            clientSemaphore.release()
                        }
                    }
                }
            } catch (_: CancellationException) {
                throw CancellationException("iOS Raw TLS 文件共享服务已停止")
            } catch (error: Throwable) {
                if (isActive) {
                    LogKit.e(AppStrings.ui_ios_raw_tls_file_sharing_service_accept_exception_arg0.format(arg0 = (error.message).toString()), error)
                }
            } finally {
                closeServerSocket(fd, context)
            }
        }
    }

    suspend fun stop() {
        val fd = serverFd
        serverFd = INVALID_FD
        if (fd >= 0) close(fd)
        closeActiveClientFds()
        acceptJob?.cancelAndJoin()
        acceptJob = null
        closeActiveClientFds()
        serverContext?.close()
        serverContext = null
    }

    fun isRunning(): Boolean = serverFd >= 0 && acceptJob?.isActive == true

    private suspend fun trackClientFd(fd: Int) {
        activeClientFdsMutex.withLock { activeClientFds += fd }
    }

    private suspend fun untrackClientFd(fd: Int) {
        activeClientFdsMutex.withLock { activeClientFds -= fd }
    }

    private suspend fun closeActiveClientFds() {
        val fds = activeClientFdsMutex.withLock {
            activeClientFds.toList().also { activeClientFds.clear() }
        }
        fds.forEach { fd -> close(fd) }
    }

    private suspend fun handleClient(ctx: CPointer<SSL_CTX>, clientFd: Int, remoteHost: String?) {
        val ssl = SSL_new(ctx)
        if (ssl == null) {
            close(clientFd)
            return
        }
        var connection: RawHttpConnection? = null
        var idleDataKeepAlivePermit: RawHttpCapacityPermit? = null
        val deadlineJob = scope.launch {
            delay(CONNECTION_DEADLINE_MS)
            shutdown(clientFd, SHUT_RDWR)
        }
        try {
            if (SSL_set_fd(ssl, clientFd) != 1 || SSL_accept(ssl) != 1) {
                return
            }
            val activeConnection = SslRawHttpConnection(ssl)
            connection = activeConnection
            while (currentCoroutineContext().isActive) {
                val request = try {
                    parseRequest(activeConnection, remoteHost)
                } catch (_: RawTlsEofException) {
                    break
                }
                idleDataKeepAlivePermit?.release()
                idleDataKeepAlivePermit = null
                var keepAlive = request.shouldKeepAliveConnection()
                val routeClass = request.routeClass()
                val admitted = routeCapacity.withAdmittedRequestOrNull(routeClass) {
                    val response = dispatcher.dispatch(request)
                    if (keepAlive) {
                        keepAlive = request.discardUnreadBody()
                    }
                    if (keepAlive && routeClass == RawHttpRouteClass.Data) {
                        val permit = routeCapacity.tryAcquireIdleDataKeepAlive()
                        if (permit == null) {
                            keepAlive = false
                        } else {
                            idleDataKeepAlivePermit = permit
                        }
                    }
                    writeResponse(activeConnection, response, keepAlive)
                    true
                } ?: false
                if (!admitted) {
                    keepAlive = false
                    writeResponse(activeConnection, RawHttpResponse.bytes(503, body = byteArrayOf()), keepAlive = false)
                }
                if (!keepAlive) break
            }
        } catch (error: Throwable) {
            if (!error.isExpectedClientDisconnect()) {
                LogKit.e(AppStrings.ui_ios_raw_http_tls_request_processing_exception_arg0.format(arg0 = (error.message).toString()), error)
                runCatching {
                    connection?.let { activeConnection ->
                        writeResponse(
                            activeConnection,
                            RawHttpResponse.bytes(500, body = byteArrayOf()),
                            keepAlive = false
                        )
                    }
                }
            }
        } finally {
            deadlineJob.cancel()
            idleDataKeepAlivePermit?.release()
            SSL_free(ssl)
            close(clientFd)
        }
    }

    private fun parseRequest(connection: RawHttpConnection, remoteHost: String?): RawHttpRequest {
        val requestLine = readHttpLine(connection).takeIf { item -> item.isNotBlank() }
            ?: throw RawTlsEofException("请求行为空")
        val requestParts = requestLine.split(" ")
        if (requestParts.size < 2) throw IllegalArgumentException("HTTP 请求行无效")
        val method = requestParts[0].trim()
        val target = requestParts[1].trim()
        val protocolVersion = requestParts.getOrNull(2)?.trim().orEmpty().ifBlank { "HTTP/1.0" }
        val path = target.substringBefore("?").ifBlank { "/" }
        val queryParameters = parseQuery(target.substringAfter("?", ""))
        val headers = linkedMapOf<String, String>()
        var headerCount = 0
        var headerBytes = 0
        while (true) {
            val line = readHttpLine(connection)
            if (line.isEmpty()) break
            headerCount++
            headerBytes += line.encodeToByteArray().size
            if (headerCount > MAX_HEADER_COUNT || headerBytes > MAX_HEADER_BYTES) {
                throw IllegalArgumentException("HTTP header 过多")
            }
            val separator = line.indexOf(':')
            if (separator <= 0) continue
            val name = line.substring(0, separator).trim().lowercase()
            val value = line.substring(separator + 1).trim()
            headers[name] = value
        }
        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
        val transferEncodings = headers["transfer-encoding"]
            ?.split(",")
            ?.map { item -> item.trim().lowercase() }
            .orEmpty()
        if (transferEncodings.any { item -> item != "chunked" }) {
            throw IllegalArgumentException("不支持的 Transfer-Encoding")
        }
        val isChunked = "chunked" in transferEncodings
        if (isChunked && "content-length" in headers) {
            throw IllegalArgumentException("请求体 framing 冲突")
        }
        val maxRequestBodyBytes = minOf(
            rawHttpRequestBodyLimitBytes(path),
            if (shouldUseLargeRawHttpRequestBodyLimit(path)) {
                MAX_REQUEST_BODY_BYTES
            } else {
                bufferedRequestBodyLimitBytes()
            },
        )
        val maxBufferedBodyBytes = minOf(
            maxRequestBodyBytes,
            rawHttpChunkedBodyLimitBytes(path),
            bufferedRequestBodyLimitBytes(),
        )
        if (contentLength !in 0L..maxRequestBodyBytes) {
            throw IllegalArgumentException("请求体过大")
        }
        val isEncryptedPayload = headers[HTTP_ENCRYPTED_PAYLOAD_HEADER.lowercase()] == HTTP_ENCRYPTED_PAYLOAD_VERSION
        val bodyReader = if (shouldStreamRawHttpRequestBody(path, contentLength, isChunked)) {
            ConnectionRawHttpRequestBodyReader(connection, contentLength)
        } else {
            null
        }
        val body = when {
            isChunked -> readChunkedBody(connection, maxBufferedBodyBytes)
            contentLength == 0L || bodyReader != null -> byteArrayOf()
            else -> readExact(connection, contentLength.toInt())
        }
        return RawHttpRequest(
            method = method,
            path = path,
            protocolVersion = protocolVersion,
            queryParameters = queryParameters,
            headers = headers,
            body = body,
            bodyReader = bodyReader,
            remoteHost = remoteHost,
        )
    }

    private fun acceptClient(serverFd: Int): AcceptedClient = memScoped {
        val address = alloc<sockaddr_in6>()
        val addressLength = alloc<socklen_tVar>()
        addressLength.value = sizeOf<sockaddr_in6>().convert()
        memset(address.ptr, 0, sizeOf<sockaddr_in6>().convert())
        val fd = accept(serverFd, address.ptr.reinterpret(), addressLength.ptr)
        if (fd < 0) {
            return@memScoped AcceptedClient(fd, null)
        }
        configureClientSocket(fd)
        AcceptedClient(
            fd = fd,
            remoteHost = numericHost(address.ptr.reinterpret(), addressLength.value)
        )
    }

    private fun configureClientSocket(fd: Int) = memScoped {
        val one = alloc<IntVar>()
        one.value = 1
        setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, one.ptr, sizeOf<IntVar>().convert())

        val bufferSize = alloc<IntVar>()
        bufferSize.value = SOCKET_BUFFER_BYTES
        setsockopt(fd, SOL_SOCKET, SO_SNDBUF, bufferSize.ptr, sizeOf<IntVar>().convert())
        setsockopt(fd, SOL_SOCKET, SO_RCVBUF, bufferSize.ptr, sizeOf<IntVar>().convert())

        val timeout = alloc<timeval>()
        timeout.tv_sec = (IDLE_READ_TIMEOUT_MS / 1_000L).convert()
        timeout.tv_usec = ((IDLE_READ_TIMEOUT_MS % 1_000L) * 1_000L).convert()
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, timeout.ptr, sizeOf<timeval>().convert())
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, timeout.ptr, sizeOf<timeval>().convert())
    }

    private fun numericHost(address: CPointer<sockaddr>, addressLength: socklen_t): String? = memScoped {
        val family = address.pointed.sa_family.toInt()
        if (family != AF_INET && family != AF_INET6) return@memScoped null
        val host = allocArray<ByteVar>(NI_MAXHOST)
        val result = getnameinfo(
            address,
            addressLength,
            host,
            NI_MAXHOST.convert(),
            null,
            0u,
            NI_NUMERICHOST
        )
        if (result == 0) {
            host.toKString().substringBefore("%").takeIf { item -> item.isNotBlank() }
        } else {
            null
        }
    }

    private suspend fun writeResponse(connection: RawHttpConnection, response: RawHttpResponse, keepAlive: Boolean) {
        val headers = linkedMapOf<String, String>()
        headers.putAll(response.headers)
        if (!headers.containsKey("Connection")) {
            headers["Connection"] = if (keepAlive) "keep-alive" else "close"
        }
        when (val body = response.body) {
            is RawHttpBody.Bytes -> {
                headers["Content-Length"] = body.bytes.size.toString()
                writeStatusAndHeaders(connection, response, headers)
                connection.writeFully(body.bytes, 0, body.bytes.size)
            }

            is RawHttpBody.Stream -> {
                val contentLength = body.contentLength
                val writer = if (contentLength == null) {
                    headers["Transfer-Encoding"] = "chunked"
                    writeStatusAndHeaders(connection, response, headers)
                    ChunkedConnectionOutputWriter(connection)
                } else {
                    headers["Content-Length"] = contentLength.toString()
                    writeStatusAndHeaders(connection, response, headers)
                    FixedConnectionOutputWriter(connection)
                }
                body.writer.invoke(writer)
                if (writer is ChunkedConnectionOutputWriter) writer.finish()
                writer.flush()
            }
        }
    }

    private fun writeStatusAndHeaders(
        connection: RawHttpConnection,
        response: RawHttpResponse,
        headers: Map<String, String>,
    ) {
        connection.writeAscii("HTTP/1.1 ${response.statusCode} ${response.reasonPhrase}\r\n")
        headers.forEach { (name, value) ->
            connection.writeAscii("$name: $value\r\n")
        }
        connection.writeAscii("\r\n")
    }

    private class FixedConnectionOutputWriter(private val connection: RawHttpConnection) : RawHttpResponseBodyWriter {
        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
            connection.writeFully(bytes, offset, length)
        }

        override suspend fun flush() = Unit
    }

    private class ChunkedConnectionOutputWriter(private val connection: RawHttpConnection) : RawHttpResponseBodyWriter {
        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            connection.writeAscii(length.toString(16))
            connection.writeAscii("\r\n")
            connection.writeFully(bytes, offset, length)
            connection.writeAscii("\r\n")
        }

        override suspend fun flush() = Unit

        fun finish() {
            connection.writeAscii("0\r\n\r\n")
        }
    }

    private class ConnectionRawHttpRequestBodyReader(
        private val connection: RawHttpConnection,
        override val contentLength: Long,
    ) : RawHttpRequestBodyReader {
        override var remainingBytes: Long = contentLength
            private set

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length <= 0) return 0
            if (remainingBytes <= 0L) return EOF
            val readLength = minOf(length.toLong(), remainingBytes).toInt()
            val read = connection.read(buffer, offset, readLength)
            if (read <= 0) return EOF
            remainingBytes -= read.toLong()
            return read
        }

        override suspend fun discard() {
            if (remainingBytes <= 0L) return
            val buffer = ByteArray(
                minOf(REQUEST_BODY_DISCARD_BUFFER_BYTES.toLong(), remainingBytes)
                    .coerceAtLeast(1L)
                    .toInt()
            )
            while (remainingBytes > 0L) {
                val read = read(buffer, 0, minOf(buffer.size.toLong(), remainingBytes).toInt())
                if (read <= 0) throw RawTlsEofException("请求体不完整")
            }
        }
    }

    private fun createListeningSocket(port: Int): Int = memScoped {
        val fd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP)
        if (fd < 0) throw posixException("创建监听 socket 失败")
        try {
            val one = alloc<IntVar>()
            one.value = 1
            setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, one.ptr, sizeOf<IntVar>().convert())

            val address = alloc<sockaddr_in>()
            memset(address.ptr, 0, sizeOf<sockaddr_in>().convert())
            address.sin_family = AF_INET.convert()
            address.sin_port = port.toNetworkOrderPort()
            address.sin_addr.s_addr = 0u
            if (bind(fd, address.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0) {
                throw posixException("绑定端口 $port 失败")
            }
            if (listen(fd, BACKLOG) != 0) {
                throw posixException("监听端口 $port 失败")
            }
            fd
        } catch (error: Throwable) {
            close(fd)
            throw error
        }
    }

    private fun closeServerSocket(fd: Int, context: DeviceTlsIdentity.ServerContext) {
        if (serverFd == fd) serverFd = INVALID_FD
        runCatching { close(fd) }
        if (serverContext === context) {
            serverContext = null
            context.close()
        }
    }

    private fun readHttpLine(connection: RawHttpConnection): String {
        val bytes = mutableListOf<Byte>()
        val one = ByteArray(1)
        while (true) {
            val read = connection.read(one, 0, 1)
            if (read <= 0) {
                if (bytes.isEmpty()) throw RawTlsEofException("连接已关闭")
                break
            }
            val next = one[0].toInt() and 0xFF
            if (next == '\n'.code) break
            if (next != '\r'.code) bytes.add(one[0])
            if (bytes.size > MAX_HEADER_LINE_BYTES) throw IllegalArgumentException("HTTP header 过长")
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun readExact(connection: RawHttpConnection, length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = connection.read(result, offset, length - offset)
            if (read <= 0) throw RawTlsEofException("请求体不完整")
            offset += read
        }
        return result
    }

    private fun readChunkedBody(connection: RawHttpConnection, maxBodyBytes: Long): ByteArray {
        val chunks = mutableListOf<ByteArray>()
        var totalBytes = 0L
        while (true) {
            val sizeLine = readHttpLine(connection)
            val chunkSize = sizeLine
                .substringBefore(";")
                .trim()
                .toLongOrNull(16)
                ?: throw IllegalArgumentException("无效的 chunked 请求体")
            if (chunkSize < 0L) throw IllegalArgumentException("无效的 chunked 请求体")
            if (chunkSize == 0L) {
                while (readHttpLine(connection).isNotEmpty()) {
                    // 丢弃 trailer headers。
                }
                break
            }
            totalBytes = checkedRawHttpChunkedBodySize(totalBytes, chunkSize, maxBodyBytes)
            checkedBufferedChunkCount(chunks.size)
            chunks.add(readExact(connection, chunkSize.toInt()))
            val terminator = readHttpLine(connection)
            if (terminator.isNotEmpty()) throw IllegalArgumentException("无效的 chunked 请求体")
        }
        val result = ByteArray(totalBytes.toInt())
        var offset = 0
        chunks.forEach { chunk ->
            chunk.copyInto(result, destinationOffset = offset)
            offset += chunk.size
        }
        return result
    }

    private fun bufferedRequestBodyLimitBytes(): Long {
        return HttpTransferRuntimeTuning.plan(
            maxChunkBytes = MAX_BUFFERED_REQUEST_BODY_BYTES,
            maxParallelRequests = 1,
        ).recommendedChunkBytes.toLong()
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&")
            .mapNotNull { part ->
                if (part.isBlank()) return@mapNotNull null
                val name = part.substringBefore("=")
                val value = part.substringAfter("=", "")
                decodeUrl(name) to decodeUrl(value)
            }
            .toMap()
    }

    private fun decodeUrl(value: String): String {
        if (value.isEmpty()) return value
        val bytes = mutableListOf<Byte>()
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '%' && index + 2 < value.length) {
                val hex = value.substring(index + 1, index + 3)
                val byte = hex.toIntOrNull(16)
                if (byte != null) {
                    bytes.add(byte.toByte())
                    index += 3
                    continue
                }
            }
            val text = if (char == '+') " " else char.toString()
            bytes.addAll(text.encodeToByteArray().asIterable())
            index += 1
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun Throwable.isExpectedClientDisconnect(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is RawTlsEofException || isExpectedRawTlsClientDisconnectMessage(current.message.orEmpty())) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private class RawTlsEofException(message: String) : Exception(message)

    private data class AcceptedClient(
        val fd: Int,
        val remoteHost: String?,
    )

    companion object {
        private const val INVALID_FD = -1
        private const val BACKLOG = 64
        private const val MAX_CONCURRENT_CLIENTS = 96
        private const val MAX_CONCURRENT_CONTROL_REQUESTS = 32
        private const val MAX_CONCURRENT_DATA_REQUESTS = 64
        private const val MAX_IDLE_DATA_KEEP_ALIVE_CONNECTIONS = 64
        private const val MAX_HEADER_LINE_BYTES = 16 * 1024
        private const val MAX_HEADER_COUNT = 96
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_REQUEST_BODY_BYTES = 128L * 1024L * 1024L
        private const val MAX_BUFFERED_REQUEST_BODY_BYTES = 8 * 1024 * 1024
        private const val REQUEST_BODY_DISCARD_BUFFER_BYTES = 64 * 1024
        private const val SOCKET_BUFFER_BYTES = 4 * 1024 * 1024
        private const val IDLE_READ_TIMEOUT_MS = 30_000L
        private const val CONNECTION_DEADLINE_MS = 5 * 60_000L
    }
}

private interface RawHttpConnection {
    fun read(buffer: ByteArray, offset: Int, length: Int): Int

    fun writeFully(bytes: ByteArray, offset: Int, length: Int)

    fun writeAscii(value: String) {
        val bytes = value.encodeToByteArray()
        writeFully(bytes, 0, bytes.size)
    }
}

@OptIn(ExperimentalForeignApi::class)
private class SslRawHttpConnection(private val ssl: CPointer<SSL>) : RawHttpConnection {
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return sslRead(ssl, buffer, offset, length)
    }

    override fun writeFully(bytes: ByteArray, offset: Int, length: Int) {
        sslWriteFully(ssl, bytes, offset, length)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun sslRead(ssl: CPointer<SSL>, buffer: ByteArray, offset: Int, length: Int): Int {
    if (length <= 0) return 0
    buffer.usePinned { pinned ->
        return SSL_read(ssl, pinned.addressOf(offset), length)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun sslWriteFully(ssl: CPointer<SSL>, bytes: ByteArray, offset: Int, length: Int) {
    if (length <= 0) return
    bytes.usePinned { pinned ->
        var writtenTotal = 0
        while (writtenTotal < length) {
            val written = SSL_write(ssl, pinned.addressOf(offset + writtenTotal), length - writtenTotal)
            if (written <= 0) throw Exception("TLS 写入失败")
            writtenTotal += written
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun posixException(message: String): Exception {
    val detail = strerror(errno)?.toKString() ?: "unknown"
    return Exception("$message: $detail")
}

private fun Int.toNetworkOrderPort(): UShort {
    val value = this and 0xFFFF
    val networkOrder = ((value and 0xFF) shl 8) or ((value ushr 8) and 0xFF)
    return networkOrder.toUShort()
}
