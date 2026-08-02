package com.folderspan.pro.core.datastore

import com.russhwolf.settings.MapSettings
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class IosKeychainAuthSessionStoreTest {
    @Test
    fun keychainStorePersistsSessionAndClearsLegacyDefaults() {
        val legacySettings = MapSettings().apply {
            putString(KEY_ACCESS_TOKEN, "legacy-access")
            putString(KEY_REFRESH_TOKEN, "legacy-refresh")
            putString(KEY_USER_EMAIL, "legacy@example.com")
        }
        val service = "com.folderspan.auth-session.test.${Random.nextLong()}"
        val firstStore = createIosAuthSessionStore(legacySettings, service)

        try {
            assertEquals("legacy-access", firstStore.load()?.accessToken)
            AUTH_SESSION_SENSITIVE_KEYS.forEach { key ->
                assertFalse(legacySettings.hasKey(key), "legacy NSUserDefaults key was not removed: $key")
            }

            firstStore.save(
                AuthSession(
                    accessToken = "keychain-access",
                    refreshToken = "keychain-refresh",
                    userEmail = "user@example.com",
                ),
            )
            val relaunchedStore = createIosAuthSessionStore(legacySettings, service)
            assertEquals("keychain-access", relaunchedStore.load()?.accessToken)
            assertEquals("keychain-refresh", relaunchedStore.load()?.refreshToken)
            assertEquals("user@example.com", relaunchedStore.loadRememberedEmail())
        } finally {
            firstStore.clear()
        }
    }
}
