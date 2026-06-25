package app.filemanager.ui.state.main

import app.filemanager.test.createInMemorySettings
import app.filemanager.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DrawerStateTest {
    @Test
    fun reloadFromSettingsUpdatesStateFlowsAfterExternalSettingsWrite() {
        val settings = createInMemorySettings(
            SettingsUtils.KEY_DRAWER_SHOW_DEVICE to true,
            SettingsUtils.KEY_DRAWER_SHOW_NETWORK to true,
            SettingsUtils.KEY_FILE_VIEW_GRID to false,
        )
        val state = DrawerState(settings)
        settings.putBoolean(SettingsUtils.KEY_DRAWER_SHOW_DEVICE, false)
        settings.putBoolean(SettingsUtils.KEY_DRAWER_SHOW_NETWORK, false)
        settings.putBoolean(SettingsUtils.KEY_FILE_VIEW_GRID, true)

        state.reloadFromSettings()

        assertFalse(state.isShowDevice.value)
        assertFalse(state.isShowNetwork.value)
        assertTrue(state.isFileGridView.value)
    }
}
