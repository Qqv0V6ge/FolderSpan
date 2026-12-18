package com.folderspan.ui.screen.plugin

import com.folderspan.service.mcp.file.FileRangeResult
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.Foundation.NSLock
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault
import platform.posix.AF_INET
import platform.posix.EAGAIN
import platform.posix.EINTR
import platform.posix.EWOULDBLOCK
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.SHUT_RDWR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_NOSIGPIPE
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_SNDTIMEO
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.timeval
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val LOOPBACK_HOST = "127.0.0.1"
private const val LOOPBACK_NETWORK_ORDER = 0x0100007Fu // 127.0.0.1 on little-endian iOS targets.
private const val MAX_CLIENTS = 8
private const val MAX_HEADER_BYTES = 8192
private const val RANGE_CHUNK_BYTES = 256 * 1024

@OptIn(ExperimentalForeignApi::class)
internal class IosVideoPreviewLoopback private constructor(
    private val listener: Int,
    port: Int,
    private val route: String,
    private val size: Long,
    private val mimeType: String,
    private val readRange: suspend (Long, Int) -> FileRangeResult,
) : AutoCloseable {
    private val authority = "$LOOPBACK_HOST:$port"
    val address = "http://$authority$route"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val socketLock = NSLock()
    private val clients = mutableSetOf<Int>()
    private var stopping = false

    init {
        scope.launch { acceptClients() }.invokeOnCompletion {
            close()
            close(listener)
        }
    }

    override fun close() {
        socketLock.locked {
            if (stopping) return
            stopping = true
            // Wake blocked I/O without closing descriptors still owned by the other threads.
            shutdown(listener, SHUT_RDWR)
            clients.forEach { shutdown(it, SHUT_RDWR) }
        }
        scope.cancel()
    }

    private suspend fun acceptClients() = memScoped {
        val event = alloc<pollfd>()
        event.fd = listener
        event.events = POLLIN.convert()
        val context = currentCoroutineContext()
        while (context.isActive) {
            val ready = poll(event.ptr, 1.convert(), 200)
            if (ready < 0 && errno != EINTR) break
            if (ready <= 0) continue
            if (event.revents.toInt() and POLLIN == 0) break
            val fd = accept(listener, null, null)
            if (fd < 0) {
                val error = errno
                if (error == EINTR || error == EAGAIN || error == EWOULDBLOCK) continue
                break
            }
            if (!socketLock.locked { !stopping && clients.size < MAX_CLIENTS && clients.add(fd) }) {
                close(fd)
                continue
            }
            scope.launch {
                try {
                    if (configureClient(fd)) serve(fd)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Close partial responses without publishing the source or request.
                }
            }.invokeOnCompletion {
                socketLock.locked {
                    clients.remove(fd)
                    close(fd)
                }
            }
        }
    }

    private suspend fun serve(fd: Int) {
        val header = receiveHeader(fd) ?: return
        val lines = header.split("\r\n")
        val request = lines.first().split(' ')
        if (request.size != 3 || request[2] !in setOf("HTTP/1.0", "HTTP/1.1")) return
        var host: String? = null
        var range: String? = null
        for (line in lines.drop(1)) {
            val separator = line.indexOf(':')
            if (separator <= 0 || line.first().isWhitespace()) return
            val name = line.substring(0, separator)
            val value = line.substring(separator + 1).trim()
            if (name.equals("Host", ignoreCase = true)) {
                if (host != null) return
                host = value
            } else if (name.equals("Range", ignoreCase = true)) {
                range = if (range == null) value else "," // Reject duplicate range fields like a multi-range request.
            }
        }
        val context = currentCoroutineContext()
        context.ensureActive()
        val validHost = host == authority || (host == null && request[2] == "HTTP/1.0")
        if (request[1] != route || !validHost) {
            sendAll(fd, responseHead("404 Not Found", 0))
            return
        }
        val method = request[0]
        if (method != "HEAD" && method != "GET") {
            sendAll(fd, responseHead("405 Method Not Allowed", 0, "Allow: HEAD, GET\r\n"))
            return
        }
        val plan = planVideoPreviewRange(range, size)
        val status = when (plan.statusCode) {
            206 -> "206 Partial Content"
            416 -> "416 Range Not Satisfiable"
            else -> "200 OK"
        }
        val headers = buildString {
            append("Accept-Ranges: bytes\r\n")
            if (plan.statusCode != 416) append("Content-Type: $mimeType\r\n")
            plan.contentRange?.let { append("Content-Range: $it\r\n") }
        }
        if (!sendAll(fd, responseHead(status, plan.length, headers)) || method == "HEAD") return
        var offset = plan.offset
        var remaining = plan.length
        while (remaining > 0) {
            context.ensureActive()
            val length = minOf(remaining, RANGE_CHUNK_BYTES.toLong()).toInt()
            val rangeResult = readRange(offset, length)
            val bytes = rangeResult.bytes
            if (rangeResult.offset != offset || rangeResult.totalSize != size || bytes.size !in 1..length) return
            context.ensureActive()
            if (!sendAll(fd, bytes)) return
            offset += bytes.size
            remaining -= bytes.size
        }
    }

    companion object {
        fun open(size: Long, format: com.folderspan.plugin.PluginVideoPreviewFormat? = null, readRange: suspend (Long, Int) -> FileRangeResult): IosVideoPreviewLoopback? = memScoped {
            if (size < 0L) return null
            val token = ByteArray(32)
            val generated = token.usePinned { SecRandomCopyBytes(kSecRandomDefault, token.size.convert(), it.addressOf(0)) }
            if (generated != errSecSuccess) return null
            val route = "/${token.toHexString()}/video.${format?.suffix ?: "mp4"}"
            val fd = socket(AF_INET, SOCK_STREAM, 0)
            if (fd < 0) return null
            val local = alloc<sockaddr_in>()
            val localLength = alloc<socklen_tVar>()
            localLength.value = sizeOf<sockaddr_in>().convert()
            local.sin_len = localLength.value.convert()
            local.sin_family = AF_INET.convert()
            local.sin_port = 0u
            local.sin_addr.s_addr = LOOPBACK_NETWORK_ORDER
            if (fcntl(fd, F_SETFL, O_NONBLOCK) != 0 ||
                bind(fd, local.ptr.reinterpret(), localLength.value) != 0 ||
                getsockname(fd, local.ptr.reinterpret(), localLength.ptr) != 0 ||
                local.sin_addr.s_addr != LOOPBACK_NETWORK_ORDER || local.sin_port == 0.toUShort() ||
                listen(fd, MAX_CLIENTS) != 0
            ) {
                close(fd)
                return null
            }
            val port = local.sin_port.toInt()
            IosVideoPreviewLoopback(fd, ((port and 0xFF) shl 8) or (port shr 8), route, size, format?.mimeType ?: "video/mp4", readRange)
        }
    }
}

private inline fun <T> NSLock.locked(action: () -> T): T {
    lock()
    try { return action() } finally { unlock() }
}

@OptIn(ExperimentalForeignApi::class)
private fun configureClient(fd: Int): Boolean = memScoped {
    val enabled = alloc<IntVar>().apply { value = 1 }
    val timeout = alloc<timeval>().apply { tv_sec = 3; tv_usec = 0 }
    fcntl(fd, F_SETFL, 0) == 0 &&
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, enabled.ptr, sizeOf<IntVar>().convert()) == 0 &&
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, timeout.ptr, sizeOf<timeval>().convert()) == 0 &&
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, timeout.ptr, sizeOf<timeval>().convert()) == 0
}

@OptIn(ExperimentalForeignApi::class)
private fun receiveHeader(fd: Int): String? {
    val buffer = ByteArray(MAX_HEADER_BYTES)
    val started = TimeSource.Monotonic.markNow()
    var length = 0
    while (length < buffer.size && started.elapsedNow() < 3.seconds) {
        val received = buffer.usePinned { recv(fd, it.addressOf(length), (buffer.size - length).convert(), 0) }.toInt()
        if (received < 0 && errno == EINTR) continue
        if (received <= 0) return null
        for (index in maxOf(0, length - 3)..(length + received - 4)) {
            if (buffer[index] == 13.toByte() && buffer[index + 1] == 10.toByte() &&
                buffer[index + 2] == 13.toByte() && buffer[index + 3] == 10.toByte()
            ) return buffer.decodeToString(endIndex = index)
        }
        length += received
    }
    return null
}

@OptIn(ExperimentalForeignApi::class)
private fun sendAll(fd: Int, data: ByteArray): Boolean = data.usePinned { buffer ->
    var sent = 0
    while (sent < data.size) {
        val count = send(fd, buffer.addressOf(sent), (data.size - sent).convert(), 0).toInt()
        if (count < 0 && errno == EINTR) continue
        if (count <= 0) return false
        sent += count
    }
    true
}

private fun responseHead(status: String, length: Long, headers: String = "") =
    ("HTTP/1.1 $status\r\nContent-Length: $length\r\nCache-Control: no-store\r\n" +
        "Cross-Origin-Resource-Policy: same-origin\r\nConnection: close\r\n$headers\r\n").encodeToByteArray()
