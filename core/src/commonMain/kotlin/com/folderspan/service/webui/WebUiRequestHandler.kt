package com.folderspan.service.webui

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.http.server.linkshare.LinkShareHttpHeader
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.mcp.file.DEFAULT_FILE_RANGE_BYTES
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileEndpointErrorCode
import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.MAX_FILE_RANGE_BYTES
import com.folderspan.utils.PathUtils
import io.ktor.websocket.DefaultWebSocketSession
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class WebUiRequestHandler(
    private val credentials: WebUiCredentialStore,
    private val sessions: WebUiSessionStore,
    private val securityPolicy: WebUiSecurityPolicy,
    private val facade: WebUiFacade,
    private val documentRoot: WebUiDocumentRoot,
    private val resolver: FileEndpointResolver,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val webSocketSessions = WebUiWebSocketSessions(sessions, facade)

    suspend fun stop() {
        sessions.clear()
        webSocketSessions.stop()
    }

    internal suspend fun webSocket(session: DefaultWebSocketSession) = webSocketSessions.serve(session)

    internal fun allowsWebSocket(request: LinkShareHttpRequest): Boolean =
        request.headers["host"]?.size == 1 && request.headers["origin"].orEmpty().size <= 1 &&
            securityPolicy.allows(request.header("Host"), request.header("Origin"))

    suspend fun handle(request: LinkShareHttpRequest): LinkShareHttpResponse {
        val path = request.path
        if (isManagementPath(path) && (
                request.headers["host"]?.size != 1 || request.headers["origin"].orEmpty().size > 1 ||
                    !securityPolicy.allows(request.header("Host"), request.header("Origin")))) {
            return jsonError(403, "forbidden", "request host or origin is not allowed")
        }
        if (request.method == "OPTIONS" && isManagementPath(path)) return preflight(request)
        return try { when {
            request.method == "GET" && path == WEB_UI_BOOTSTRAP_PATH -> bootstrap()
            request.method == "POST" && path == WEB_UI_LOGIN_PATH -> login(request)
            request.method == "POST" && path == WEB_UI_LOGOUT_PATH -> logout(request)
            path == WEB_UI_SESSION_PATH -> jsonError(426, "upgrade_required", "WebSocket v$WEB_UI_PROTOCOL_VERSION is required")
            path == WEB_UI_FILES_PATH -> files(request)
            request.method == "GET" || request.method == "HEAD" -> staticAsset(request)
            else -> jsonError(404, "not_found", "not found")
        } } catch (error: CancellationException) {
            throw error
        } catch (error: FileEndpointException) {
            val status = when (error.code) {
                FileEndpointErrorCode.InvalidArgument, FileEndpointErrorCode.Unsupported -> 400
                FileEndpointErrorCode.PermissionDenied -> 403
                FileEndpointErrorCode.NotFound -> 404
                FileEndpointErrorCode.NotConnected, FileEndpointErrorCode.Conflict -> 409
                else -> 500
            }
            jsonError(status, error.code.wireValue, "file endpoint request failed")
        } catch (_: IllegalArgumentException) {
            jsonError(400, "invalid_argument", "invalid request")
        } catch (_: NoSuchElementException) {
            jsonError(404, "not_found", "requested resource was not found")
        } catch (error: Exception) {
            LogKit.e("Web UI request failed", error)
            jsonError(500, "internal_error", "request failed")
        }
    }

    private fun isManagementPath(path: String): Boolean =
        path == WEB_UI_BOOTSTRAP_PATH ||
            path == WEB_UI_LOGIN_PATH ||
            path == WEB_UI_LOGOUT_PATH ||
            path == WEB_UI_SESSION_PATH ||
            path == WEB_UI_FILES_PATH

    private fun bootstrap(): LinkShareHttpResponse = LinkShareHttpResponse.text(
        text = """{"mode":"attached","protocolVersion":$WEB_UI_PROTOCOL_VERSION,"transport":"websocket","subprotocol":"$WEB_UI_WEBSOCKET_PROTOCOL"}""",
        contentType = "application/json; charset=utf-8",
        headers = securityHeaders(),
    )

    private suspend fun login(request: LinkShareHttpRequest): LinkShareHttpResponse {
        val body = readUtf8(request) ?: return jsonError(413, "payload_too_large", "request body exceeds limit")
        val parsed = runCatching { json.decodeFromString<WebUiLoginRequest>(body) }.getOrDefault(WebUiLoginRequest())
        if (!credentials.matches(parsed.secret)) {
            return jsonError(401, "unauthorized", "authentication failed")
        }
        val session = try {
            sessions.create(PathUtils.getHomePath())
        } catch (_: WebUiSessionCapacityException) {
            return jsonError(429, "capacity", "session capacity reached")
        }
        val payload = json.encodeToString(WebUiLoginResponse(ok = true, sessionToken = session.id))
        return LinkShareHttpResponse.text(
            text = payload,
            contentType = "application/json; charset=utf-8",
            headers = securityHeaders(),
        )
    }

    private suspend fun logout(request: LinkShareHttpRequest): LinkShareHttpResponse {
        val session = sessionOf(request) ?: return jsonError(401, "unauthorized", "authentication failed")
        sessions.remove(session.id)
        return LinkShareHttpResponse.text(
            text = """{"ok":true}""",
            contentType = "application/json; charset=utf-8",
            headers = securityHeaders(),
        )
    }

    private fun preflight(request: LinkShareHttpRequest): LinkShareHttpResponse {
        val methods = when (request.path) {
            WEB_UI_BOOTSTRAP_PATH -> setOf("GET")
            WEB_UI_SESSION_PATH -> setOf("GET")
            WEB_UI_LOGIN_PATH, WEB_UI_LOGOUT_PATH -> setOf("POST")
            WEB_UI_FILES_PATH -> setOf("GET", "PUT")
            else -> emptySet()
        }
        val allowedHeaders = setOf("content-type", WEB_UI_SESSION_HEADER.lowercase(), "range")
        val requestedHeaders = request.header("Access-Control-Request-Headers").orEmpty()
            .split(',').map(String::trim).filter(String::isNotBlank).map(String::lowercase)
        if (request.header("Access-Control-Request-Method") !in methods || requestedHeaders.any { it !in allowedHeaders }) {
            return jsonError(403, "forbidden", "preflight method or headers are not allowed")
        }
        return LinkShareHttpResponse.bytes(statusCode = 204, headers = securityHeaders() + listOf(
            LinkShareHttpHeader("Access-Control-Allow-Methods", methods.joinToString(", ")),
            LinkShareHttpHeader("Access-Control-Allow-Headers", allowedHeaders.joinToString(", ")),
        ))
    }

    private suspend fun files(request: LinkShareHttpRequest): LinkShareHttpResponse {
        sessionOf(request) ?: return jsonError(401, "unauthorized", "authentication failed")
        val rawPath = request.query("path").orEmpty()
        if (rawPath.isBlank()) return jsonError(400, "invalid_argument", "path is required")
        val locator = FileLocator(
            FileEndpointRef(
                protocol = FileProtocol.valueOf(requireNotNull(request.query("protocol")) { "protocol is required" }),
                sourceId = request.query("sourceId").orEmpty(),
            ),
            rawPath,
        )
        val (gateway, path) = resolver.resolve(locator)
        return when (request.method) {
            "GET" -> {
                if (!gateway.permissions.read) return jsonError(403, "permission_denied", "endpoint does not allow reading")
                streamDownload(request, gateway, path)
            }
            "PUT" -> {
                if (!gateway.permissions.write) return jsonError(403, "permission_denied", "endpoint does not allow writing")
                streamUpload(request, gateway, path)
            }
            else -> jsonError(405, "method_not_allowed", "method not allowed")
        }
    }

    private suspend fun streamDownload(
        request: LinkShareHttpRequest,
        gateway: com.folderspan.service.mcp.file.FileEndpointGateway,
        path: String,
    ): LinkShareHttpResponse {
        val info = gateway.info(path).getOrElse { error ->
            return jsonError(404, "not_found", error.message ?: "not found")
        }
        if (info.isDirectory) return jsonError(400, "invalid_argument", "directory content cannot be read")
        if (info.size <= 0L) {
            return LinkShareHttpResponse.bytes(
                bytes = byteArrayOf(),
                contentType = info.mimeType.ifBlank { "application/octet-stream" },
                headers = securityHeaders() + listOf(LinkShareHttpHeader("Accept-Ranges", "bytes")),
            )
        }
        val range = parseRange(request.header("Range"), info.size)
        val length = (range.last - range.first + 1).coerceAtLeast(0)
        val status = if (request.header("Range") == null) 200 else 206
        val extra = buildList {
            add(LinkShareHttpHeader("Accept-Ranges", "bytes"))
            add(LinkShareHttpHeader("Content-Range", "bytes ${range.first}-${range.last}/${info.size}"))
            addAll(securityHeaders())
        }
        return LinkShareHttpResponse.stream(
            statusCode = status,
            contentLength = length,
            contentType = info.mimeType.ifBlank { "application/octet-stream" },
            headers = extra,
        ) {
            var offset = range.first
            val endExclusive = range.last + 1
            while (offset < endExclusive) {
                val chunk = minOf(WEB_UI_FILE_STREAM_CHUNK_BYTES.toLong(), MAX_FILE_RANGE_BYTES.toLong(), endExclusive - offset).toInt()
                val result = gateway.readRange(path, offset, chunk).getOrElse { error ->
                    throw error
                }
                if (result.bytes.isEmpty()) break
                write(result.bytes)
                offset += result.bytes.size
            }
        }
    }

    private suspend fun streamUpload(
        request: LinkShareHttpRequest,
        gateway: com.folderspan.service.mcp.file.FileEndpointGateway,
        path: String,
    ): LinkShareHttpResponse {
        val fileSize = request.query("fileSize")?.toLongOrNull()
            ?: request.body.contentLength
            ?: return jsonError(400, "invalid_argument", "fileSize is required")
        val offset = request.query("offset")?.toLongOrNull() ?: 0L
        var written = 0
        val buffer = ByteArray(DEFAULT_FILE_RANGE_BYTES)
        while (true) {
            val count = request.body.read(buffer, 0, buffer.size)
            if (count < 0) break
            if (count == 0) continue
            val chunk = if (count == buffer.size) buffer else buffer.copyOf(count)
            gateway.writeRange(path, fileSize, offset + written, chunk).getOrElse { error ->
                return jsonError(400, "failed_precondition", error.message ?: "upload failed")
            }
            written += count
        }
        return LinkShareHttpResponse.text(
            text = """{"ok":true,"bytes":$written}""",
            contentType = "application/json; charset=utf-8",
            headers = securityHeaders(),
        )
    }

    private fun staticAsset(request: LinkShareHttpRequest): LinkShareHttpResponse {
        val file = documentRoot.get(request.path)
            ?: return LinkShareHttpResponse.bytes(statusCode = 404, headers = securityHeaders())
        val headers = securityHeaders() + listOf(
            LinkShareHttpHeader("Cache-Control", if (request.path == "/" || request.path.endsWith(".html")) "no-store" else "public, max-age=31536000"),
        )
        return if (request.method == "HEAD") {
            LinkShareHttpResponse(
                statusCode = 200,
                headers = headers + listOf(
                    LinkShareHttpHeader("Content-Type", file.contentType),
                    LinkShareHttpHeader("Content-Length", file.bytes.size.toString()),
                ),
            )
        } else {
            LinkShareHttpResponse.bytes(
                bytes = file.bytes,
                contentType = file.contentType,
                headers = headers,
            )
        }
    }

    private suspend fun sessionOf(request: LinkShareHttpRequest): WebUiSession? {
        if (request.headers[WEB_UI_SESSION_HEADER.lowercase()]?.size != 1) return null
        return sessions.get(request.header(WEB_UI_SESSION_HEADER)?.trim())
    }

    private suspend fun readUtf8(request: LinkShareHttpRequest): String? =
        readBytes(request)?.decodeToString()

    private suspend fun readBytes(request: LinkShareHttpRequest): ByteArray? {
        val declared = request.body.contentLength
        if (declared != null && declared > 1024 * 1024) return null
        val output = ArrayList<Byte>(declared?.toInt() ?: 1024)
        val buffer = ByteArray(16 * 1024)
        var size = 0
        while (true) {
            val count = request.body.read(buffer, 0, buffer.size)
            if (count < 0) break
            if (count == 0) continue
            if (size + count > 1024 * 1024) return null
            repeat(count) { index -> output.add(buffer[index]) }
            size += count
        }
        return ByteArray(output.size) { index -> output[index] }
    }

    private fun jsonError(status: Int, code: String, message: String): LinkShareHttpResponse {
        val body = json.encodeToString(WebUiJsonError(error = message, code = code))
        return LinkShareHttpResponse.bytes(
            statusCode = status,
            bytes = body.encodeToByteArray(),
            contentType = "application/json; charset=utf-8",
            headers = securityHeaders(),
        )
    }

    private fun securityHeaders(): List<LinkShareHttpHeader> = listOf(
        LinkShareHttpHeader("Access-Control-Allow-Origin", "*"),
        LinkShareHttpHeader("Access-Control-Expose-Headers", "Content-Range, Accept-Ranges, Content-Length"),
        LinkShareHttpHeader("Cache-Control", "no-store"),
        LinkShareHttpHeader("X-Content-Type-Options", "nosniff"),
    )

    private fun parseRange(header: String?, size: Long): LongRange {
        val lastIndex = (size - 1L).coerceAtLeast(0L)
        if (header.isNullOrBlank() || !header.startsWith("bytes=")) {
            return 0L..lastIndex
        }
        val spec = header.removePrefix("bytes=").substringBefore(',').trim()
        val start = spec.substringBefore('-', "0").toLongOrNull() ?: 0L
        val end = spec.substringAfter('-', lastIndex.toString()).ifBlank { lastIndex.toString() }.toLongOrNull()
            ?: lastIndex
        val from = start.coerceIn(0L, lastIndex)
        val to = end.coerceIn(from, lastIndex)
        return from..to
    }
}
