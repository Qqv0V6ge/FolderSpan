package com.folderspan.pro.core.datastore

import com.russhwolf.settings.MapSettings
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class IosKeychainAuthSessionStoreTest {
    @Test
    fun keychainStoreIgnoresPlaintextDefaultsAndPersistsNewSession() {
        val settings = MapSettings().apply {
            putString(KEY_ACCESS_TOKEN, "legacy-access")
            putString(KEY_REFRESH_TOKEN, "legacy-refresh")
            putString(KEY_USER_EMAIL, "legacy@example.com")
        }
        val service = "com.folderspan.auth-session.test.${Random.nextLong()}"
        val firstStore = createIosAuthSessionStore(settings, service)

        try {
            assertNull(firstStore.load())
            assertNull(firstStore.loadRememberedEmail())
            AUTH_SESSION_SENSITIVE_KEYS.forEach { key ->
                assertFalse(settings.hasKey(key), "plaintext NSUserDefaults key was not removed: $key")
            }

            firstStore.save(
                AuthSession(
                    accessToken = "keychain-access",
                    refreshToken = "keychain-refresh",
                    userEmail = "user@example.com",
                ),
            )
            val relaunchedStore = createIosAuthSessionStore(settings, service)
            assertEquals("keychain-access", relaunchedStore.load()?.accessToken)
            assertEquals("keychain-refresh", relaunchedStore.load()?.refreshToken)
            assertEquals("user@example.com", relaunchedStore.loadRememberedEmail())
        } finally {
            firstStore.clear()
        }
    }
}
