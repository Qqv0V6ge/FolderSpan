package com.folderspan.ui.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.folderspan.pro.di.UserNotificationRuntime
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification

@Composable
actual fun UserNotificationLifecycleEffect(runtime: UserNotificationRuntime) {
    val currentRuntime by rememberUpdatedState(runtime)
    DisposableEffect(Unit) {
        currentRuntime.enterForeground()
        val center = NSNotificationCenter.defaultCenter
        val background = center.addObserverForName(
            UIApplicationDidEnterBackgroundNotification,
            null,
            null,
        ) { currentRuntime.enterBackground() }
        val foreground = center.addObserverForName(
            UIApplicationWillEnterForegroundNotification,
            null,
            null,
        ) { currentRuntime.enterForeground() }
        onDispose {
            center.removeObserver(background)
            center.removeObserver(foreground)
            currentRuntime.enterBackground()
        }
    }
}
