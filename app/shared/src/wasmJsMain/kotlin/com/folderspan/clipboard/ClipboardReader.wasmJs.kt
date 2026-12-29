@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan.clipboard

import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlin.js.JsAny

actual suspend fun readClipboardContent(): ClipboardContent? {
    val clipboard = window.navigator.clipboard
    val text = runCatching { clipboard.readText().await<JsAny?>().toString() }.getOrNull() ?: return null
    if (text.isBlank()) return null
    return ClipboardContent(texts = listOf(text))
}
