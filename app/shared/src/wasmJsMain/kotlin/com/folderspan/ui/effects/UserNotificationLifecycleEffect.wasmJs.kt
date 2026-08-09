package com.folderspan.ui.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.folderspan.pro.di.UserNotificationRuntime
import kotlinx.browser.document
import org.w3c.dom.events.Event
import kotlin.js.ExperimentalWasmJsInterop

@OptIn(ExperimentalWasmJsInterop::class)
private fun isDocumentVisibleForNotifications(): Boolean = js("document.hidden !== true")

@Composable
actual fun UserNotificationLifecycleEffect(runtime: UserNotificationRuntime) {
    val currentRuntime by rememberUpdatedState(runtime)
    DisposableEffect(Unit) {
        fun updateVisibility() {
            if (isDocumentVisibleForNotifications()) currentRuntime.enterForeground()
            else currentRuntime.enterBackground()
        }
        val listener: (Event) -> Unit = { updateVisibility() }
        updateVisibility()
        document.addEventListener("visibilitychange", listener)
        onDispose {
            document.removeEventListener("visibilitychange", listener)
            currentRuntime.enterBackground()
        }
    }
}
