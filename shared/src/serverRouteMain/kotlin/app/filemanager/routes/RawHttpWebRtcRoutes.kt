package app.filemanager.routes

import app.filemanager.service.webrtc.*
import app.filemanager.utils.LogKit
import kotlinx.serialization.json.Json

private val rawHttpWebRtcJson = Json { ignoreUnknownKeys = true }
private val rawHttpWebRtcSignalingHub = HttpWebRtcSignalingHub()

internal suspend fun RawHttpApiDispatcher.handleWebRtcSignaling(request: RawHttpRequest): RawHttpResponse {
    return when {
        request.method.equals("GET", ignoreCase = true) && request.path == "/api/webrtc/signaling/discover" ->
            handleWebRtcSignalingDiscover()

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
            statusCode = 404
        )
    }
}

private suspend fun handleWebRtcSignalingDiscover(): RawHttpResponse {
    val response = rawHttpWebRtcSignalingHub.discoverHostLocked()
    return rawJsonResponse(response)
}

private suspend fun handleWebRtcSignalingJoin(request: RawHttpRequest): RawHttpResponse {
    return runCatching {
        val joinRequest = rawHttpWebRtcJson.decodeFromString(
            HttpWebRtcJoinRequest.serializer(),
            request.body.decodeToString()
        )
        rawHttpWebRtcSignalingHub.joinLocked(joinRequest.role, joinRequest.device)
    }.fold(
        onSuccess = { response -> rawJsonResponse(response) },
        onFailure = { error ->
            LogKit.w("HTTP WebRTC join 失败: ${error.message}")
            rawJsonResponse(
                HttpWebRtcSignalResponse(
                    accepted = false,
                    code = "INVALID_MESSAGE",
                    message = error.message ?: "Invalid join request"
                ),
                statusCode = 400
            )
        }
    )
}

private suspend fun handleWebRtcSignalingSend(request: RawHttpRequest): RawHttpResponse {
    return runCatching {
        val signalRequest = rawHttpWebRtcJson.decodeFromString(
            HttpWebRtcSignalRequest.serializer(),
            request.body.decodeToString()
        )
        rawHttpWebRtcSignalingHub.sendLocked(signalRequest.message)
    }.fold(
        onSuccess = { response ->
            rawJsonResponse(response, statusCode = if (response.accepted) 200 else 409)
        },
        onFailure = { error ->
            LogKit.w("HTTP WebRTC send 失败: ${error.message}")
            rawJsonResponse(
                HttpWebRtcSignalResponse(
                    accepted = false,
                    code = "INVALID_MESSAGE",
                    message = error.message ?: "Invalid signaling message"
                ),
                statusCode = 400
            )
        }
    )
}

private suspend fun handleWebRtcSignalingPoll(request: RawHttpRequest): RawHttpResponse {
    val clientId = request.queryParameters["clientId"].orEmpty()
    val cursor = request.queryParameters["cursor"]?.toLongOrNull() ?: 0L
    val response = rawHttpWebRtcSignalingHub.pollLocked(clientId, cursor)
    return rawJsonResponse(response)
}

private suspend fun handleWebRtcSignalingLeave(request: RawHttpRequest): RawHttpResponse {
    return runCatching {
        val leaveRequest = rawHttpWebRtcJson.decodeFromString(
            HttpWebRtcLeaveRequest.serializer(),
            request.body.decodeToString()
        )
        rawHttpWebRtcSignalingHub.leaveLocked(leaveRequest.clientId)
    }.fold(
        onSuccess = { response -> rawJsonResponse(response) },
        onFailure = { error ->
            LogKit.w("HTTP WebRTC leave 失败: ${error.message}")
            rawJsonResponse(
                HttpWebRtcSignalResponse(
                    accepted = false,
                    code = "INVALID_MESSAGE",
                    message = error.message ?: "Invalid leave request"
                ),
                statusCode = 400
            )
        }
    )
}

private inline fun <reified T> rawJsonResponse(value: T, statusCode: Int = 200): RawHttpResponse {
    return rawBytes(
        rawHttpWebRtcJson.encodeToString(value).encodeToByteArray(),
        contentType = "application/json; charset=UTF-8",
        headers = commonHeaders()
    ).copy(statusCode = statusCode, reasonPhrase = reasonPhrase(statusCode))
}
