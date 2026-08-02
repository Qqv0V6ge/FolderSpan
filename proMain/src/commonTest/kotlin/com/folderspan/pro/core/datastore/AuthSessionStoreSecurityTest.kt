package com.folderspan.pro.core.datastore

import com.russhwolf.settings.MapSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class AuthSessionStoreSecurityTest {
    @Test
    fun ephemeralStoreClearsLegacySecretsAndPersistsOnlyRememberedEmail() {
        val ordinarySettings = MapSettings().apply {
            putString(KEY_ACCESS_TOKEN, "legacy-access")
            putString(KEY_REFRESH_TOKEN, "legacy-refresh")
            putString(KEY_USER_EMAIL, "legacy@example.com")
            putString(KEY_LOGIN_DATA, """{"accessToken":"legacy-access"}""")
        }

        val store = EphemeralAuthSessionStore(ordinarySettings)

        assertNull(store.load())
        assertEquals("legacy@example.com", store.loadRememberedEmail())
        AUTH_SESSION_SENSITIVE_KEYS.forEach { key ->
            assertFalse(ordinarySettings.hasKey(key), "legacy key was not removed: $key")
        }

        store.save(
            AuthSession(
                accessToken = "memory-only-access",
                refreshToken = "memory-only-refresh",
                userEmail = "current@example.com",
                loginData = Json.parseToJsonElement("""{"accessToken":"memory-only-access"}""") as JsonObject,
            ),
        )

        assertEquals("memory-only-access", store.load()?.accessToken)
        assertEquals("current@example.com", ordinarySettings.getString(KEY_REMEMBERED_EMAIL, ""))
        AUTH_SESSION_SENSITIVE_KEYS.forEach { key ->
            assertFalse(ordinarySettings.hasKey(key), "ephemeral store persisted $key")
        }

        val relaunchedStore = EphemeralAuthSessionStore(ordinarySettings)
        assertNull(relaunchedStore.load())
        assertEquals("current@example.com", relaunchedStore.loadRememberedEmail())
    }

    @Test
    fun legacySessionMigratesToSecureStoreAndIsRemovedFromOrdinarySettings() {
        val ordinarySettings = MapSettings().apply {
            putString(KEY_ACCESS_TOKEN, "legacy-access")
            putString(KEY_REFRESH_TOKEN, "legacy-refresh")
            putLong(KEY_EXPIRES_IN, 300)
            putString(KEY_USER_UUID, "user-uuid")
            putString(KEY_USER_EMAIL, "legacy@example.com")
            putString(KEY_LOGIN_DATA, """{"accessToken":"legacy-access","email":"legacy@example.com"}""")
            putLong(KEY_EXPIRES_AT, 123456)
        }
        val secureSettings = MapSettings()
        val store = ProtectedAuthSessionStore(secureSettings, ordinarySettings)

        migrateLegacyAuthSession(ordinarySettings, store)

        assertEquals("legacy-access", store.load()?.accessToken)
        assertEquals("legacy-refresh", store.load()?.refreshToken)
        assertEquals("legacy@example.com", store.loadRememberedEmail())
        AUTH_SESSION_SENSITIVE_KEYS.forEach { key ->
            assertFalse(ordinarySettings.hasKey(key), "legacy key was not removed: $key")
        }
        assertEquals("legacy-access", secureSettings.getString(KEY_ACCESS_TOKEN, ""))
    }

    @Test
    fun encodedAuthSessionRoundTripsAllFields() {
        val loginData = Json.parseToJsonElement(
            """{"accessToken":"token-value","profile":{"name":"User"}}""",
        ) as JsonObject
        val session = AuthSession(
            accessToken = "token-value",
            refreshToken = "refresh-value",
            expiresIn = 600,
            userUuid = "user-uuid",
            userEmail = "user@example.com",
            loginData = loginData,
            expiresAtEpochSeconds = 987654,
        )

        assertEquals(session, decodeAuthSession(encodeAuthSession(session)))
    }
}
