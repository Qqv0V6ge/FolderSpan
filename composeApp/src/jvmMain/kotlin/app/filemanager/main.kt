package app.filemanager

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.filemanager.di.initKoin
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.server.startFileShareService
import app.filemanager.ui.components.drawer.DeviceConnectNewDialog
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.HomeState
import app.filemanager.utils.DesktopFileDropHandler
import app.filemanager.ui.tray.FileManagerTray
import filemanager.composeapp.generated.resources.Res
import filemanager.composeapp.generated.resources.tray_icon
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.GlobalContext
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.SystemTray
import java.awt.Window as AwtWindow

fun main() = application {
    Napier.base(DebugAntilog())
    initKoin()

    val fileState = remember { GlobalContext.get().get<FileState>() }
    val homeState = remember { GlobalContext.get().get<HomeState>() }
    var isWindowVisible by remember { mutableStateOf(true) }
    var appWindow: AwtWindow? by remember { mutableStateOf(null) }
    var trayConnectDevice by remember { mutableStateOf<SocketDevice?>(null) }
    val isTraySupported = remember { SystemTray.isSupported() }
    val openApp = {
        EventQueue.invokeLater {
            isWindowVisible = true
            appWindow?.apply {
                isVisible = true
                toFront()
                requestFocus()
            }
        }
        Unit
    }
    FileManagerTray(
        isTraySupported = isTraySupported,
        onOpenApp = openApp,
        onRequestNewDevice = { item ->  trayConnectDevice = item },
        onExit = { exitApplication() }
    )

    Window(
        title = "FileManager",
        icon = painterResource(Res.drawable.tray_icon),
        state = rememberWindowState(width = 800.dp, height = 600.dp),
        visible = isWindowVisible,
        onCloseRequest = {
            if (isTraySupported) {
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

        DisposableEffect(fileState, homeState, window) {
            val dispose = DesktopFileDropHandler.install(window, fileState, homeState)
            onDispose { dispose() }
        }

        App()

        if (trayConnectDevice != null) {
            DeviceConnectNewDialog(
                trayConnectDevice!!,
                onCancel = { trayConnectDevice = null },
            )
        }
    }

    LaunchedEffect(Unit) {
        launch(Dispatchers.IO) {
            startFileShareService()
        }
    }
}
