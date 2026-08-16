package com.folderspan

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.folderspan.cleanup.ApplicationDataCleanup
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.di.initKoin
import com.folderspan.notification.LocalNotifier
import com.folderspan.notification.initializeDesktopNotificationBackend
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.server.startBackgroundShareServices
import com.folderspan.ui.components.drawer.DeviceConnectNewDialog
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.HomeState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.theme.ProvideDesktopSystemTheme
import com.folderspan.ui.tray.FolderSpanTray
import com.folderspan.utils.DesktopDpiSupport
import com.folderspan.utils.DesktopFileDropHandler
import com.folderspan.utils.awaitDatabaseReady
import com.folderspan.composeapp.generated.resources.Res
import com.folderspan.composeapp.generated.resources.app_icon
import com.mmk.kmpnotifier.KMPNotifier
import com.mmk.kmpnotifier.local.LocalNotifications
import com.mmk.kmpnotifier.notification.configuration.NotificationPlatformConfiguration
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.GlobalContext
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.SystemTray
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener
import java.io.File
import java.nio.file.Files
import kotlin.math.roundToInt
import strings.AppStrings
import java.awt.Window as AwtWindow

private var desktopNotificationsInitialized = false

fun main() {
    ApplicationDataCleanup.completePendingCleanup().onFailure { error ->
        System.err.println("FolderSpan local data cleanup failed: ${error.message}")
    }
    Napier.base(DebugAntilog())
    val startupSystemScale = DesktopDpiSupport.readSystemScale()
    DesktopDpiSupport.applyDesktopUiScaleProperty(systemScale = startupSystemScale)

    application {
        initKoin()

        val koin = remember { GlobalContext.get() }
        var platformRuntimeReady by remember { mutableStateOf(false) }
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

        val initialWindowScale = startupSystemScale ?: 1f
        val windowState = rememberWindowState(
            width = 800.dp * initialWindowScale,
            height = 600.dp * initialWindowScale,
        )

        ProvideDesktopSystemTheme {
            Window(
                title = AppStrings.app_name,
                icon = painterResource(Res.drawable.app_icon),
                state = windowState,
                visible = isWindowVisible,
                onCloseRequest = {
                    if (isTraySupported) {
                        isWindowVisible = false
                    } else {
                        exitApplication()
                    }
                },
            ) {
                val windowScale = rememberWindowSystemScale(
                    window = window,
                    startupSystemScale = startupSystemScale
                )
                SynchronizeDesktopWindowScale(
                    window = window,
                    windowState = windowState,
                    systemScale = windowScale,
                    initialWindowScale = initialWindowScale
                )

                ProvideDesktopDensity(systemScale = windowScale) {
                    LaunchedEffect(window) {
                        appWindow = window
                    }

                    App(
                        onFirstFrameRendered = {
                            initializeDesktopNotifications()
                            platformRuntimeReady = true
                        },
                    )

                    if (platformRuntimeReady) {
                        val fileState = remember(koin) { koin.get<FileState>() }
                        val homeState = remember(koin) { koin.get<HomeState>() }

                        DisposableEffect(fileState, homeState, window) {
                            val dispose = DesktopFileDropHandler.install(window, fileState, homeState)
                            onDispose { dispose() }
                        }
                    }

                    val pendingDevice = trayConnectDevice
                    if (platformRuntimeReady && pendingDevice != null) {
                        val connectScope = rememberCoroutineScope()
                        val database = remember(koin) { koin.get<FolderSpanDatabase>() }
                        val deviceState = remember(koin) { koin.get<DeviceState>() }
                        DeviceConnectNewDialog(
                            socketDevice = pendingDevice,
                            onConnect = { isAuto ->
                                connectScope.launch {
                                    database.deviceConnectQueries.upsert(
                                        id = pendingDevice.id,
                                        connectionType = if (isAuto) {
                                            DeviceConnectType.AUTO_CONNECT
                                        } else {
                                            DeviceConnectType.WAITING
                                        },
                                        category = DeviceCategory.CLIENT,
                                        roleId = -1L,
                                    ).awaitDatabaseReady()
                                    deviceState.updateSocketDeviceConnectType(pendingDevice, ConnectType.Loading)
                                    deviceState.connectInBackground(pendingDevice)
                                    trayConnectDevice = null
                                }
                            },
                            onCancel = { trayConnectDevice = null },
                        )
                    }
                }
            }

            if (platformRuntimeReady) {
                val settingsState = remember(koin) { koin.get<SettingsState>() }
                val resolvedLanguage by settingsState.resolvedAppLanguage.collectAsState()

                key(resolvedLanguage) {
                    FolderSpanTray(
                        isTraySupported = isTraySupported,
                        onOpenApp = openApp,
                        onRequestNewDevice = { item -> trayConnectDevice = item },
                        onExit = { exitApplication() },
                    )
                }

                val fileShareState = remember(koin) { koin.get<FileShareState>() }
                LaunchedEffect(fileShareState) {
                    launch(Dispatchers.IO) {
                        startBackgroundShareServices(fileShareState)
                    }
                }
            }
        }
    }
}

private fun initializeDesktopNotifications() {
    if (desktopNotificationsInitialized) return
    desktopNotificationsInitialized = true
    val notificationIconPath = resolveNotificationIconPath()
    KMPNotifier.initialize(
        NotificationPlatformConfiguration.Desktop(notificationIconPath = notificationIconPath),
        LocalNotifications,
    )
    initializeDesktopNotificationBackend(notificationIconPath)
    LocalNotifier.initialize(askPermissionOnStart = false)
}

private fun resolveNotificationIconPath(): String? {
    val resource = object {}.javaClass.getResource("/packaging/icon-512.png") ?: return null
    if (resource.protocol == "file") {
        return runCatching { File(resource.toURI()).absolutePath }.getOrNull()
    }
    return runCatching {
        val temporaryIcon = Files.createTempFile("folderspan-notification-", ".png").toFile()
        temporaryIcon.deleteOnExit()
        resource.openStream().use { input ->
            temporaryIcon.outputStream().use { output -> input.copyTo(output) }
        }
        temporaryIcon.absolutePath
    }.getOrNull()
}

@Composable
private fun SynchronizeDesktopWindowScale(
    window: AwtWindow,
    windowState: WindowState,
    systemScale: Float?,
    initialWindowScale: Float
) {
    val targetScale = systemScale ?: initialWindowScale
    var appliedScale by remember(window) { mutableFloatStateOf(initialWindowScale) }

    LaunchedEffect(window, windowState, targetScale) {
        DesktopDpiSupport.resolveWindowResizeRatio(
            currentScale = appliedScale,
            targetScale = targetScale
        )?.let { resizeRatio ->
            val currentSize = windowState.size
            if (currentSize.width.value.isFinite() && currentSize.height.value.isFinite()) {
                windowState.size = DpSize(
                    width = currentSize.width * resizeRatio,
                    height = currentSize.height * resizeRatio
                )
            }
        }

        window.minimumSize = Dimension(
            (350 * targetScale).roundToInt(),
            (600 * targetScale).roundToInt()
        )
        appliedScale = targetScale
    }
}

@Composable
private fun rememberWindowSystemScale(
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

        onDispose {
            refreshJob?.cancel()
            window.removePropertyChangeListener("graphicsConfiguration", graphicsConfigurationListener)
            window.removeComponentListener(componentListener)
            window.removeWindowFocusListener(focusListener)
        }
    }

    return systemScale
}

@Composable
private fun ProvideDesktopDensity(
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
