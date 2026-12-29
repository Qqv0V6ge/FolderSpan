package com.folderspan.ui.screen.settings

import androidx.compose.ui.unit.dp
import com.folderspan.utils.WindowSizeClass
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsLayoutTest {
    @Test
    fun keepsGroupsTogetherAndReservesTheHingeAcrossWindowSizes() {
        assertEquals(1, settingsColumnCount(WindowSizeClass.Compact, 0.dp))
        assertEquals(2, settingsColumnCount(WindowSizeClass.Medium, 0.dp))
        assertEquals(2, settingsColumnCount(WindowSizeClass.Expanded, 0.dp))
        assertEquals(2, settingsColumnCount(WindowSizeClass.Large, 0.dp))
        assertEquals(4, settingsColumnCount(WindowSizeClass.ExtraLarge, 0.dp))
        assertEquals(2, settingsColumnCount(WindowSizeClass.ExtraLarge, 32.dp))
    }
}
