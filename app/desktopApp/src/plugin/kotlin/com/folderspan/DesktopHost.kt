package com.folderspan

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.UiComposable
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowPlacement
import com.folderspan.clipboard.DesktopClipboardBinding
import com.folderspan.clipboard.DesktopClipboardKeys
import com.folderspan.clipboard.LocalDesktopClipboardKeys
import com.folderspan.ui.effects.LocalDesktopWindowForeground
import com.folderspan.ui.screen.plugin.configureDesktopPluginVideoPreview
import com.folderspan.ui.screen.plugin.LocalVideoFullscreen
import com.folderspan.ui.state.file.FileDropSessionRegistry
import dev.nucleusframework.application.Window
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.tao.LocalWindowExceptionHandlerFactory
import dev.nucleusframework.window.tao.TaoApplication
import dev.nucleusframework.window.tao.WindowExceptionHandlerFactory
import dev.nucleusframework.window.tao.taoPayload
import dev.nucleusframework.window.tao.v2.rememberWindowStateWithBounds
import kotlinx.coroutines.launch
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent

// Tao tracks per-monitor density and expresses window geometry in logical pixels.
internal fun readDesktopStartupScale(): Float? = null

internal fun runDesktopApplication(args: Array<String>, content: @Composable (() -> Unit) -> Unit) {
    configureDesktopPluginVideoPreview(desktopVideoUnavailableReason())
    if (!System.getenv("APPIMAGE").isNullOrBlank()) {
        System.setProperty("nucleus.app.linux.desktop.entry.id", "folderspan")
    }
    nucleusApplication(
        args,
        enableSingleInstance = false, // The runtime lock is shared with the Headless host.
        exitProcessOnExit = false,
        initializeFileKit = false,
    ) { content(::exitApplication) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopHostWindow(
    title: String,
    icon: Painter,
    @Suppress("UNUSED_PARAMETER") startupSystemScale: Float?,
    size: DpSize,
    minSize: DpSize,
    visible: Boolean = true,
    focusRequests: Long = 0L,
    drop: DesktopWindowDrop? = null,
    onClose: () -> Unit,
    onSystemQuit: (() -> Unit)? = null,
    onFailure: ((Throwable) -> Unit)? = null,
    content: @Composable @UiComposable () -> Unit,
) {
    val state = rememberWindowStateWithBounds(initialSize = size)
    val clipboardKeys = remember { DesktopClipboardKeys() }
    val hiddenPosition = remember { mutableStateOf<DpOffset?>(null) }
    val scope = rememberCoroutineScope()
    val currentFailure by rememberUpdatedState(onFailure)
    val defaultHandler = LocalWindowExceptionHandlerFactory.current
    val handler = remember(defaultHandler, scope) {
        WindowExceptionHandlerFactory { window ->
            WindowExceptionHandler { error ->
                val recover = currentFailure
                if (recover == null) defaultHandler.exceptionHandler(window).onException(error)
                else scope.launch { recover(error) }
            }
        }
    }
    CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides handler) {
        Window(
            title = title,
            icon = icon,
            state = state,
            visible = visible,
            minSize = minSize,
            onCloseRequest = {
                if (TaoApplication.isQuitting && onSystemQuit != null) {
                    onSystemQuit()
                } else {
                    if (desktopIsLinux && state.isInitialized && state.placement == WindowPlacement.Floating) {
                        hiddenPosition.value = state.position
                    }
                    onClose()
                }
            },
            onKeyEvent = clipboardKeys::handleKey,
        ) {
            LaunchedEffect(nucleusWindow, focusRequests) {
                if (focusRequests != 0L && visible) {
                    nucleusWindow.show()
                    nucleusWindow.setMinimized(false)
                    // X11 window managers may relocate a withdrawn window when it is shown again.
                    hiddenPosition.value?.let { position ->
                        nucleusWindow.unsafe.taoWindow?.setOuterPosition(
                            position.x.value.toDouble(), position.y.value.toDouble(),
                        )
                        hiddenPosition.value = null
                    }
                    nucleusWindow.requestFocus()
                }
            }
            val minimized by nucleusWindow.minimizedFlow.collectAsState()
            val enterFullscreen: () -> (() -> Unit) = remember(state) {
                {
                    val previous = state.placement
                    state.requestPlacement(WindowPlacement.Fullscreen)
                    val restore: () -> Unit = { state.requestPlacement(previous) }
                    restore
                }
            }
            CompositionLocalProvider(
                LocalVideoFullscreen provides enterFullscreen,
                LocalDesktopWindowForeground provides (visible && !minimized),
                LocalDesktopClipboardKeys provides clipboardKeys,
            ) {
                if (drop != null) DesktopClipboardBinding()
                Box(Modifier.fillMaxSize().desktopWindowDrop(drop)) { content() }
            }
        }
    }
}

private val desktopIsLinux = System.getProperty("os.name").startsWith("Linux", ignoreCase = true)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.desktopWindowDrop(drop: DesktopWindowDrop?): Modifier {
    if (drop == null) return this
    val target = remember(drop) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) = onMoved(event)

            override fun onMoved(event: DragAndDropEvent) {
                val point = (event.nativeEvent as? DropTargetDragEvent)?.location ?: return
                moveFileDrag(event, point.x, point.y)
            }

            override fun onExited(event: DragAndDropEvent) = FileDropSessionRegistry.end()
            override fun onEnded(event: DragAndDropEvent) = FileDropSessionRegistry.end()

            override fun onDrop(event: DragAndDropEvent): Boolean {
                val point = (event.nativeEvent as? DropTargetDropEvent)?.location ?: return false
                moveFileDrag(event, point.x, point.y)
                return drop.accept { event.awtTransferable }
            }
        }
    }
    return dragAndDropTarget(shouldStartDragAndDrop = { it.taoPayload != null }, target = target)
}

@OptIn(ExperimentalComposeUiApi::class)
private fun moveFileDrag(event: DragAndDropEvent, x: Int, y: Int) {
    if (event.taoPayload?.files?.isNotEmpty() == true) {
        FileDropSessionRegistry.moveExternal(x.toFloat(), y.toFloat())
    }
}
