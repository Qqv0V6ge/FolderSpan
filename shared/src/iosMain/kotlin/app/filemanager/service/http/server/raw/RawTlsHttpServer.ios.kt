package app.filemanager.service.http.server.raw

import app.filemanager.routes.*
import app.filemanager.service.http.tls.DeviceTlsIdentity
import app.filemanager.service.http.transfer.HttpTransferRuntimeTuning
import app.filemanager.utils.LogKit
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import platform.openssl.SSL
import platform.openssl.SSL_CTX
import platform.openssl.SSL_accept
import platform.openssl.SSL_free
import platform.openssl.SSL_new
import platform.openssl.SSL_read
import platform.openssl.SSL_set_fd
import platform.openssl.SSL_write
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.EOF
import platform.posix.IPPROTO_TCP
import platform.posix.NI_MAXHOST
import platform.posix.NI_NUMERICHOST
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_RCVBUF
import platform.posix.SO_REUSEADDR
import platform.posix.SO_SNDBUF
import platform.posix.TCP_NODELAY
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.errno
import platform.posix.getnameinfo
import platform.posix.listen
import platform.posix.memset
import platform.posix.setsockopt
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6
import platform.posix.socklen_t
import platform.posix.socklen_tVar
import platform.posix.socket
import platform.posix.strerror
import kotlin.coroutines.coroutineContext

@OptIn(ExperimentalForeignApi::class)
class RawTlsHttpServer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dispatcher = RawHttpApiDispatcher()
    private val clientSemaphore = Semaphore(MAX_CONCURRENT_CLIENTS)
    private var serverFd: Int = INVALID_FD
    private var acceptJob: kotlinx.coroutines.Job? = null
    private var serverContext: DeviceTlsIdentity.ServerContext? = null

    fun start(port: Int) {
        if (acceptJob?.isActive == true || serverFd >= 0) {
            LogKit.i("iOS Raw TLS 文件共享服务已在运行，跳过重复启动")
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
                LogKit.i("iOS Raw TLS 文件共享服务开始监听: $port")
                while (isActive) {
                    val client = withContext(Dispatchers.Default) { acceptClient(fd) }
                    if (client.fd < 0) {
                        if (isActive) throw posixException("接受客户端连接失败")
                        break
                    }
                    if (!clientSemaphore.tryAcquire()) {
                        LogKit.w("iOS Raw TLS HTTP 连接数已达上限，拒绝新连接")
                        close(client.fd)
                        continue
                    }
                    launch {
                        try {
                            handleClient(context.pointer, client.fd, client.remoteHost)
                        } finally {
                            clientSemaphore.release()
                        }
                    }
                }
            } catch (_: CancellationException) {
                throw CancellationException("iOS Raw TLS 文件共享服务已停止")
            } catch (error: Throwable) {
                if (isActive) {
                    LogKit.e("iOS Raw TLS 文件共享服务 accept 异常: ${error.message}", error)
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
        acceptJob?.cancelAndJoin()
        acceptJob = null
        serverContext?.close()
        serverContext = null
    }

    fun isRunning(): Boolean = serverFd >= 0 && acceptJob?.isActive == true

    private suspend fun handleClient(ctx: CPointer<SSL_CTX>, clientFd: Int, remoteHost: String?) {
        val ssl = SSL_new(ctx)
        if (ssl == null) {
            close(clientFd)
            return
        }
        try {
            if (SSL_set_fd(ssl, clientFd) != 1 || SSL_accept(ssl) != 1) {
                return
            }
            while (coroutineContext.isActive) {
                val request = try {
                    parseRequest(ssl, remoteHost)
                } catch (_: RawTlsEofException) {
                    break
                }
                var keepAlive = request.shouldKeepAliveConnection()
                val response = dispatcher.dispatch(request)
                if (keepAlive) {
                    keepAlive = request.discardUnreadBody()
                }
                writeResponse(ssl, response, keepAlive)
                if (!keepAlive) break
            }
        } catch (error: Throwable) {
            if (!error.isExpectedClientDisconnect()) {
                LogKit.e("iOS Raw TLS HTTP 请求处理异常: ${error.message}", error)
                runCatching {
                    writeResponse(
                        ssl,
                        RawHttpResponse.bytes(500, body = byteArrayOf()),
                        keepAlive = false
                    )
                }
            }
        } finally {
            SSL_free(ssl)
            close(clientFd)
        }
    }

    private fun parseRequest(ssl: CPointer<SSL>, remoteHost: String?): RawHttpRequest {
        val requestLine = readHttpLine(ssl).takeIf { item -> item.isNotBlank() }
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
            val line = readHttpLine(ssl)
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
        val isChunked = "chunked" in transferEncodings
        val maxRequestBodyBytes = if (path == RAW_WRITE_BYTES_PATH) {
            MAX_REQUEST_BODY_BYTES
        } else {
            bufferedRequestBodyLimitBytes()
        }
        if (contentLength < 0L || contentLength > maxRequestBodyBytes) {
            throw IllegalArgumentException("请求体过大")
        }
        val bodyReader = if (path == RAW_WRITE_BYTES_PATH && contentLength > 0L) {
            SslRawHttpRequestBodyReader(ssl, contentLength)
        } else {
            null
        }
        val body = when {
            isChunked -> readChunkedBody(ssl, maxRequestBodyBytes)
            contentLength == 0L || bodyReader != null -> byteArrayOf()
            else -> readExact(ssl, contentLength.toInt())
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
        val fd = accept(serverFd, address.ptr.reinterpret<sockaddr>(), addressLength.ptr)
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

    private suspend fun writeResponse(ssl: CPointer<SSL>, response: RawHttpResponse, keepAlive: Boolean) {
        val headers = linkedMapOf<String, String>()
        headers.putAll(response.headers)
        if (!headers.containsKey("Connection")) {
            headers["Connection"] = if (keepAlive) "keep-alive" else "close"
        }
        when (val body = response.body) {
            is RawHttpBody.Bytes -> {
                headers["Content-Length"] = body.bytes.size.toString()
                writeStatusAndHeaders(ssl, response, headers)
                sslWriteFully(ssl, body.bytes, 0, body.bytes.size)
            }

            is RawHttpBody.Stream -> {
                val contentLength = body.contentLength
                val writer = if (contentLength == null) {
                    headers["Transfer-Encoding"] = "chunked"
                    writeStatusAndHeaders(ssl, response, headers)
                    ChunkedSslOutputWriter(ssl)
                } else {
                    headers["Content-Length"] = contentLength.toString()
                    writeStatusAndHeaders(ssl, response, headers)
                    FixedSslOutputWriter(ssl)
                }
                body.writer.invoke(writer)
                if (writer is ChunkedSslOutputWriter) writer.finish()
                writer.flush()
            }
        }
    }

    private fun writeStatusAndHeaders(
        ssl: CPointer<SSL>,
        response: RawHttpResponse,
        headers: Map<String, String>,
    ) {
        sslWriteAscii(ssl, "HTTP/1.1 ${response.statusCode} ${response.reasonPhrase}\r\n")
        headers.forEach { (name, value) ->
            sslWriteAscii(ssl, "$name: $value\r\n")
        }
        sslWriteAscii(ssl, "\r\n")
    }

    private class FixedSslOutputWriter(private val ssl: CPointer<SSL>) : RawHttpResponseBodyWriter {
        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
            sslWriteFully(ssl, bytes, offset, length)
        }

        override suspend fun flush() = Unit
    }

    private class ChunkedSslOutputWriter(private val ssl: CPointer<SSL>) : RawHttpResponseBodyWriter {
        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            sslWriteAscii(ssl, length.toString(16))
            sslWriteAscii(ssl, "\r\n")
            sslWriteFully(ssl, bytes, offset, length)
            sslWriteAscii(ssl, "\r\n")
        }

        override suspend fun flush() = Unit

        fun finish() {
            sslWriteAscii(ssl, "0\r\n\r\n")
        }
    }

    private class SslRawHttpRequestBodyReader(
        private val ssl: CPointer<SSL>,
        override val contentLength: Long,
    ) : RawHttpRequestBodyReader {
        override var remainingBytes: Long = contentLength
            private set

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length <= 0) return 0
            if (remainingBytes <= 0L) return EOF
            val readLength = minOf(length.toLong(), remainingBytes).toInt()
            val read = sslRead(ssl, buffer, offset, readLength)
            if (read > 0) remainingBytes -= read.toLong()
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
                if (read < 0) throw RawTlsEofException("请求体不完整")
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
            if (bind(fd, address.ptr.reinterpret<sockaddr>(), sizeOf<sockaddr_in>().convert()) != 0) {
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

    private fun readHttpLine(ssl: CPointer<SSL>): String {
        val bytes = mutableListOf<Byte>()
        val one = ByteArray(1)
        while (true) {
            val read = sslRead(ssl, one, 0, 1)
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

    private fun readExact(ssl: CPointer<SSL>, length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = sslRead(ssl, result, offset, length - offset)
            if (read < 0) throw RawTlsEofException("请求体不完整")
            offset += read
        }
        return result
    }

    private fun readChunkedBody(ssl: CPointer<SSL>, maxBodyBytes: Long): ByteArray {
        val chunks = mutableListOf<ByteArray>()
        var totalBytes = 0L
        while (true) {
            val sizeLine = readHttpLine(ssl)
            val chunkSize = sizeLine
                .substringBefore(";")
                .trim()
                .toLongOrNull(16)
                ?: throw IllegalArgumentException("无效的 chunked 请求体")
            if (chunkSize < 0L) throw IllegalArgumentException("无效的 chunked 请求体")
            if (chunkSize == 0L) {
                while (readHttpLine(ssl).isNotEmpty()) {
                    // 丢弃 trailer headers。
                }
                break
            }
            totalBytes += chunkSize
            if (totalBytes > maxBodyBytes || chunkSize > Int.MAX_VALUE) {
                throw IllegalArgumentException("请求体过大")
            }
            chunks.add(readExact(ssl, chunkSize.toInt()))
            val terminator = readHttpLine(ssl)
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
            val message = current.message.orEmpty().lowercase()
            if (
                current is RawTlsEofException ||
                message.contains("connection reset") ||
                message.contains("broken pipe") ||
                message.contains("socket closed") ||
                message.contains("close_notify") ||
                message.contains("连接已关闭")
            ) {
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
        private const val MAX_CONCURRENT_CLIENTS = 64
        private const val MAX_HEADER_LINE_BYTES = 16 * 1024
        private const val MAX_HEADER_COUNT = 96
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_REQUEST_BODY_BYTES = 128L * 1024L * 1024L
        private const val MAX_BUFFERED_REQUEST_BODY_BYTES = 8 * 1024 * 1024
        private const val REQUEST_BODY_DISCARD_BUFFER_BYTES = 64 * 1024
        private const val RAW_WRITE_BYTES_PATH = "/api/files/write-bytes"
        private const val SOCKET_BUFFER_BYTES = 4 * 1024 * 1024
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
private fun sslWriteAscii(ssl: CPointer<SSL>, value: String) {
    val bytes = value.encodeToByteArray()
    sslWriteFully(ssl, bytes, 0, bytes.size)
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
