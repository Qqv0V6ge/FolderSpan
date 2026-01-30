@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.filemanager

import androidx.compose.ui.window.ComposeViewport
import app.filemanager.di.initKoin
import kotlinx.browser.document
import kotlinx.browser.window

actual fun openUrl(url: String?) {
    val target = url ?: return
    window.open(target, "_blank")
}

fun main() {
    initKoin()
    val body = document.body
    if (body != null) {
        body.innerHTML = ""
        ComposeViewport(body) {
            App()
        }
        return
    }
    ComposeViewport {
        App()
    }
}
