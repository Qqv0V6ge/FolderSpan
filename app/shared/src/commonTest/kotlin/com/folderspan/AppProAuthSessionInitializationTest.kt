package com.folderspan

import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.InMemoryAuthSessionStore
import com.folderspan.pro.core.datastore.SessionManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppProAuthSessionInitializationTest {

    @AfterTest
    fun tearDown() {
        SessionManager.initialize(InMemoryAuthSessionStore())
    }

    @Test
    fun initializeProAuthSession_restoresStoredLoginSession() {
        SessionManager.initialize(InMemoryAuthSessionStore())
        val persistedStore = InMemoryAuthSessionStore(
            initialSession = AuthSession(
                accessToken = "stored-token",
                refreshToken = "stored-refresh",
                userEmail = "user@example.com",
            ),
        )

        initializeProAuthSession(persistedStore)

        val restoredSession = SessionManager.currentSession()
        assertEquals("stored-token", restoredSession?.accessToken)
        assertEquals("stored-refresh", restoredSession?.refreshToken)
        assertEquals("user@example.com", restoredSession?.userEmail)
    }
}
