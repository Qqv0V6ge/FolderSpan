package com.folderspan.service.webui

import com.russhwolf.settings.MapSettings
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.state.settings.ThemeMode
import com.folderspan.localization.AppLanguageMode
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class WebUiAuthStoreTest {
    @Test
    fun partialSnapshotPreservesUnchangedDomains() {
        WebUiAttachment.reset()
        try {
            WebUiAttachment.applyHostPaths(WebUiSnapshot(tasksJson = "[1]", networksJson = "[2]"))
            WebUiAttachment.applyHostPaths(WebUiSnapshot(
                populatedDomains = listOf("settings"), settings = WebUiSettingsSnapshot(themeMode = "Dark"),
            ))
            assertEquals("[1]", WebUiAttachment.lastSnapshot?.tasksJson)
            assertEquals("[2]", WebUiAttachment.lastSnapshot?.networksJson)
            assertEquals("Dark", WebUiAttachment.lastSnapshot?.settings?.themeMode)
        } finally { WebUiAttachment.reset() }
    }

    @Test
    fun remoteAppearanceDoesNotPersistIntoBrowserSettings() {
        val settings = MapSettings()
        SettingsUtils.init(settings)
        val state = SettingsState(settings)
        val before = settings.keys.associateWith { settings.getStringOrNull(it) }
        state.applyWebUiAppearance(ThemeMode.Dark, AppLanguageMode.English, true)
        assertEquals(ThemeMode.Dark, state.themeMode.value)
        assertTrue(state.dynamicColorEnabled.value)
        assertEquals(before, settings.keys.associateWith { settings.getStringOrNull(it) })
    }

    @Test
    fun generatedSecretIsHashedAndMcpTokensAreRejected() {
        SettingsUtils.init(MapSettings())
        val settings = MapSettings()
        val store = WebUiCredentialStore(settings)
        val setup = store.ensureInitialized()
        val secret = assertNotNull(setup.oneTimeSecret)
        assertTrue(secret.startsWith("fwui_"))
        assertTrue(store.matches(secret))
        assertFalse(store.matches("wrong-secret"))
        assertFalse(store.matches("fmcp_deadbeef_00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"))
        assertFalse(settings.getString(SettingsUtils.KEY_WEB_UI_PASSWORD_HASH, "").contains(secret))
        assertEquals(null, store.ensureInitialized().oneTimeSecret)
    }

    @Test
    fun rotatingSecretInvalidatesOldSecretAndPreservesOtherSettings() {
        val settings = MapSettings()
        settings.putString(SettingsUtils.KEY_DEVICE_ID, "existing-device")
        settings.putString(SettingsUtils.KEY_FILE_SHARE_ACCESS_KEY, "existing-share-key")
        settings.putString("auth.token", "existing-account-token")
        val store = WebUiCredentialStore(settings)
        val oldSecret = assertNotNull(store.ensureInitialized().oneTimeSecret)
        val otherSettings = settings.keys
            .filterNot { it == SettingsUtils.KEY_WEB_UI_PASSWORD_HASH || it == SettingsUtils.KEY_WEB_UI_INITIALIZED }
            .associateWith { settings.getString(it, "") }

        val newSecret = store.rotate()
        val reloaded = WebUiCredentialStore(settings)

        assertFalse(reloaded.matches(oldSecret))
        assertTrue(reloaded.matches(newSecret))
        assertEquals(null, reloaded.ensureInitialized().oneTimeSecret)
        assertEquals(otherSettings, otherSettings.keys.associateWith { settings.getString(it, "") })
        assertFalse(settings.getString(SettingsUtils.KEY_WEB_UI_PASSWORD_HASH, "").contains(newSecret))
    }

    @Test
    fun attachedWithoutAHostNeverFallsBackToLocalExecution() {
        WebUiAttachment.reset()
        assertEquals(null, WebUiAttachment.activeHost())
        WebUiAttachment.mode = WebUiMode.Attached
        try {
            assertFailsWith<IllegalStateException> { WebUiAttachment.activeHost() }
        } finally {
            WebUiAttachment.reset()
        }
    }

    @Test
    fun sessionsExpireAndRespectCapacity() = runTest {
        var now = 1_000L
        val store = WebUiSessionStore(
            nowMillis = { now },
            idleTimeoutMs = 100L,
            maxSessions = 2,
        )
        val first = store.create("/")
        val second = store.create("/")
        assertNotNull(store.get(first.id))
        assertFailsWith<WebUiSessionCapacityException> { store.create("/") }
        now += 99
        assertNotNull(store.get(first.id, touch = false))
        now += 2
        assertEquals(null, store.get(first.id))
        val third = store.create("/")
        assertTrue(third.id != first.id)
        assertFalse(store.remove(second.id))
    }
}

class WebUiSecurityPolicyTest {
    @Test
    fun unregisteredWebOriginsAreAllowedAndInvalidOriginOrHostIsRejected() {
        val policy = WebUiSecurityPolicy(
            advertisedHostProvider = { setOf("127.0.0.1", "192.168.1.10") },

        )
        assertTrue(policy.allows("127.0.0.1:12043", "http://127.0.0.1:12043"))
        assertTrue(policy.allows("192.168.1.10:12043", "https://192.168.1.10:12043"))
        assertTrue(policy.allows("192.168.1.10:12043", "https://independent.example"))
        listOf("", "null", "file:///tmp", "https://example.test/path", "https://a\\b", "https://a:99999", "https://u:p@host", "https://[notipv6]", "https://host|name", "https://host/").forEach {
            assertFalse(policy.allows("127.0.0.1:12043", it), it)
        }
        assertFalse(policy.allows("127.0.0.1:invalid", null))
        assertFalse(policy.allows("evil.example", "http://127.0.0.1:12043"))
        assertFalse(policy.allows(null, "http://127.0.0.1:12043"))
    }
}

class WebUiPathJoinTest {
    @Test
    fun relativeDropPathsUseHostSeparator() {
        assertEquals("/home/user/a.txt", joinWebUiRelative("/home/user", "a.txt", "/"))
        assertEquals("C:\\Users\\a\\b.txt", joinWebUiRelative("C:\\Users\\a", "b.txt", "\\"))
    }
}
