package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.models.WebRtcConfig
import com.folderspan.service.webrtc.models.WebRtcIceServerConfig
import com.folderspan.service.webrtc.models.WebRtcTurnCredential
import com.folderspan.service.webrtc.models.WebRtcTurnCredentialGateway
import com.folderspan.service.webrtc.models.WebRtcTurnCredentialProvider
import com.folderspan.service.webrtc.models.resolveIceServersForPeer
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRtcTurnCredentialsTest {
    @Test
    fun expiredCredentialIsRefreshedWithoutPersistingOrReusingStaticTurn() = runTest {
        val previousProvider = WebRtcTurnCredentialGateway.provider
        var requestCount = 0
        WebRtcTurnCredentialGateway.provider = WebRtcTurnCredentialProvider { scope ->
            requestCount += 1
            Result.success(
                WebRtcTurnCredential(
                    scope = scope,
                    urls = listOf("turn:relay.example:3478"),
                    username = "1600:account:$scope",
                    password = "temporary-password",
                    expiresAtEpochSeconds = 1_600,
                )
            )
        }
        try {
            val config = WebRtcConfig(
                wssUrl = "wss://signal.example/ws",
                roomId = "room-scope",
                iceServers = listOf(
                    WebRtcIceServerConfig(urls = listOf("stun:relay.example:3478")),
                    WebRtcIceServerConfig(
                        urls = listOf("turn:old.example:3478"),
                        username = "old-user",
                        password = "old-password",
                    ),
                ),
                unreliableMode = false,
                turnCredentialScope = "room-scope",
                turnCredentialExpiresAtEpochSeconds = 1_000,
            )

            val resolved = config.resolveIceServersForPeer(nowEpochSeconds = 1_000).getOrThrow()

            assertEquals(1, requestCount)
            assertEquals(
                listOf(
                    WebRtcIceServerConfig(urls = listOf("stun:relay.example:3478")),
                    WebRtcIceServerConfig(
                        urls = listOf("turn:relay.example:3478"),
                        username = "1600:account:room-scope",
                        password = "temporary-password",
                    ),
                ),
                resolved,
            )
        } finally {
            WebRtcTurnCredentialGateway.provider = previousProvider
        }
    }

    @Test
    fun freshCredentialDoesNotCallProvider() = runTest {
        val previousProvider = WebRtcTurnCredentialGateway.provider
        var requested = false
        WebRtcTurnCredentialGateway.provider = WebRtcTurnCredentialProvider {
            requested = true
            Result.failure(IllegalStateException("不应调用"))
        }
        try {
            val servers = listOf(
                WebRtcIceServerConfig(
                    urls = listOf("turn:relay.example:3478"),
                    username = "fresh-user",
                    password = "fresh-password",
                )
            )
            val config = WebRtcConfig(
                wssUrl = "wss://signal.example/ws",
                roomId = "room-scope",
                iceServers = servers,
                unreliableMode = false,
                turnCredentialScope = "room-scope",
                turnCredentialExpiresAtEpochSeconds = 2_000,
            )

            assertEquals(servers, config.resolveIceServersForPeer(nowEpochSeconds = 1_000).getOrThrow())
            assertFalse(requested)
        } finally {
            WebRtcTurnCredentialGateway.provider = previousProvider
        }
    }

    @Test
    fun credentialScopeExpiryAndUrlAreValidated() = runTest {
        val previousProvider = WebRtcTurnCredentialGateway.provider
        try {
            WebRtcTurnCredentialGateway.provider = WebRtcTurnCredentialProvider {
                Result.success(
                    WebRtcTurnCredential(
                        scope = "another-room",
                        urls = listOf("https://not-turn.example"),
                        username = "user",
                        password = "password",
                        expiresAtEpochSeconds = 1_600,
                    )
                )
            }

            val result = WebRtcTurnCredentialGateway.fetch("room-scope", nowEpochSeconds = 1_000)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("不匹配"))
        } finally {
            WebRtcTurnCredentialGateway.provider = previousProvider
        }
    }

    @Test
    fun credentialStringRedactsUsernameAndPassword() {
        val text = WebRtcTurnCredential(
            scope = "room-scope",
            urls = listOf("turn:relay.example:3478"),
            username = "secret-user",
            password = "secret-password",
            expiresAtEpochSeconds = 1_600,
        ).toString()

        assertFalse(text.contains("secret-user"))
        assertFalse(text.contains("secret-password"))
        assertTrue(text.contains("<redacted>"))
    }
}
