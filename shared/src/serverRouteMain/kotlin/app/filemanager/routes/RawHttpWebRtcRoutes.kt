package app.filemanager.routes

import app.filemanager.service.webrtc.*
import app.filemanager.utils.LogKit
import kotlinx.serialization.json.Json

private val rawHttpWebRtcJson = Json { ignoreUnknownKeys = true }

internal suspend fun RawHttpApiDispatcher.handleWebRtcSignaling(request: RawHttpRequest): RawHttpResponse {
    return when {
        request.method.equals("GET", ignoreCase = true) && request.path == "/api/webrtc/signaling/trust" ->
            handleWebRtcSignalingTrustPage(request)

        request.method.equals("GET", ignoreCase = true) && request.path == "/api/webrtc/signaling/discover" ->
            handleWebRtcSignalingDiscover(request)

        request.method.equals("POST", ignoreCase = true) && request.path == "/api/webrtc/signaling/join" ->
            handleWebRtcSignalingJoin(request)

        request.method.equals("POST", ignoreCase = true) && request.path == "/api/webrtc/signaling/send" ->
            handleWebRtcSignalingSend(request)

        request.method.equals("GET", ignoreCase = true) && request.path == "/api/webrtc/signaling/poll" ->
            handleWebRtcSignalingPoll(request)

        request.method.equals("POST", ignoreCase = true) && request.path == "/api/webrtc/signaling/leave" ->
            handleWebRtcSignalingLeave(request)

        else -> rawJsonResponse(
            HttpWebRtcSignalResponse(
                accepted = false,
                code = "NOT_FOUND",
                message = "WebRTC signaling endpoint not found"
            ),
            request = request,
            statusCode = 404
        )
    }
}

private fun RawHttpApiDispatcher.handleWebRtcSignalingTrustPage(request: RawHttpRequest): RawHttpResponse {
    val html = """
        <!doctype html>
        <html lang="zh-CN">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>FileManager WebRTC 证书确认</title>
          <style>
            body {
              margin: 0;
              min-height: 100vh;
              display: grid;
              place-items: center;
              font-family: system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
              color: #17212b;
              background: #f6f8fb;
            }
            main {
              width: min(560px, calc(100vw - 32px));
              padding: 28px;
              border: 1px solid #d9e1ea;
              border-radius: 8px;
              background: #ffffff;
              box-shadow: 0 16px 40px rgba(20, 33, 45, 0.08);
            }
            h1 {
              margin: 0 0 12px;
              font-size: 22px;
              line-height: 1.3;
            }
            p {
              margin: 0 0 12px;
              line-height: 1.7;
            }
            .hint {
              color: #5f6d7a;
              font-size: 14px;
            }
          </style>
        </head>
        <body>
          <main>
            <h1>FileManager WebRTC 证书已可访问</h1>
            <p>如果浏览器刚才提示证书风险，并且你已经选择继续访问，则此设备的 WebRTC HTTPS 信令可以被当前浏览器访问。</p>
            <p class="hint">请回到 FileManager 页面，重新连接浏览器 WebRTC。此页面只用于让浏览器确认本机自签名证书，不传输文件内容。</p>
          </main>
        </body>
        </html>
    """.trimIndent()
    return RawHttpResponse.bytes(
        statusCode = 200,
        headers = webRtcSignalingHeaders(request) + (
            "Content-Type" to "text/html; charset=utf-8"
            ),
        body = html.encodeToByteArray()
    )
}

private suspend fun RawHttpApiDispatcher.handleWebRtcSignalingDiscover(request: RawHttpRequest? = null): RawHttpResponse {
    val response = rawHttpWebRtcSignalingHub.discoverHostLocked()
    return rawJsonResponse(response, request = request)
}

private suspend fun RawHttpApiDispatcher.handleWebRtcSignalingJoin(request: RawHttpRequest): RawHttpResponse {
    return runCatching {
        val joinRequest = rawHttpWebRtcJson.decodeFromString(
            HttpWebRtcJoinRequest.serializer(),
            request.body.decodeToString()
        )
        if (joinRequest.role == HttpWebRtcSignalingRole.Host) {
            val requestSecret = request.header(HTTP_WEBRTC_HOST_SECRET_HEADER).orEmpty()
            if (!HttpWebRtcHostAuth.verify(requestSecret)) {
                return@runCatching HttpWebRtcJoinResponse(
                    clientId = "",
                    peers = emptyList(),
                    code = "HOST_JOIN_FORBIDDEN",
                    message = "Host can only be registered by the local app"
                )
            }
            rawHttpWebRtcSignalingHub.registerHostLocked(joinRequest.device)
        } else {
            rawHttpWebRtcSignalingHub.joinLocked(joinRequest.role, joinRequest.device)
        }
    }.fold(
        onSuccess = { response ->
            rawJsonResponse(response, request = request, statusCode = joinStatusCode(response.code))
        },
        onFailure = { error ->
            LogKit.w("HTTP WebRTC join 失败: ${error.message}")
            rawJsonResponse(
                HttpWebRtcSignalResponse(
                    accepted = false,
                    code = "INVALID_MESSAGE",
                    message = error.message ?: "Invalid join request"
                ),
                request = request,
                statusCode = 400
            )
        }
    )
}

private suspend fun RawHttpApiDispatcher.handleWebRtcSignalingSend(request: RawHttpRequest): RawHttpResponse {
    return runCatching {
        val signalRequest = rawHttpWebRtcJson.decodeFromString(
            HttpWebRtcSignalRequest.serializer(),
            request.body.decodeToString()
        )
        rawHttpWebRtcSignalingHub.sendLocked(
            clientId = signalRequest.clientId,
            clientToken = signalRequest.clientToken,
            message = signalRequest.message
        )
    }.fold(
        onSuccess = { response ->
            rawJsonResponse(response, request = request, statusCode = signalStatusCode(response))
        },
        onFailure = { error ->
            LogKit.w("HTTP WebRTC send 失败: ${error.message}")
            rawJsonResponse(
                HttpWebRtcSignalResponse(
                    accepted = false,
                    code = "INVALID_MESSAGE",
                    message = error.message ?: "Invalid signaling message"
                ),
                request = request,
                statusCode = 400
            )
        }
    )
}

private suspend fun RawHttpApiDispatcher.handleWebRtcSignalingPoll(request: RawHttpRequest): RawHttpResponse {
    val clientId = request.queryParameters["clientId"].orEmpty()
    val clientToken = request.header(HTTP_WEBRTC_CLIENT_TOKEN_HEADER)
        ?: request.queryParameters["clientToken"].orEmpty()
    val cursor = request.queryParameters["cursor"]?.toLongOrNull() ?: 0L
    val response = rawHttpWebRtcSignalingHub.pollLocked(clientId, clientToken, cursor)
    return rawJsonResponse(response, request = request)
}

private suspend fun RawHttpApiDispatcher.handleWebRtcSignalingLeave(request: RawHttpRequest): RawHttpResponse {
    return runCatching {
        val leaveRequest = rawHttpWebRtcJson.decodeFromString(
            HttpWebRtcLeaveRequest.serializer(),
            request.body.decodeToString()
        )
        rawHttpWebRtcSignalingHub.leaveLocked(leaveRequest.clientId, leaveRequest.clientToken)
    }.fold(
        onSuccess = { response ->
            rawJsonResponse(response, request = request, statusCode = if (response.accepted) 200 else 409)
        },
        onFailure = { error ->
            LogKit.w("HTTP WebRTC leave 失败: ${error.message}")
            rawJsonResponse(
                HttpWebRtcSignalResponse(
                    accepted = false,
                    code = "INVALID_MESSAGE",
                    message = error.message ?: "Invalid leave request"
                ),
                request = request,
                statusCode = 400
            )
        }
    )
}

private inline fun <reified T> rawJsonResponse(
    value: T,
    request: RawHttpRequest? = null,
    statusCode: Int = 200,
): RawHttpResponse {
    return rawBytes(
        rawHttpWebRtcJson.encodeToString(value).encodeToByteArray(),
        contentType = "application/json; charset=UTF-8",
        headers = webRtcSignalingHeaders(request)
    ).copy(statusCode = statusCode, reasonPhrase = reasonPhrase(statusCode))
}

private fun joinStatusCode(code: String?): Int {
    return when (code) {
        null -> 200
        "INVALID_DEVICE" -> 400
        "PEER_LIMIT_EXCEEDED" -> 429
        else -> 403
    }
}

private fun signalStatusCode(response: HttpWebRtcSignalResponse): Int {
    return when {
        response.accepted -> 200
        response.code == "RATE_LIMITED" -> 429
        response.code == "INVALID_MESSAGE" -> 400
        else -> 409
    }
}
