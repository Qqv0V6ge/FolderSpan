package app.filemanager

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.filemanager.App
import app.filemanager.di.initKoin
import app.filemanager.service.http.startFileShareService
import app.filemanager.ui.state.file.FileState
import app.filemanager.utils.DesktopFileDropHandler
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.awt.Dimension

@OptIn(DelicateCoroutinesApi::class)
fun main() = application {
    Napier.base(DebugAntilog())
    initKoin()

    Window(
        title = "FileManager",
        state = rememberWindowState(width = 800.dp, height = 600.dp),
        onCloseRequest = ::exitApplication,
    ) {
        window.minimumSize = Dimension(350, 600)

        val fileState = remember { GlobalContext.get().get<FileState>() }

        DisposableEffect(fileState, window) {
            val dispose = DesktopFileDropHandler.install(window, fileState)
            onDispose { dispose() }
        }

        App()
    }

    GlobalScope.launch(Dispatchers.IO) {
        startFileShareService()
    }
}
