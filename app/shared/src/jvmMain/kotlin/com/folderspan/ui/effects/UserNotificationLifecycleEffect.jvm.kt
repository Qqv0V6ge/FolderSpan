package com.folderspan.ui.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.folderspan.pro.di.UserNotificationRuntime

@Composable
actual fun UserNotificationLifecycleEffect(runtime: UserNotificationRuntime) {
    DisposableEffect(runtime) {
        runtime.enterForeground()
        onDispose {
            runtime.enterBackground()
        }
    }
}
