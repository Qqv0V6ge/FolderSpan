@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan.clipboard

import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlin.js.JsAny

actual suspend fun writeClipboardText(text: String): Boolean {
    val clipboard = window.navigator.clipboard
    return try {
        clipboard.writeText(text).await<JsAny?>()
        true
    } catch (_: Throwable) {
        false
    }
}
