package app.filemanager.ui.components.drawer

import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.presentation.navigation.ProRoutes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppDrawerAccountHeaderTest {

    @Test
    fun appDrawerAccountHeader_returnsDefaultTitleWhenLoggedOut() {
        val header = appDrawerAccountHeader(null)

        assertEquals("FileManager", header.title)
        assertNull(header.subtitle)
        assertNull(header.avatarLabel)
    }

    @Test
    fun appDrawerAccountHeader_prefersLoginDataUserNameAndAvatarWhenLoggedIn() {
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
        assertEquals("https://example.com/avatar.png", header.avatarUrl)
    }

    @Test
    fun appDrawerAccountHeaderClickRoute_returnsUserProfileRoute() {
        val route = appDrawerAccountHeaderClickRoute()

        assertEquals(ProRoutes.userProfileScreen().routeKey, route.routeKey)
    }
}
