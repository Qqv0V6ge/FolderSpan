package com.folderspan.ui.theme

import androidx.compose.ui.SystemTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSystemThemeObserverTest {
    @Test
    fun observerEmitsInitialThemeAndSubsequentChangesWithoutDuplicates() = runTest {
        var systemTheme = SystemTheme.Light
        val observedThemes = mutableListOf<SystemTheme>()

        backgroundScope.launch {
            observeDesktopSystemTheme(
                readSystemTheme = { systemTheme },
                pollInterval = 500.milliseconds,
                onThemeChanged = observedThemes::add,
            )
        }

        runCurrent()
        assertEquals(listOf(SystemTheme.Light), observedThemes)

        systemTheme = SystemTheme.Dark
        advanceTimeBy(500.milliseconds)
        runCurrent()
        assertEquals(listOf(SystemTheme.Light, SystemTheme.Dark), observedThemes)

        advanceTimeBy(500.milliseconds)
        runCurrent()
        assertEquals(listOf(SystemTheme.Light, SystemTheme.Dark), observedThemes)
    }
}
