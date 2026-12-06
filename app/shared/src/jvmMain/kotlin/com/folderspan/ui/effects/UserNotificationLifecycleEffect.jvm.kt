package com.folderspan.ui.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.LocalAwtWindow
import java.awt.Frame
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowStateListener

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun UserNotificationLifecycleEffect(onForegroundChanged: (Boolean) -> Unit) {
    val window = LocalAwtWindow.current
    val currentOnForegroundChanged by rememberUpdatedState(onForegroundChanged)
    DisposableEffect(window) {
        fun update() {
            val minimized = window is Frame && window.extendedState and Frame.ICONIFIED != 0
            currentOnForegroundChanged(window == null || window.isShowing && !minimized)
        }
        val visibility = object : ComponentAdapter() {
            override fun componentShown(event: ComponentEvent) = update()
            override fun componentHidden(event: ComponentEvent) = update()
        }
        val windowState = WindowStateListener { update() }
        window?.addComponentListener(visibility)
        window?.addWindowStateListener(windowState)
        update()
        onDispose {
            window?.removeComponentListener(visibility)
            window?.removeWindowStateListener(windowState)
            currentOnForegroundChanged(false)
        }
    }
}
