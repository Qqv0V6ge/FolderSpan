package com.folderspan.data.main.webrtc

import com.folderspan.service.webrtc.models.WebRtcIceServerConfig
import com.folderspan.service.webrtc.models.WebRtcTurnCredential
import com.folderspan.service.webrtc.models.WebRtcTurnCredentialGateway
import com.folderspan.service.webrtc.models.WebRtcTurnCredentialProvider
import com.folderspan.service.webrtc.signaling.generateRoomId
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

class WebRtcRoomConfigTest {
    @Test
    fun officialRoomBuildsConfigWithOfficialUrlHeadersAndShortLivedTurnCredential() = runTest {
        val previousProvider = WebRtcOfficialGateway.provider
        val previousTurnProvider = WebRtcTurnCredentialGateway.provider
        WebRtcOfficialGateway.provider = object : WebRtcOfficialGatewayProvider {
            override fun websocketUrl(): String = "wss://gateway.example/api/v1/webrtc/ws"

            override fun websocketHeaders(): Result<Map<String, String>> =
                Result.success(mapOf("Authorization" to "Bearer token-value"))
        }
        WebRtcTurnCredentialGateway.provider = WebRtcTurnCredentialProvider { scope ->
            Result.success(
                WebRtcTurnCredential(
                    scope = scope,
                    urls = listOf("turn:relay.example:3478", "turns:relay.example:5349"),
                    username = "${Clock.System.now().epochSeconds + 600}:account:$scope",
                    password = "temporary-password",
                    expiresAtEpochSeconds = Clock.System.now().epochSeconds + 600,
                )
            )
        }
        try {
            val room = webRtcRoomProfile(source = WebRtcRoomSource.Official)

            val config = room.toWebRtcConfigResult().getOrThrow()

            assertEquals("wss://gateway.example/api/v1/webrtc/ws", config.wssUrl)
            assertEquals(room.roomId, config.roomId)
            assertEquals(mapOf("Authorization" to "Bearer token-value"), config.headers)
            assertEquals(room.roomId, config.turnCredentialScope)
            assertEquals(
                WebRtcIceServerConfig(
                    urls = listOf("turn:relay.example:3478", "turns:relay.example:5349"),
                    username = config.iceServers.last().username,
                    password = "temporary-password",
                ),
                config.iceServers.last(),
            )
        } finally {
            WebRtcOfficialGateway.provider = previousProvider
            WebRtcTurnCredentialGateway.provider = previousTurnProvider
        }
    }

    @Test
    fun officialRoomConfigFailsWhenOfficialHeadersAreUnavailable() = runTest {
        val previousProvider = WebRtcOfficialGateway.provider
        WebRtcOfficialGateway.provider = object : WebRtcOfficialGatewayProvider {
            override fun websocketUrl(): String = "wss://gateway.example/api/v1/webrtc/ws"

            override fun websocketHeaders(): Result<Map<String, String>> =
                Result.failure(IllegalStateException("请先登录后再连接官方 WebRTC 房间。"))
        }
        try {
            val room = webRtcRoomProfile(source = WebRtcRoomSource.Official)

            val result = room.toWebRtcConfigResult()

            assertTrue(result.isFailure)
            assertEquals("请先登录后再连接官方 WebRTC 房间。", result.exceptionOrNull()?.message)
        } finally {
            WebRtcOfficialGateway.provider = previousProvider
        }
    }

    @Test
    fun officialRoomConfigRejectsExpiredTurnCredential() = runTest {
        val previousProvider = WebRtcOfficialGateway.provider
        val previousTurnProvider = WebRtcTurnCredentialGateway.provider
        WebRtcOfficialGateway.provider = object : WebRtcOfficialGatewayProvider {
            override fun websocketUrl(): String = "wss://gateway.example/api/v1/webrtc/ws"

            override fun websocketHeaders(): Result<Map<String, String>> = Result.success(emptyMap())
        }
        WebRtcTurnCredentialGateway.provider = WebRtcTurnCredentialProvider { scope ->
            Result.success(
                WebRtcTurnCredential(
                    scope = scope,
                    urls = listOf("turn:relay.example:3478"),
                    username = "expired:$scope",
                    password = "temporary-password",
                    expiresAtEpochSeconds = Clock.System.now().epochSeconds - 1,
                )
            )
        }
        try {
            val result = webRtcRoomProfile(WebRtcRoomSource.Official).toWebRtcConfigResult()

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("过期"))
        } finally {
            WebRtcOfficialGateway.provider = previousProvider
            WebRtcTurnCredentialGateway.provider = previousTurnProvider
        }
    }

    @Test
    fun roomConfigMatchingIgnoresDynamicHeaders() {
        val room = webRtcRoomProfile(source = WebRtcRoomSource.Official)
        val activeConfig = room.toInput().toWebRtcConfig().copy(
            headers = mapOf("X-Nonce" to "dynamic-nonce"),
        )

        assertTrue(room.matchesActiveConfig(activeConfig))
    }
}

private fun webRtcRoomProfile(source: WebRtcRoomSource): WebRtcRoomProfile =
    WebRtcRoomProfile(
        id = 1L,
        name = "Office",
        wssUrl = "wss://other.example/ws",
        roomId = generateRoomId(),
        stunUrl = "stun:example.com:3478",
        turnUrl = "",
        turnUsername = "",
        turnPassword = "",
        source = source,
        pinned = false,
        sortOrder = 0L,
        createdAt = 1L,
        updatedAt = 1L,
    )
