package com.folderspan.ui.components.drawer

import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.presentation.navigation.ProRoutes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppDrawerAccountHeaderTest {

    @Test
    fun appDrawerAccountHeader_returnsDefaultTitleWhenLoggedOut() {
        val header = appDrawerAccountHeader(null)

        assertEquals("FolderSpan", header.title)
        assertNull(header.subtitle)
        assertNull(header.avatarLabel)
    }

    @Test
    fun appDrawerAccountHeader_preservesIdentityButDropsBackendControlledAvatarWhenLoggedIn() {
        val session = AuthSession(
            accessToken = "token-value",
            userEmail = "fallback@example.com",
            loginData = Json.parseToJsonElement(
                """
                {
                  "token": "token-value",
                  "email": "fallback@example.com",
                  "user": {
                    "name": "Alice Chen",
                    "avatar": "https://example.com/avatar.png"
                  }
                }
                """.trimIndent(),
            ) as JsonObject,
        )

        val header = appDrawerAccountHeader(session)

        assertEquals("Alice Chen", header.title)
        assertEquals("fallback@example.com", header.subtitle)
        assertEquals("A", header.avatarLabel)
        assertNull(header.avatarUrl)
    }

    @Test
    fun appDrawerAccountHeader_rejectsPrivateNetworkAvatarUrl() {
        val session = AuthSession(
            accessToken = "token-value",
            loginData = Json.parseToJsonElement(
                """
                {
                  "user": {
                    "name": "Mallory",
                    "avatar": "https://127.0.0.1/admin"
                  }
                }
                """.trimIndent(),
            ) as JsonObject,
        )

        val header = appDrawerAccountHeader(session)

        assertEquals("Mallory", header.title)
        assertEquals("M", header.avatarLabel)
        assertNull(header.avatarUrl)
    }

    @Test
    fun appDrawerAccountHeaderClickRoute_returnsUserProfileRoute() {
        val route = appDrawerAccountHeaderClickRoute()

        assertEquals(ProRoutes.userProfileScreen().routeKey, route.routeKey)
    }
}
