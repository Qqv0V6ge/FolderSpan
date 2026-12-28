@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan.clipboard

import kotlinx.browser.window
import org.w3c.dom.events.Event

private external interface ClipboardFormats : JsAny {
    val types: JsArray<JsString>?
}

internal actual fun observePasteAvailability(onChanged: (Boolean) -> Unit): () -> Unit {
    // Browsers without clipboardchange keep native paste. Never prompt for read access on page entry.
    val clipboard = runCatching { window.navigator.clipboard }.getOrNull() ?: return {}
    val listener: (Event) -> Unit = { event ->
        onChanged((event.unsafeCast<ClipboardFormats>().types?.length ?: 0) > 0)
    }
    clipboard.addEventListener("clipboardchange", listener)
    return { clipboard.removeEventListener("clipboardchange", listener) }
}
