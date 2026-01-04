package app.filemanager

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.filemanager.App
import app.filemanager.di.initKoin
import app.filemanager.service.http.startFileShareService
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.DesktopFileDropHandler
import com.kdroid.composetray.tray.api.Tray
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.awt.Dimension
import java.awt.Window as AwtWindow

@OptIn(DelicateCoroutinesApi::class)
fun main() = application {
    Napier.base(DebugAntilog())
    initKoin()

    val mainState = remember { GlobalContext.get().get<MainState>() }
    var isWindowVisible by remember { mutableStateOf(true) }
    var appWindow: AwtWindow? by remember { mutableStateOf(null) }
    val openApp = {
        isWindowVisible = true
        appWindow?.apply {
            isVisible = true
            toFront()
            requestFocus()
        }
    }
    val openFileShare = {
        openApp()
        mainState.requestOpenScreen(FileShareScreen)
    }

    val trayIconUrl = remember { object {}.javaClass.getResource("/tray_icon.png") }
    if (trayIconUrl != null) {
        Tray(
            iconPath = trayIconUrl.toString(),
            tooltip = "FileManager",
            primaryAction = { openApp() }
        ) {
            Item(label = "简易分享") { openFileShare() }
            Divider()
            Item(label = "退出") {
                dispose()
                exitApplication()
            }
        }
    }

    Window(
        title = "FileManager",
        icon = painterResource("tray_icon.png"),
        state = rememberWindowState(width = 800.dp, height = 600.dp),
        visible = isWindowVisible,
        onCloseRequest = {
            if (trayIconUrl != null) {
                isWindowVisible = false
            } else {
                exitApplication()
            }
        },
    ) {
        LaunchedEffect(window) {
            appWindow = window
        }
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
