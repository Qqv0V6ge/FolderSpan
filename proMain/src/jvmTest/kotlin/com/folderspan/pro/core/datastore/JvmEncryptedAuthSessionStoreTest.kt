package com.folderspan.pro.core.datastore

import com.russhwolf.settings.MapSettings
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class JvmEncryptedAuthSessionStoreTest {
    private lateinit var root: Path

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("folderspan-auth-session-test-")
    }

    @AfterTest
    fun tearDown() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun sessionIsEncryptedAndRestoredWithOwnerOnlyPermissions() {
        val ordinarySettings = MapSettings()
        val loginData = Json.parseToJsonElement(
            """{"accessToken":"secret-access","profile":{"name":"User"}}""",
        ) as JsonObject
        val session = AuthSession(
            accessToken = "secret-access",
            refreshToken = "secret-refresh",
            userEmail = "user@example.com",
            loginData = loginData,
        )
        val store = JvmEncryptedAuthSessionStore(ordinarySettings, root)

        store.save(session)

        val encryptedBytes = Files.readAllBytes(root.resolve("auth-session.v1"))
        assertFalse(encryptedBytes.decodeToString().contains("secret-access"))
        assertFalse(encryptedBytes.decodeToString().contains("secret-refresh"))
        assertEquals(session, JvmEncryptedAuthSessionStore(ordinarySettings, root).load())
        assertEquals("user@example.com", ordinarySettings.getString(KEY_REMEMBERED_EMAIL, ""))
        AUTH_SESSION_SENSITIVE_KEYS.forEach { key ->
            assertFalse(ordinarySettings.hasKey(key), "ordinary settings retained $key")
        }

        if (Files.getFileStore(root).supportsFileAttributeView("posix")) {
            assertEquals(
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(root.resolve("auth-session.key")),
            )
            assertEquals(
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(root.resolve("auth-session.v1")),
            )
            assertEquals(
                setOf(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE,
                ),
                Files.getPosixFilePermissions(root),
            )
        }
    }

    @Test
    fun differentInstallationsReceiveDifferentRandomKeys() {
        val firstRoot = root.resolve("first")
        val secondRoot = root.resolve("second")
        val session = AuthSession(accessToken = "secret")

        JvmEncryptedAuthSessionStore(MapSettings(), firstRoot).save(session)
        JvmEncryptedAuthSessionStore(MapSettings(), secondRoot).save(session)

        val firstKey = Files.readAllBytes(firstRoot.resolve("auth-session.key"))
        val secondKey = Files.readAllBytes(secondRoot.resolve("auth-session.key"))
        assertEquals(32, firstKey.size)
        assertEquals(32, secondKey.size)
        assertNotEquals(firstKey.toList(), secondKey.toList())
    }

    @Test
    fun tamperedCiphertextFailsClosed() {
        val settings = MapSettings()
        val store = JvmEncryptedAuthSessionStore(settings, root)
        store.save(AuthSession(accessToken = "secret"))
        val sessionFile = root.resolve("auth-session.v1")
        val tampered = Files.readAllBytes(sessionFile)
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        Files.write(sessionFile, tampered)

        assertNull(store.load())
    }

    @Test
    fun legacyPreferencesMigrateOnceAndAreCleared() {
        val settings = MapSettings().apply {
            putString(KEY_ACCESS_TOKEN, "legacy-access")
            putString(KEY_REFRESH_TOKEN, "legacy-refresh")
            putString(KEY_USER_EMAIL, "legacy@example.com")
            putString(KEY_LOGIN_DATA, """{"accessToken":"legacy-access"}""")
        }

        val store = createJvmAuthSessionStore(settings, root)

        assertEquals("legacy-access", store.load()?.accessToken)
        assertEquals("legacy-refresh", store.load()?.refreshToken)
        assertEquals("legacy@example.com", store.loadRememberedEmail())
        AUTH_SESSION_SENSITIVE_KEYS.forEach { key ->
            assertFalse(settings.hasKey(key), "legacy preference was not removed: $key")
        }
        val encryptedBytes = Files.readAllBytes(root.resolve("auth-session.v1"))
        assertFalse(encryptedBytes.decodeToString().contains("legacy-access"))
    }
}
