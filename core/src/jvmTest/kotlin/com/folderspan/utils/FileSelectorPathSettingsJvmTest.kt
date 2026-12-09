package com.folderspan.utils

import com.folderspan.test.createInMemorySettings
import com.russhwolf.settings.PreferencesSettings
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileSelectorPathSettingsJvmTest {
    @Test
    fun longPluginAndEndpointKeysRoundTripAndClearInJvmPreferences() {
        val feature = "plugin_runtime_picker:org.folderspan.storage-governance-suite"
        val endpoint = "plugin-endpoint:network:${"example-storage-".repeat(4)}"
        val prefix = SettingsUtils.KEY_FILE_SELECTOR_LAST_PATH_PREFIX
        val key = SettingsUtils.buildFileSelectorLastPathKey(feature, endpoint)
        assertTrue(key.startsWith(prefix))
        assertTrue(key.length <= Preferences.MAX_KEY_LENGTH)
        assertEquals(key, SettingsUtils.buildFileSelectorLastPathKey(" $feature ", " $endpoint "))
        assertNotEquals(key, SettingsUtils.buildFileSelectorLastPathKey("$feature-other", endpoint))
        assertNotEquals(key, SettingsUtils.buildFileSelectorLastPathKey(feature, "$endpoint-other"))
        assertEquals("${prefix}copy::local", SettingsUtils.buildFileSelectorLastPathKey("copy"))

        val node = Preferences.userRoot().node("folderspan-file-selector-test-${UUID.randomUUID()}")
        val settings = PreferencesSettings(node)
        try {
            SettingsUtils.init(settings)
            settings.putString("unrelated", "keep")
            SettingsUtils.putFileSelectorLastPath(feature, endpoint, "/approved")
            SettingsUtils.putFileSelectorLastPath(feature, "$endpoint-other", "/other")
            SettingsUtils.putFileSelectorLastPath("copy", path = "/copy")

            assertEquals("/approved", settings.getStringOrNull(key))
            assertEquals("/approved", SettingsUtils.getFileSelectorLastPath(feature, endpoint))
            assertEquals("/other", SettingsUtils.getFileSelectorLastPath(feature, "$endpoint-other"))

            SettingsUtils.clearFileSelectorLastPaths()

            assertNull(SettingsUtils.getFileSelectorLastPath(feature, endpoint))
            assertNull(SettingsUtils.getFileSelectorLastPath(feature, "$endpoint-other"))
            assertNull(SettingsUtils.getFileSelectorLastPath("copy"))
            assertEquals(setOf("unrelated"), settings.keys)
        } finally {
            SettingsUtils.init(createInMemorySettings())
            node.removeNode()
        }
    }
}
