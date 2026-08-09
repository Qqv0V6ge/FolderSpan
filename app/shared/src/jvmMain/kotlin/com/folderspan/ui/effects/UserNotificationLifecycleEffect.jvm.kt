package com.folderspan.ui.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.folderspan.pro.di.UserNotificationRuntime
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeListener

@Composable
actual fun UserNotificationLifecycleEffect(runtime: UserNotificationRuntime) {
    val currentRuntime by rememberUpdatedState(runtime)
    DisposableEffect(Unit) {
        currentRuntime.enterForeground()
        val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val listener = PropertyChangeListener { event ->
            if (event.propertyName != "activeWindow") return@PropertyChangeListener
            if (event.newValue == null) currentRuntime.enterBackground() else currentRuntime.enterForeground()
        }
        focusManager.addPropertyChangeListener(listener)
        onDispose {
            focusManager.removePropertyChangeListener(listener)
            currentRuntime.enterBackground()
        }
    }
}
