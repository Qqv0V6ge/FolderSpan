package com.folderspan

import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.UiComposable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.application
import androidx.compose.ui.window.v2.Window
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.folderspan.clipboard.ClipboardTextOpenBus
import com.folderspan.utils.DesktopDpiSupport
import com.folderspan.utils.DesktopFileDropHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.EventQueue
import java.awt.Frame
import java.awt.SystemTray
import java.awt.Window as AwtWindow
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener

internal fun readDesktopStartupScale(): Float? = DesktopDpiSupport.readSystemScale()

internal fun runDesktopApplication(@Suppress("UNUSED_PARAMETER") args: Array<String>, content: @Composable (() -> Unit) -> Unit) =
    application(exitProcessOnExit = false) {
        val app = this
        CompositionLocalProvider(LocalDesktopAwtApplicationScope provides app) { content(app::exitApplication) }
    }

@Composable
internal fun desktopTrayAvailable(): Boolean = remember { SystemTray.isSupported() }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopHostWindow(
    title: String,
    icon: Painter,
    startupSystemScale: Float?,
    size: DpSize,
    minSize: DpSize,
    visible: Boolean = true,
    focusRequests: Long = 0L,
    drop: DesktopWindowDrop? = null,
    onClose: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onSystemQuit: (() -> Unit)? = null,
    onFailure: ((Throwable) -> Unit)? = null,
    content: @Composable @UiComposable () -> Unit,
) {
    val initialScale = remember(startupSystemScale) { DesktopDpiSupport.resolveWindowSizeScale(startupSystemScale) }
    var activeScale by remember { mutableFloatStateOf(initialScale) }
    val state = rememberWindowState(
        initialBoundsProvider = WindowBoundsProvider(
            positionProvider = WindowPositionProvider.Default,
            sizeProvider = WindowSizeProvider.Fixed(DpSize(size.width * initialScale, size.height * initialScale)),
        ),
    )
    val currentFailure by rememberUpdatedState(onFailure)
    val defaultHandler = LocalWindowExceptionHandlerFactory.current
    val handler = remember(defaultHandler) {
        WindowExceptionHandlerFactory { window ->
            WindowExceptionHandler { error ->
                val recover = currentFailure
                if (recover == null) defaultHandler.exceptionHandler(window).onException(error)
                else EventQueue.invokeLater { recover(error) }
            }
        }
    }
    CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides handler) {
        Window(
            title = title,
            icon = icon,
            state = state,
            visible = visible,
            minSize = DpSize(minSize.width * activeScale, minSize.height * activeScale),
            onCloseRequest = onClose,
        ) {
            LaunchedEffect(window, focusRequests) {
                if (focusRequests != 0L) {
                    val frame = window
                    frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
                    frame.isVisible = true
                    frame.toFront()
                    frame.requestFocus()
                }
            }
            if (drop != null) {
                DisposableEffect(window, drop) {
                    val dispose = DesktopFileDropHandler.install(
                        window, drop.fileState, drop.homeState, ClipboardTextOpenBus::publish,
                    )
                    onDispose { dispose() }
                }
            }
            val windowScale = rememberWindowSystemScale(window, startupSystemScale)
            val sizeScale = DesktopDpiSupport.resolveWindowSizeScale(windowScale, LocalDensity.current.density)
            SideEffect { activeScale = sizeScale }
            ProvideDesktopDensity(windowScale, content)
        }
    }
}

@Composable
internal fun rememberWindowSystemScale(
    window: AwtWindow,
    startupSystemScale: Float?
): Float? {
    var systemScale by remember(window, startupSystemScale) {
        mutableStateOf(startupSystemScale)
    }
    val coroutineScope = rememberCoroutineScope()

    DisposableEffect(window, startupSystemScale, coroutineScope) {
        var refreshJob: Job? = null

        fun updateFromWindow(fallbackSystemScale: Float?) {
            DesktopDpiSupport.readWindowScale(
                graphicsConfiguration = window.graphicsConfiguration,
                fallbackSystemScale = fallbackSystemScale
            )?.let { detectedScale ->
                systemScale = detectedScale
            }
        }

        fun requestSystemScaleRefresh(delayMillis: Long = 0L) {
            refreshJob?.cancel()
            refreshJob = coroutineScope.launch {
                if (delayMillis > 0L) delay(delayMillis)
                val refreshedSystemScale = withContext(Dispatchers.IO) {
                    DesktopDpiSupport.readSystemScale()
                }
                updateFromWindow(refreshedSystemScale ?: systemScale)
            }
        }

        val graphicsConfigurationListener = PropertyChangeListener { event ->
            if (event.propertyName != "graphicsConfiguration") return@PropertyChangeListener
            updateFromWindow(systemScale)
            requestSystemScaleRefresh()
        }
        val desktopScaleListener = PropertyChangeListener {
            requestSystemScaleRefresh()
        }
        val componentListener = object : ComponentAdapter() {
            override fun componentMoved(event: ComponentEvent) {
                updateFromWindow(systemScale)
                requestSystemScaleRefresh(delayMillis = 300L)
            }

            override fun componentShown(event: ComponentEvent) {
                updateFromWindow(systemScale)
                requestSystemScaleRefresh()
            }
        }
        val focusListener = object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent) {
                updateFromWindow(systemScale)
                requestSystemScaleRefresh()
            }
        }

        updateFromWindow(startupSystemScale)
        window.addPropertyChangeListener("graphicsConfiguration", graphicsConfigurationListener)
        window.addComponentListener(componentListener)
        window.addWindowFocusListener(focusListener)
        window.toolkit.addPropertyChangeListener("gnome.Gdk/WindowScalingFactor", desktopScaleListener)

        onDispose {
            refreshJob?.cancel()
            window.removePropertyChangeListener("graphicsConfiguration", graphicsConfigurationListener)
            window.removeComponentListener(componentListener)
            window.removeWindowFocusListener(focusListener)
            window.toolkit.removePropertyChangeListener("gnome.Gdk/WindowScalingFactor", desktopScaleListener)
        }
    }

    return systemScale
}

@Composable
internal fun ProvideDesktopDensity(
    systemScale: Float?,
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
