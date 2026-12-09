package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginVideoPreviewFormat
import com.folderspan.plugin.PluginVideoPreviewRequest
import com.folderspan.service.mcp.file.FileRangeResult
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

internal suspend fun openJvmPreviewLoopback(request: PluginVideoPreviewRequest): PluginVideoPreviewSource? =
    openJvmPreviewLoopback(request.size, request::readRange, request::awaitClosed,
        format = jvmPreviewFormatHint(request.format, System.getProperty("os.name")))

// Native source resolvers may reject an opaque byte stream without a format hint.
internal fun jvmPreviewFormatHint(format: PluginVideoPreviewFormat?, osName: String): PluginVideoPreviewFormat? =
    format?.takeIf { osName.startsWith("Mac", ignoreCase = true) || osName.startsWith("Windows", ignoreCase = true) }

internal suspend fun openJvmPreviewLoopback(
    size: Long,
    readRange: suspend (Long, Int) -> FileRangeResult,
    awaitClosed: suspend () -> Unit,
    format: PluginVideoPreviewFormat? = null,
): PluginVideoPreviewSource? {
    currentCoroutineContext().ensureActive()
    if (size < 0L) return null
    val listener = try {
        ServerSocketChannel.open()
    } catch (_: IOException) {
        return null
    }
    val address = try {
        listener.bind(InetSocketAddress("127.0.0.1", 0), MAX_VIDEO_CLIENTS)
        "127.0.0.1:${(listener.localAddress as InetSocketAddress).port}"
    } catch (_: IOException) {
        runCatching { listener.close() }
        return null
    }
    val path = "/${UUID.randomUUID()}" + (format?.let { "/video.${it.suffix}" } ?: "")
    val contentType = format?.mimeType ?: "application/octet-stream"
    val origin = "http://$address"
    // An uncaught gateway failure may include a physical path or the capability URL.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
    val clients = mutableSetOf<Socket>()
    fun close() {
        synchronized(clients) {
            runCatching { listener.close() }
            clients.forEach { runCatching { it.close() } }
            clients.clear()
        }
        scope.cancel()
    }

    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitClosed()
        } finally {
            close()
        }
    }
    if (!listener.isOpen) return null
    scope.launch {
        try {
            while (listener.isOpen) {
                val client = listener.accept().socket()
                val accepted = synchronized(clients) {
                    listener.isOpen && clients.size < MAX_VIDEO_CLIENTS && clients.add(client)
                }
                if (!accepted) {
                    runCatching { client.close() }
                    continue
                }
                launch {
                    try {
                        serveVideoPreview(client, address, origin, path, size, contentType, readRange)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // A failed transfer must not close the listener for other seeks.
                    } finally {
                        runCatching { client.close() }
                        synchronized(clients) { clients.remove(client) }
                    }
                }
            }
        } catch (_: IOException) {
            // A revoked source closes the accept socket to wake it immediately.
        } finally {
            close()
        }
    }
    // Presenter owns player stop on the UI thread when its request closes.
    return PluginVideoPreviewSource(origin + path, bindStop = {}, release = ::close)
}

private suspend fun serveVideoPreview(
    client: Socket,
    host: String,
    origin: String,
    path: String,
    size: Long,
    contentType: String,
    readRange: suspend (Long, Int) -> FileRangeResult,
) {
    if (!client.inetAddress.isLoopbackAddress) return
    val request = client.readVideoRequest() ?: return
    val headers = request.headers
    val range = when {
        headers["host"] != host ||
            headers["origin"]?.let { it != origin } == true ||
            headers["referer"]?.let { !it.startsWith("$origin/") } == true ||
            headers["sec-fetch-site"]?.let { it != "same-origin" } == true -> VideoPreviewRange(403, 0L, 0L)
        request.path != path -> VideoPreviewRange(404, 0L, 0L)
        request.method != "GET" && request.method != "HEAD" -> VideoPreviewRange(405, 0L, 0L)
        "transfer-encoding" in headers || headers["content-length"]?.let { it != "0" } == true ->
            VideoPreviewRange(400, 0L, 0L)
        else -> planVideoPreviewRange(headers["range"], size)
    }
    val reason = when (range.statusCode) {
        200 -> "OK"
        206 -> "Partial Content"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        else -> "Range Not Satisfiable"
    }
    val response = buildString {
        append("HTTP/1.1 ${range.statusCode} $reason\r\n")
        append("Content-Length: ${range.length}\r\nAccept-Ranges: bytes\r\nContent-Type: $contentType\r\n")
        append("Connection: close\r\nCache-Control: no-store\r\nCross-Origin-Resource-Policy: same-origin\r\n")
        append("X-Content-Type-Options: nosniff\r\n")
        range.contentRange?.let { append("Content-Range: $it\r\n") }
        if (range.statusCode == 405) append("Allow: GET, HEAD\r\n")
        append("\r\n")
    }
    val output = Channels.newOutputStream(client.channel)
    suspend fun write(bytes: ByteArray) = withTimeout(VIDEO_IO_TIMEOUT_MS) {
        runInterruptible(Dispatchers.IO) { output.write(bytes) }
    }
    write(response.encodeToByteArray())
    if (request.method == "HEAD") return
    var offset = range.offset
    var remaining = range.length
    while (remaining > 0L) {
        val length = minOf(VIDEO_RANGE_BLOCK_BYTES.toLong(), remaining).toInt()
        val data = withTimeout(VIDEO_IO_TIMEOUT_MS) { readRange(offset, length) }
        if (data.offset != offset || data.totalSize != size || data.bytes.size !in 1..length) return
        write(data.bytes)
        offset += data.bytes.size
        remaining -= data.bytes.size
    }
}

private data class VideoHttpRequest(val method: String, val path: String, val headers: Map<String, String>)

private fun Socket.readVideoRequest(): VideoHttpRequest? {
    soTimeout = VIDEO_HEADER_TIMEOUT_MS
    val started = System.nanoTime()
    val input = getInputStream().buffered()
    val bytes = ByteArray(MAX_VIDEO_HEADER_BYTES)
    for (i in bytes.indices) {
        if (System.nanoTime() - started >= VIDEO_HEADER_TIMEOUT_MS * 1_000_000L) return null
        val byte = input.read()
        if (byte < 0) return null
        bytes[i] = byte.toByte()
        if (byte != 10 || i < 3 || bytes[i - 1] != 13.toByte() ||
            bytes[i - 2] != 10.toByte() || bytes[i - 3] != 13.toByte()) continue
        val lines = String(bytes, 0, i - 3, Charsets.ISO_8859_1).split("\r\n")
        val line = lines.first().split(' ')
        if (line.size != 3 || (line[2] != "HTTP/1.1" && line[2] != "HTTP/1.0")) return null
        val headers = mutableMapOf<String, String>()
        for (header in lines.drop(1)) {
            val colon = header.indexOf(':')
            if (colon <= 0) return null
            val name = header.substring(0, colon).lowercase()
            // Media Foundation uses dotted DLNA field names on its initial range request.
            if (name.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '.' }) return null
            val value = header.substring(colon + 1)
            if (value.any { it < ' ' && it != '\t' || it == '\u007f' }) return null
            if (headers.put(name, value.trim(' ', '\t')) != null) return null
        }
        return VideoHttpRequest(line[0], line[1], headers)
    }
    return null
}

private const val MAX_VIDEO_CLIENTS = 8
private const val MAX_VIDEO_HEADER_BYTES = 8 * 1024
private const val VIDEO_HEADER_TIMEOUT_MS = 3_000
private const val VIDEO_IO_TIMEOUT_MS = 30_000L
private const val VIDEO_RANGE_BLOCK_BYTES = 1024 * 1024
