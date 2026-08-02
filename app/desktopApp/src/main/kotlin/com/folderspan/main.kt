package com.folderspan

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.folderspan.cleanup.ApplicationDataCleanup
import com.folderspan.di.initKoin
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.server.startBackgroundShareServices
import com.folderspan.ui.components.drawer.DeviceConnectNewDialog
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.HomeState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.tray.FolderSpanTray
import com.folderspan.utils.DesktopDpiSupport
import com.folderspan.utils.DesktopFileDropHandler
import com.folderspan.composeapp.generated.resources.Res
import com.folderspan.composeapp.generated.resources.tray_icon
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
import strings.AppStrings

fun main() {
    ApplicationDataCleanup.completePendingCleanup().onFailure { error ->
        System.err.println("FolderSpan local data cleanup failed: ${error.message}")
    }
    Napier.base(DebugAntilog())
    val startupSystemScale = DesktopDpiSupport.readSystemScale()
    DesktopDpiSupport.applyDesktopUiScaleProperty(systemScale = startupSystemScale)

    application {
        initKoin()

        val fileState = remember { GlobalContext.get().get<FileState>() }
        val fileShareState = remember { GlobalContext.get().get<FileShareState>() }
        val homeState = remember { GlobalContext.get().get<HomeState>() }
        val settingsState = remember { GlobalContext.get().get<SettingsState>() }
        val resolvedLanguage by settingsState.resolvedAppLanguage.collectAsState()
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
        }

        key(resolvedLanguage) {
            FolderSpanTray(
                isTraySupported = isTraySupported,
                onOpenApp = openApp,
                onRequestNewDevice = { item -> trayConnectDevice = item },
                onExit = { exitApplication() },
            )
        }

        val windowScale = remember { startupSystemScale ?: 1f }

        Window(
            title = AppStrings.app_name,
            icon = painterResource(Res.drawable.tray_icon),
            state = rememberWindowState(
                width = 800.dp,
                height = 600.dp,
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
        }

        LaunchedEffect(Unit) {
            launch(Dispatchers.IO) {
                startBackgroundShareServices(fileShareState)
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
