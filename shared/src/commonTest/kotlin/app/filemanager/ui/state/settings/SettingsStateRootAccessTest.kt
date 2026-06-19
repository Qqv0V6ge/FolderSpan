package app.filemanager.ui.state.settings

import app.filemanager.test.createInMemorySettings
import app.filemanager.utils.SettingsUtils.KEY_ROOT_REQUEST_ON_STARTUP
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsStateRootAccessTest {
    @Test
    fun rootStartupRequestSettingDefaultsToDisabled() {
        val state = SettingsState(createInMemorySettings())

        assertFalse(state.rootStartupRequestEnabled.value)
    }

    @Test
    fun rootStartupRequestSettingPersistsChanges() {
        val settings = createInMemorySettings()
        val state = SettingsState(settings)

        state.setRootStartupRequestEnabled(true)

        assertTrue(state.rootStartupRequestEnabled.value)
        assertTrue(settings.getBoolean(KEY_ROOT_REQUEST_ON_STARTUP, false))
    }
}
