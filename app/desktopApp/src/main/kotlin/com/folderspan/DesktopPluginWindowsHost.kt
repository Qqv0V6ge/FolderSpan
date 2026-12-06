package com.folderspan

import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.Window
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.folderspan.composeapp.generated.resources.Res
import com.folderspan.composeapp.generated.resources.app_icon
import com.folderspan.utils.DesktopDpiSupport
import org.jetbrains.compose.resources.painterResource
import java.awt.EventQueue
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

internal fun desktopPluginInitialWindowSize(scale: Float) = DpSize(960.dp * scale, 680.dp * scale)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopPluginWindowsHost(
    startupSystemScale: Float?,
    onOpenMainApp: (PluginMainRecoveryRoute?) -> Unit,
) {
    val sessions by desktopPluginWindows.collectAsState()
    val initialWindowScale = remember(startupSystemScale) { DesktopDpiSupport.resolveWindowSizeScale(startupSystemScale) }
    for (session in sessions) key(session.instanceId) {
        var title by remember { mutableStateOf(session.target.pluginId) }
        var iconBytes by remember { mutableStateOf<ByteArray?>(null) }
        val icon = remember(iconBytes) {
            iconBytes?.let { bytes ->
                runCatching { ImageIO.read(ByteArrayInputStream(bytes))?.toComposeImageBitmap() }
                    .getOrNull()?.let(::BitmapPainter)
            }
        }
        var minimumWindowScale by remember { mutableFloatStateOf(initialWindowScale) }
        val windowState = rememberWindowState(
            initialBoundsProvider = WindowBoundsProvider(
                positionProvider = WindowPositionProvider.Default,
                sizeProvider = WindowSizeProvider.Fixed(desktopPluginInitialWindowSize(initialWindowScale)),
            ),
        )
        val closeWindow = { closeDesktopPluginWindow(session) }
        Window(
            title = title,
            icon = icon ?: painterResource(Res.drawable.app_icon),
            state = windowState,
            minSize = DpSize(360.dp * minimumWindowScale, 480.dp * minimumWindowScale),
            onCloseRequest = closeWindow,
        ) {
            LaunchedEffect(window, session.focusRequests) {
                if (session.focusRequests == 0L) return@LaunchedEffect
                EventQueue.invokeLater {
                    if (window.isDisplayable) bringDesktopWindowToFront(window)
                }
            }
            val systemScale = rememberWindowSystemScale(window, startupSystemScale)
            val windowSizeScale = DesktopDpiSupport.resolveWindowSizeScale(systemScale, LocalDensity.current.density)
            SideEffect { minimumWindowScale = windowSizeScale }
            ProvideDesktopDensity(systemScale) {
                PluginStandaloneWindowContent(
                    target = session.target,
                    hostId = "desktop:${session.target.containerKey}",
                    isWindowFocused = LocalWindowInfo.current.isWindowFocused,
                    onCloseContainer = closeWindow,
                    onOpenMainRecovery = onOpenMainApp,
                    onMetadataChanged = { pageTitle, pluginName, bytes ->
                        title = "$pageTitle - $pluginName"
                        if (!iconBytes.contentEquals(bytes)) iconBytes = bytes
                    },
                )
            }
        }
    }
}
