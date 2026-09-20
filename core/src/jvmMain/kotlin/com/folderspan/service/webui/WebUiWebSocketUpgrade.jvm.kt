@file:OptIn(io.ktor.utils.io.InternalAPI::class)

package com.folderspan.service.webui

import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.jvm.javaio.copyTo
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import io.ktor.websocket.ChannelOverflow
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.RawWebSocket
import io.ktor.websocket.WebSocketChannelsConfig
import io.ktor.websocket.close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64

internal class WebUiWebSocketUpgrade(private val handler: WebUiRequestHandler) {
    private val connections = Semaphore(32)

    suspend fun handle(request: LinkShareHttpRequest, socket: Socket): Boolean {
        if (request.path != WEB_UI_SESSION_PATH || !request.header("Upgrade").equals("websocket", true)) return false
        fun reject(status: Int, reason: String) {
            socket.getOutputStream().apply {
                write(("HTTP/1.1 $status $reason\r\nConnection: close\r\nContent-Length: 0\r\n" +
                    "Access-Control-Allow-Origin: *\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray(Charsets.US_ASCII))
                flush()
            }
        }
        if (!handler.allowsWebSocket(request)) {
            reject(403, "Forbidden")
            return true
        }
        val key = request.header("Sec-WebSocket-Key")
        if (request.method != "GET" || request.body.contentLength != 0L ||
            request.header("Transfer-Encoding") != null ||
            request.headers["sec-websocket-key"]?.size != 1 ||
            runCatching { Base64.getDecoder().decode(key).size }.getOrDefault(0) != 16 ||
            request.header("Connection").orEmpty().split(',').none { it.trim().equals("upgrade", true) }) {
            reject(400, "Bad Request")
            return true
        }
        if (request.header("Sec-WebSocket-Version") != "13" ||
            request.header("Sec-WebSocket-Protocol").orEmpty().split(',').none { it.trim() == WEB_UI_WEBSOCKET_PROTOCOL }) {
            reject(426, "Upgrade Required")
            return true
        }
        if (!connections.tryAcquire()) {
            reject(503, "Service Unavailable")
            return true
        }
        try {
            val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
                (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII),
            ))
            socket.getOutputStream().apply {
                write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $accept\r\nSec-WebSocket-Protocol: $WEB_UI_WEBSOCKET_PROTOCOL\r\n\r\n")
                    .toByteArray(Charsets.US_ASCII))
                flush()
            }
            coroutineScope {
                val input = socket.getInputStream().toByteReadChannel(coroutineContext)
                val output = ByteChannel(autoFlush = true)
                val pump = launch { output.copyTo(socket.getOutputStream()) }
                val channels = WebSocketChannelsConfig().apply {
                    // TCP can apply backpressure. A normal burst of commands and ACKs must
                    // not close a healthy peer merely because the reader ran first.
                    incoming = bounded(4, ChannelOverflow.SUSPEND)
                    outgoing = bounded(WEB_UI_MAX_PENDING_COMMANDS, ChannelOverflow.SUSPEND)
                }
                val raw = RawWebSocket(input, output, 4_096, false, coroutineContext, channels)
                val session = DefaultWebSocketSession(raw, 15_000, 15_000, channels)
                session.start()
                try {
                    handler.webSocket(session)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Invalid, closed and overloaded connections affect only this client.
                } finally {
                    withContext(NonCancellable) {
                        withTimeoutOrNull(1_000) { session.close(CloseReason(CloseReason.Codes.NORMAL, "session closed")) }
                        session.cancel()
                        raw.cancel()
                        socket.close()
                        input.cancel(null)
                        output.cancel(null)
                        pump.cancel()
                    }
                }
            }
        } finally {
            connections.release()
        }
        return true
    }
}
