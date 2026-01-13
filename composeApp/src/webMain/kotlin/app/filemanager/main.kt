package app.filemanager

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import app.filemanager.di.initKoin
import app.filemanager.ui.effects.WebDropHandlerEffect
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    Napier.base(DebugAntilog())
    initKoin()
    ComposeViewport {
        WebDropHandlerEffect()
        App()
    }
}
