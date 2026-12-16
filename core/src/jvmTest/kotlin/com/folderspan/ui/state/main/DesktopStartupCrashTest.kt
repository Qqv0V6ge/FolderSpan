package com.folderspan.ui.state.main

import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.SettingsUtils
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopStartupCrashTest {
    @Test
    fun oldWindowEventDoesNotReplaceHomeButNewFailuresAreStillReported() {
        val old = CrashInfo(
            "java.lang.IllegalArgumentException",
            "RootNodeOwner is already disposed",
            "RootNodeOwner.measureAndLayout(...)\nComposeSceneMediator.onMouseEvent(...)",
        )
        val raw = Json.encodeToString(old)
        val settings = createInMemorySettings(SettingsUtils.KEY_LAST_CRASH to raw)
        val state = CrashState(settings)
        assertNull(state.crashInfo.value)
        assertEquals(raw, settings.getStringOrNull(SettingsUtils.KEY_LAST_CRASH))
        state.recordCrash(old)
        assertEquals(old, state.crashInfo.value)
        assertEquals(old.stackTrace, CrashState(settings).crashInfo.value?.stackTrace)
    }

    @Test
    fun otherUnversionedCrashesRemainVisible() {
        val info = CrashInfo("Error", "RootNodeOwner is already disposed", "another stack")
        val settings = createInMemorySettings(SettingsUtils.KEY_LAST_CRASH to Json.encodeToString(info))
        assertEquals(info, CrashState(settings).crashInfo.value)
    }
}
