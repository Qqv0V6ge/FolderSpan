package com.folderspan

import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.InMemoryAuthSessionStore
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.datastore.withUserProfileSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class PluginCurrentUserTest {
    @Test
    fun profileIsAWhitelistAndDoesNotUseEmailAsName() {
        val session = AuthSession("secret", refreshToken = "refresh", userUuid = "user-one", userEmail = "private@example.test",
            loginData = Json.parseToJsonElement("""{"email":"private@example.test","token":"secret","avatar":"old.png"}""").jsonObject)
        assertNull(pluginCurrentUser(session)?.name)
        val updated = session.withUserProfileSnapshot("New name", "private@example.test", null)
        assertEquals("New name", pluginCurrentUser(updated)?.name)
        assertNull(pluginCurrentUser(updated)?.avatarUrl)
        assertFalse(pluginCurrentUser(updated).toString().contains("private@example.test"))
        assertFalse(pluginCurrentUser(updated).toString().contains("secret"))
    }

    @Test
    fun providerUsesCurrentSessionAfterUpdatesSwitchesAndLogout() {
        SessionManager.initialize(InMemoryAuthSessionStore())
        try {
            val provider = assertNotNull(pluginCurrentUserProvider())
            assertNull(provider())
            SessionManager.update(AuthSession("one", userUuid = "one"))
            assertEquals("one", provider()?.uuid)
            SessionManager.update(AuthSession("two", userUuid = "two").withUserProfileSnapshot("Two", "two@example.test", null))
            assertEquals("two", provider()?.uuid)
            assertEquals("Two", provider()?.name)
            SessionManager.clear()
            assertNull(provider())
        } finally { SessionManager.clear() }
    }
}
