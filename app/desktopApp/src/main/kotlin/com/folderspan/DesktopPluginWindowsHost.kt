package com.folderspan

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.folderspan.composeapp.generated.resources.Res
import com.folderspan.composeapp.generated.resources.app_icon
import com.folderspan.utils.LogKit
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.GlobalContext
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

internal fun desktopPluginInitialWindowSize(scale: Float) = DpSize(960.dp * scale, 680.dp * scale)

@Composable
internal fun DesktopPluginWindowsHost(
    startupSystemScale: Float?,
    onOpenMainApp: (PluginMainRecoveryRoute?) -> Unit,
) {
    val sessions by desktopPluginWindows.collectAsState()
    for (session in sessions) key(session.instanceId) {
        var title by remember { mutableStateOf(session.target.pluginId) }
        var iconBytes by remember { mutableStateOf<ByteArray?>(null) }
        val icon = remember(iconBytes) {
            iconBytes?.let { bytes ->
                runCatching { ImageIO.read(ByteArrayInputStream(bytes))?.toComposeImageBitmap() }
                    .getOrNull()?.let(::BitmapPainter)
            }
        }
        val closeWindow = { closeDesktopPluginWindow(session) }
        DesktopHostWindow(
            title = title,
            icon = icon ?: painterResource(Res.drawable.app_icon),
            startupSystemScale = startupSystemScale,
            size = desktopPluginInitialWindowSize(1f),
            minSize = DpSize(360.dp, 480.dp),
            focusRequests = session.focusRequests,
            onClose = closeWindow,
            onFailure = { throwable ->
                LogKit.e("插件窗口渲染异常: ${session.target.pluginId}/${session.target.pageId}", throwable)
                GlobalContext.getOrNull()?.let { recoverDesktopPluginWindowCrash(it, session) }
                    ?: closeDesktopPluginWindow(session)
            },
        ) {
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
