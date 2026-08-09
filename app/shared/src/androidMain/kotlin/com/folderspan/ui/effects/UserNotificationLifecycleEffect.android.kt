package com.folderspan.ui.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.folderspan.pro.di.UserNotificationRuntime

@Composable
actual fun UserNotificationLifecycleEffect(runtime: UserNotificationRuntime) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentRuntime by rememberUpdatedState(runtime)
    DisposableEffect(lifecycle) {
        currentRuntime.enterForeground()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> currentRuntime.enterForeground()
                Lifecycle.Event.ON_STOP -> currentRuntime.enterBackground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            currentRuntime.enterBackground()
        }
    }
}
