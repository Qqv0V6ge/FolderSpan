package com.folderspan

import com.folderspan.clipboard.ClipboardTextOpenBus
import androidx.compose.runtime.*
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.pollSystemTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.application
import androidx.compose.ui.window.v2.Window
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.folderspan.cleanup.ApplicationDataCleanup
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.di.initKoin
import com.folderspan.notification.LocalNotifier
import com.folderspan.notification.initializeDesktopNotificationBackend
import com.folderspan.runtime.acquireRuntimeLockOrNull
import com.folderspan.runtime.exitIfRuntimeLocked
import com.folderspan.runtime.startFolderSpanRuntime
import com.folderspan.runtime.installRuntimeShutdownHook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.ui.components.drawer.DeviceConnectNewDialog
import com.folderspan.ui.navigation.matchesScreen
import com.folderspan.ui.screen.file.CopyDestinationScreen
import com.folderspan.ui.screen.file.LocalCopyDestinationWindow
import com.folderspan.ui.navigator.CopyDestinationWindowContent
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.state.file.CopyDestinationRequest
import com.folderspan.ui.screen.file.share.FileShareScreen
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.ClipboardUrlDownloadCoordinator
import com.folderspan.ui.state.file.normalizeShareListDropFiles
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.HomeState
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.tray.FolderSpanTray
import com.folderspan.utils.DesktopDpiSupport
import com.folderspan.utils.DesktopFileDropHandler
import com.folderspan.utils.awaitDatabaseReady
import com.folderspan.composeapp.generated.resources.Res
import com.folderspan.composeapp.generated.resources.app_icon
import com.mmk.kmpnotifier.KMPNotifier
import com.mmk.kmpnotifier.local.LocalNotifications
import com.mmk.kmpnotifier.notification.configuration.NotificationPlatformConfiguration
import com.folderspan.utils.installAppLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.GlobalContext
import java.awt.EventQueue
import java.awt.SystemTray
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener
import java.io.File
import com.folderspan.utils.MacAppStoreAccess
import java.nio.file.Files
import strings.AppStrings
import java.awt.Window as AwtWindow

private var desktopNotificationsInitialized = false

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    MacAppStoreAccess.initializeContainer()
    // The app and tray share the platform theme observer instead of polling per window.
    ComposeUiFlags.pollSystemTheme = false

    installAppLogging()
    val instanceLock = acquireRuntimeLockOrNull()
    exitIfRuntimeLocked(instanceLock)
    val startupSystemScale = DesktopDpiSupport.readSystemScale()
    val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var runtimeJob: Job? = null
    var shutdownHook: Thread? = null
    try {
        ApplicationDataCleanup.completePendingCleanup().getOrThrow()
        MacAppStoreAccess.restoreDirectories()
        initKoin()
        val ready = CompletableDeferred<Unit>()
        val job = runtimeScope.launch(start = CoroutineStart.LAZY) {
            startFolderSpanRuntime(onStarted = { ready.complete(Unit) }) {
                runAppBusinessServices(GlobalContext.get())
            }
        }
        runtimeJob = job
        job.invokeOnCompletion { error ->
            if (!ready.isCompleted) ready.completeExceptionally(error ?: IllegalStateException("Runtime stopped before startup"))
        }
        shutdownHook = installRuntimeShutdownHook(job, instanceLock)
        job.start()
        runBlocking { ready.await() }
    application {

        val koin = remember { GlobalContext.get() }
        val externalPathArguments = remember(args) { args.toList() }
        var platformRuntimeReady by remember { mutableStateOf(false) }
        var isWindowVisible by remember { mutableStateOf(true) }
        var appWindow: AwtWindow? by remember { mutableStateOf(null) }
        val copyWindows = remember { mutableStateListOf<CopyDestinationRequest>() }
        val openCopyWindow: (CopyDestinationRequest) -> Unit = { copyWindows.add(it) }
        fun dismissMainCopyDraft() {
            val nav = koin.get<MainState>().navigator ?: return
            val copyIndex = nav.routes.indexOfFirst { route -> route is AppRoute.Payload && AppRoutePayloadStore.resolve(route) is CopyDestinationScreen }
            if (copyIndex > 0) while (nav.routes.size > copyIndex) nav.pop()
        }
        val initialWindowScale = remember { DesktopDpiSupport.resolveWindowSizeScale(startupSystemScale) }
        var activeWindowScale by remember { mutableFloatStateOf(initialWindowScale) }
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

        val windowState = rememberWindowState(
            initialBoundsProvider = WindowBoundsProvider(
                positionProvider = WindowPositionProvider.Default,
                sizeProvider = WindowSizeProvider.Fixed(
                    DpSize(
                        width = 800.dp * initialWindowScale,
                        height = 600.dp * initialWindowScale,
                    )
                ),
            ),
        )
        val minimumWindowScale = activeWindowScale

        Window(
            title = AppStrings.app_name,
            icon = painterResource(Res.drawable.app_icon),
            state = windowState,
            visible = isWindowVisible,
            minSize = DpSize(
                width = 350.dp * minimumWindowScale,
                height = 600.dp * minimumWindowScale,
            ),
            onCloseRequest = {
                dismissMainCopyDraft()
                if (isTraySupported || copyWindows.isNotEmpty()) {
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
            val windowSizeScale = DesktopDpiSupport.resolveWindowSizeScale(
                systemScale = windowScale,
                nativeScale = LocalDensity.current.density
            )
            SideEffect {
                activeWindowScale = windowSizeScale
            }
            ProvideDesktopDensity(systemScale = windowScale) {
                LaunchedEffect(window) {
                    appWindow = window
                }

                CompositionLocalProvider(LocalCopyDestinationWindow provides openCopyWindow) {
                App(
                    onFirstFrameRendered = {
                        initializeDesktopNotifications()
                        platformRuntimeReady = true
                    },
                )
                }

                if (platformRuntimeReady) {
                    val fileState = remember(koin) { koin.get<FileState>() }
                    val homeState = remember(koin) { koin.get<HomeState>() }

                    DisposableEffect(fileState, homeState, window) {
                        val dispose = DesktopFileDropHandler.install(
                            window, fileState, homeState, ClipboardTextOpenBus::publish,
                        )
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

        copyWindows.toList().forEach { request ->
            key(request.state.requestId) {
                val copyState = rememberWindowState(initialBoundsProvider = WindowBoundsProvider(
                    positionProvider = WindowPositionProvider.Default,
                    sizeProvider = WindowSizeProvider.Fixed(DpSize(900.dp * initialWindowScale, 640.dp * initialWindowScale)),
                ))
                var copyScale by remember { mutableFloatStateOf(initialWindowScale) }
                val closeCopyWindow = {
                    request.close()
                    copyWindows.remove(request)
                    if (copyWindows.isEmpty() && !isWindowVisible && !isTraySupported) exitApplication()
                }
                DisposableEffect(request) { onDispose { request.close() } }
                Window(title = AppStrings.copy_destination_title, icon = painterResource(Res.drawable.app_icon), state = copyState,
                    minSize = DpSize(320.dp * copyScale, 360.dp * copyScale), onCloseRequest = closeCopyWindow) {
                    val scale = rememberWindowSystemScale(window, startupSystemScale)
                    val sizeScale = DesktopDpiSupport.resolveWindowSizeScale(scale, LocalDensity.current.density)
                    SideEffect { copyScale = sizeScale }
                    RecoverCopyWindowVisibility(window)
                    ProvideDesktopDensity(scale) {
                        CompositionLocalProvider(LocalCopyDestinationWindow provides openCopyWindow) {
                            CopyDestinationWindowContent(request, closeCopyWindow)
                        }
                    }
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

            val clipboardUrlDownloadCoordinator = remember(koin) {
                koin.get<ClipboardUrlDownloadCoordinator>()
            }
            DisposableEffect(clipboardUrlDownloadCoordinator) {
                onDispose { clipboardUrlDownloadCoordinator.teardown() }
            }

            val mainState = remember(koin) { koin.get<MainState>() }
            LaunchedEffect(externalPathArguments) {
                val entries = withContext(Dispatchers.IO) {
                    resolveDesktopExternalEntries(externalPathArguments)
                }
                if (entries.isNotEmpty()) {
                    fileShareState.updateIncomingFiles(normalizeShareListDropFiles(entries))
                    if (fileShareState.incomingFiles.isNotEmpty() &&
                        !mainState.currentRoute.matchesScreen(FileShareScreen)
                    ) {
                        mainState.requestOpenScreen(FileShareScreen)
                    }
                }
            }
        }
    }
    } finally {
        runtimeJob?.cancel()
        runBlocking { runtimeJob?.join() }
        runtimeScope.cancel()
        shutdownHook?.let { hook -> runCatching { Runtime.getRuntime().removeShutdownHook(hook) } }
        instanceLock?.close()
    }
}

private fun resolveDesktopExternalEntries(arguments: List<String>): List<FileSimpleInfo> {
    val seen = mutableSetOf<String>()
    return arguments.mapNotNull { argument ->
        val file = File(argument)
        if (!file.isFile || !file.canRead()) return@mapNotNull null
        val normalizedPath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        if (!seen.add(normalizedPath)) return@mapNotNull null
        val modifiedAt = file.lastModified().coerceAtLeast(0L)
        FileSimpleInfo(
            name = file.name.ifBlank { "external-file" },
            isDirectory = false,
            isHidden = file.isHidden,
            path = normalizedPath,
            mineType = runCatching { Files.probeContentType(file.toPath()) }.getOrNull().orEmpty(),
            size = file.length().coerceAtLeast(0L),
            createdDate = modifiedAt,
            updatedDate = modifiedAt,
        )
    }
}

private fun initializeDesktopNotifications() {
    if (desktopNotificationsInitialized) return
    desktopNotificationsInitialized = true
    KMPNotifier.initialize(
        NotificationPlatformConfiguration.Desktop(notificationIconPath = null),
        LocalNotifications,
    )
    initializeDesktopNotificationBackend()
    LocalNotifier.initialize(askPermissionOnStart = false)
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
