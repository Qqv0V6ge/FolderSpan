package app.filemanager

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
import app.filemanager.ui.tray.FileManagerTray
import app.filemanager.utils.DesktopDpiSupport
import app.filemanager.utils.DesktopFileDropHandler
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
import kotlin.math.roundToInt

fun main() {
    Napier.base(DebugAntilog())
    val startupSystemScale = DesktopDpiSupport.readSystemScale()
    DesktopDpiSupport.applyDesktopUiScaleProperty(systemScale = startupSystemScale)

    application {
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
            onRequestNewDevice = { item -> trayConnectDevice = item },
            onExit = { exitApplication() }
        )

        val windowScale = remember { startupSystemScale ?: 1f }

        Window(
            title = "FileManager",
            icon = painterResource(Res.drawable.tray_icon),
            state = rememberWindowState(
                width = 800.dp * windowScale,
                height = 600.dp * windowScale,
            ),
            visible = isWindowVisible,
            onCloseRequest = {
                if (isTraySupported) {
                    isWindowVisible = false
                } else {
                    exitApplication()
                }
            },
        ) {
            ProvideDesktopDensity(systemScale = windowScale) {
                val currentDensity = LocalDensity.current

                LaunchedEffect(window) {
                    appWindow = window
                }

                DisposableEffect(window, currentDensity.density) {
                    window.minimumSize = Dimension(
                        (350 * currentDensity.density).roundToInt(),
                        (600 * currentDensity.density).roundToInt()
                    )
                    onDispose { }
                }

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
        }

        LaunchedEffect(Unit) {
            launch(Dispatchers.IO) {
                startFileShareService()
            }
        }
    }
}

@Composable
private fun ProvideDesktopDensity(
    systemScale: Float,
    content: @Composable () -> Unit
) {
    val baseDensity = LocalDensity.current
    val overrideDensity = remember(systemScale, baseDensity.density) {
        DesktopDpiSupport.resolveDensityOverride(
            currentDensity = baseDensity.density,
            systemScale = systemScale
        )
    }

    if (overrideDensity == null) {
        content()
        return
    }

    val density = remember(overrideDensity, baseDensity.fontScale) {
        Density(density = overrideDensity, fontScale = baseDensity.fontScale)
    }

    CompositionLocalProvider(LocalDensity provides density) {
        content()
    }
}
