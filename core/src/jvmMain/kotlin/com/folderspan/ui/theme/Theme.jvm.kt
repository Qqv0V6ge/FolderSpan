package com.folderspan.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.jetbrains.skiko.SystemTheme as SkikoSystemTheme
import org.jetbrains.skiko.currentSystemTheme
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private val DESKTOP_SYSTEM_THEME_POLL_INTERVAL = 500.milliseconds

@Composable
actual fun SystemAppearance(isDark: Boolean, colorScheme: ColorScheme) {
}

@Composable
actual fun dynamicColorScheme(darkTheme: Boolean): ColorScheme? = null

@OptIn(InternalComposeUiApi::class)
@Composable
fun ProvideDesktopSystemTheme(content: @Composable () -> Unit) {
    val initialSystemTheme = remember { readDesktopSystemTheme() }
    val systemTheme by produceState(initialSystemTheme) {
        observeDesktopSystemTheme(
            readSystemTheme = ::readDesktopSystemTheme,
            pollInterval = DESKTOP_SYSTEM_THEME_POLL_INTERVAL,
            onThemeChanged = { value = it },
        )
    }

    CompositionLocalProvider(LocalSystemTheme provides systemTheme, content = content)
}

internal suspend fun observeDesktopSystemTheme(
    readSystemTheme: () -> SystemTheme,
    pollInterval: Duration,
    onThemeChanged: (SystemTheme) -> Unit,
) {
    require(pollInterval > Duration.ZERO) { "pollInterval must be positive" }

    var previousTheme: SystemTheme? = null
    while (currentCoroutineContext().isActive) {
        val currentTheme = readSystemTheme()
        if (currentTheme != previousTheme) {
            previousTheme = currentTheme
            onThemeChanged(currentTheme)
        }
        delay(pollInterval)
    }
}

private fun readDesktopSystemTheme(): SystemTheme = when (currentSystemTheme) {
    SkikoSystemTheme.DARK -> SystemTheme.Dark
    SkikoSystemTheme.LIGHT -> SystemTheme.Light
    SkikoSystemTheme.UNKNOWN -> SystemTheme.Unknown
}
