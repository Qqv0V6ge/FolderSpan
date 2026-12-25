package com.folderspan

import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiHostInfo
import com.folderspan.service.webui.WebUiMode
import com.folderspan.service.webui.WebUiRuntimeAddress
import com.folderspan.settings.RuntimeScopedSettings
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.SettingsUtils.KEY_DEVICE_ID
import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowserRuntimeSettingsTest {
    private val target = WebUiRuntimeAddress.parse("https://runtime.invalid")

    @AfterTest
    fun reset() = WebUiAttachment.reset()

    private fun attach(id: String, token: String) {
        WebUiAttachment.reset()
        WebUiAttachment.mode = WebUiMode.Attached
        WebUiAttachment.target = target
        WebUiAttachment.applyHostInfo(WebUiHostInfo(
            separator = "/", home = "/", cache = "/tmp", app = "/", roots = emptyList(),
            deviceId = id, fingerprint = "fingerprint-$id",
        ))
        WebUiAttachment.sessionToken = token
        WebUiAttachment.hasSession = true
        WebUiAttachment.connected = true
    }

    @Test
    fun independentBrowsersUseOneHostIdentityAndRevokeOldSessions() {
        val first = MapSettings()
        val second = MapSettings()
        val legacy = RuntimeScopedSettings(first, target.origin)
        legacy.putString(KEY_DEVICE_ID, "web-existing")
        attach("host-a", "session-one")
        val old = browserRuntimeSettings(first)
        old.putString(KEY_DEVICE_ID, "other")
        old.putString("auth.fixture", "first-only")
        assertEquals("host-a", old.getString(KEY_DEVICE_ID, ""))
        assertEquals("host-a", getSocketDevice().id)
        attach("host-a", "session-two")
        assertNull(old.getStringOrNull(KEY_DEVICE_ID))
        assertNull(old.getStringOrNull("auth.fixture"))
        assertEquals("host-a", browserRuntimeSettings(second).getStringOrNull(KEY_DEVICE_ID))
        assertNull(browserRuntimeSettings(second).getStringOrNull("auth.fixture"))
        assertEquals("first-only", browserRuntimeSettings(first).getStringOrNull("auth.fixture"))
        attach("host-b", "session-three")
        assertEquals("host-b", getSocketDevice().id)
        assertNull(browserRuntimeSettings(first).getStringOrNull("auth.fixture"))
        assertEquals("web-existing", legacy.getStringOrNull(KEY_DEVICE_ID))
        WebUiAttachment.advanceSessionGeneration()
        assertNull(browserRuntimeSettings(first).getStringOrNull(KEY_DEVICE_ID))
    }

    @Test
    fun onlyDisplayPreferencesFollowTheFirstAuthenticatedHost() {
        val storage = MapSettings()
        val legacy = RuntimeScopedSettings(storage, target.origin)
        legacy.putString(SettingsUtils.KEY_APPEARANCE_LANGUAGE, "English")
        legacy.putString(SettingsUtils.KEY_APPEARANCE_THEME_MODE, "Dark")
        legacy.putBoolean(SettingsUtils.KEY_FILE_VIEW_GRID, true)
        legacy.putString(KEY_DEVICE_ID, "web-legacy")
        legacy.putString("auth.fixture", "legacy")
        legacy.putString("settings.web.secretVault.master", "invalid")
        legacy.putString(SettingsUtils.KEY_REMOTE_OPEN_DOWNLOAD_DIR, "/private")
        legacy.putBoolean(SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT, true)

        attach("", "session-pending")
        assertNull(browserRuntimeSettings(storage).getStringOrNull(SettingsUtils.KEY_APPEARANCE_LANGUAGE))
        attach("host-a", "session-one")
        val first = browserRuntimeSettings(storage)
        assertEquals("English", first.getStringOrNull(SettingsUtils.KEY_APPEARANCE_LANGUAGE))
        assertEquals("Dark", first.getStringOrNull(SettingsUtils.KEY_APPEARANCE_THEME_MODE))
        assertEquals(true, first.getBooleanOrNull(SettingsUtils.KEY_FILE_VIEW_GRID))
        assertEquals("host-a", first.getStringOrNull(KEY_DEVICE_ID))
        assertNull(first.getStringOrNull("auth.fixture"))
        assertNull(first.getStringOrNull(SettingsUtils.KEY_REMOTE_OPEN_DOWNLOAD_DIR))
        assertNull(first.getBooleanOrNull(SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT))
        first.putString(SettingsUtils.KEY_APPEARANCE_THEME_MODE, "Light")
        assertEquals("Light", browserRuntimeSettings(storage).getStringOrNull(SettingsUtils.KEY_APPEARANCE_THEME_MODE))
        first.clear()
        assertNull(browserRuntimeSettings(storage).getStringOrNull(SettingsUtils.KEY_APPEARANCE_THEME_MODE))
        attach("host-b", "session-two")
        assertNull(browserRuntimeSettings(storage).getStringOrNull(SettingsUtils.KEY_APPEARANCE_LANGUAGE))
        assertEquals("Dark", legacy.getStringOrNull(SettingsUtils.KEY_APPEARANCE_THEME_MODE))
        assertEquals("web-legacy", legacy.getStringOrNull(KEY_DEVICE_ID))
    }

    @Test
    fun missingOrUnconfirmedHostDoesNotProvideAnIdentity() {
        val storage = MapSettings()
        attach("", "session-one")
        assertNull(browserRuntimeSettings(storage).getStringOrNull(KEY_DEVICE_ID))
        attach("host-a", "session-two")
        WebUiAttachment.hasSession = false
        assertNull(browserRuntimeSettings(storage).getStringOrNull(KEY_DEVICE_ID))
        WebUiAttachment.hasSession = true
        WebUiAttachment.target = WebUiRuntimeAddress.parse("https://different.invalid")
        assertNull(browserRuntimeSettings(storage).getStringOrNull(KEY_DEVICE_ID))
    }
}
