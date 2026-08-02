package com.folderspan.routes

import com.folderspan.security.MINIMUM_NETWORK_SECURITY_VERSION
import com.folderspan.service.webrtc.signaling.*
import com.folderspan.utils.LogKit
import kotlinx.serialization.json.Json

private val rawHttpWebRtcJson = Json { ignoreUnknownKeys = true }

internal suspend fun RawHttpApiDispatcher.handleWebRtcSignaling(request: RawHttpRequest): RawHttpResponse {
    return when {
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
        if (joinRequest.securityVersion < MINIMUM_NETWORK_SECURITY_VERSION) {
            return@runCatching HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "CLIENT_UPGRADE_REQUIRED",
                message = "客户端安全版本过旧，请升级后通过 HTTPS 重新连接。",
            )
        }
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
            rawHttpWebRtcSignalingHub.joinLocked(
                role = joinRequest.role,
                device = joinRequest.device,
                requestSource = request.remoteHost,
            )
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
        "PEER_LIMIT_EXCEEDED",
        "SOURCE_PEER_LIMIT_EXCEEDED",
        "JOIN_RATE_LIMITED" -> 429
        "CLIENT_UPGRADE_REQUIRED" -> 426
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
