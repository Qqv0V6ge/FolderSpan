package com.folderspan

import androidx.compose.runtime.*
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.pollSystemTheme
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.folderspan.browser.DesktopBrowserDownloadInbox
import com.folderspan.browser.handleBrowserDownloadRegistration
import com.folderspan.browser.handleDesktopBrowserDownloadHost
import com.folderspan.browser.isDesktopBrowserDownloadHost
import com.folderspan.cleanup.ApplicationDataCleanup
import com.folderspan.cleanup.resolveDesktopApplicationDataDirectory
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
import com.folderspan.runtime.stopDesktopRuntime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.ui.components.drawer.DeviceConnectNewDialog
import com.folderspan.ui.navigation.matchesScreen
import com.folderspan.ui.screen.file.share.FileShareScreen
import com.folderspan.ui.screen.main.openUrlDownloadDraft
import com.folderspan.ui.screen.main.parseDownloadShareLink
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.ClipboardUrlDownloadCoordinator
import com.folderspan.ui.state.file.normalizeShareListDropFiles
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.HomeState
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.tray.FolderSpanTray
import com.folderspan.utils.LogKit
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.GlobalContext
import java.io.File
import com.folderspan.utils.MacAppStoreAccess
import java.nio.file.Files
import strings.AppStrings
import com.folderspan.utils.SettingsUtils
import kotlin.system.exitProcess

private var desktopNotificationsInitialized = false

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    try {
        desktopMain(args) { runDesktopPluginCliIfRequested(it) }
    } catch (failure: Throwable) {
        LogKit.e("桌面应用启动或运行失败", failure)
        exitProcess(1)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun desktopMain(args: Array<String>, pluginCommand: (Array<String>) -> Int?) {
    if (handleBrowserDownloadRegistration(args)) return
    MacAppStoreAccess.initializeContainer()
    if (isDesktopBrowserDownloadHost(args)) {
        handleDesktopBrowserDownloadHost()
        return
    }
    pluginCommand(args)?.let(::exitProcess)
    // The app and tray share the platform theme observer instead of polling per window.
    ComposeUiFlags.pollSystemTheme = false

    installAppLogging()
    val instanceLock = acquireRuntimeLockOrNull()
    exitIfRuntimeLocked(instanceLock)
    val startupSystemScale = readDesktopStartupScale()
    val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var runtimeJob: Job? = null
    var shutdownHook: Thread? = null
    var browserInbox: DesktopBrowserDownloadInbox? = null
    var pluginSleepObserver: AutoCloseable? = null
    try {
        ApplicationDataCleanup.completePendingCleanup().getOrThrow()
        val desktopBrowserInbox = DesktopBrowserDownloadInbox.start(
            resolveDesktopApplicationDataDirectory(),
            ::parseDownloadShareLink,
        )
        browserInbox = desktopBrowserInbox
        MacAppStoreAccess.restoreDirectories()
        pluginSleepObserver = observeDesktopPluginSleep()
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
    runDesktopApplication(args) { exitApplication ->
        val softwareConsent by SettingsUtils.welcomeAgreementAccepted.collectAsState()

        LaunchedEffect(Unit) { args.forEach { handlePluginDevelopmentLink(it) } }

        val koin = remember { GlobalContext.get() }
        LaunchedEffect(koin, softwareConsent) {
            if (softwareConsent) ensurePluginProcessRuntimeStarted(koin)
        }
        val externalPathArguments = remember(args) { args.toList() }
        var platformRuntimeReady by remember { mutableStateOf(false) }
        var isWindowVisible by remember { mutableStateOf(true) }
        var isExiting by remember { mutableStateOf(false) }
        val pluginWindows by desktopPluginWindows.collectAsState()
        var focusRequests by remember { mutableLongStateOf(0L) }
        var trayConnectDevice by remember { mutableStateOf<SocketDevice?>(null) }
        val isTraySupported = desktopTrayAvailable() && platformRuntimeReady && softwareConsent
        val windowScope = rememberCoroutineScope()
        val openApp: () -> Unit = {
            windowScope.launch {
                if (!isExiting) {
                    isWindowVisible = true
                    focusRequests++
                }
            }
        }

        fun handleClose(event: DesktopCloseEvent) {
            if (isExiting) return
            when (desktopCloseAction(event, isTraySupported, isWindowVisible, desktopPluginWindows.value.size)) {
                DesktopCloseAction.KeepRunning -> Unit
                DesktopCloseAction.HideMainWindow -> isWindowVisible = false
                DesktopCloseAction.ExitApplication -> {
                    isExiting = true
                    closeAllDesktopPluginWindows()
                }
            }
        }

        val drop = if (platformRuntimeReady) remember(koin) {
            DesktopWindowDrop(koin.get<FileState>(), koin.get<HomeState>())
        } else null
        DesktopHostWindow(
            title = AppStrings.app_name,
            icon = painterResource(Res.drawable.app_icon),
            startupSystemScale = startupSystemScale,
            size = DpSize(800.dp, 600.dp),
            minSize = DpSize(350.dp, 600.dp),
            visible = isWindowVisible,
            focusRequests = focusRequests,
            drop = drop,
            onClose = { handleClose(DesktopCloseEvent.MainWindowClosed) },
            onSystemQuit = { handleClose(DesktopCloseEvent.TrayExit) },
        ) {
            App(
                onSoftwareConsentGranted = { initializeDesktopNotifications() },
                onFirstFrameRendered = { platformRuntimeReady = true },
            )

            val pendingDevice = trayConnectDevice
            if (platformRuntimeReady && softwareConsent && pendingDevice != null) {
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

        if (!isExiting) {
            DesktopPluginWindowsHost(startupSystemScale) { route ->
                openApp()
                if (route != null) navigateMainAppForPluginRecovery(koin.get<MainState>(), route)
            }
        }
        LaunchedEffect(isWindowVisible, pluginWindows.size) {
            handleClose(DesktopCloseEvent.PluginWindowsChanged)
        }
        LaunchedEffect(Unit) {
            com.folderspan.crash.awaitDesktopExit()
            isExiting = true
            closeAllDesktopPluginWindows()
        }

        LaunchedEffect(isExiting) {
            if (!isExiting) return@LaunchedEffect
            try {
                // Plugin shutdown performs non-cancellable cleanup. Await it from the
                // window loop without making a stalled plugin own that loop forever.
                val stopping = runtimeScope.launch {
                    try {
                        shutdownPluginProcessRuntime(koin)
                    } catch (error: Exception) {
                        LogKit.w("关闭插件运行时失败", error)
                    }
                }
                if (withTimeoutOrNull(15_000) { stopping.join() } == null) {
                    LogKit.w("等待插件运行时关闭超时")
                }
                if (!stopDesktopRuntime(job)) LogKit.w("等待桌面服务关闭超时")
            } finally {
                exitApplication()
            }
        }

        if (platformRuntimeReady && softwareConsent) {
            val settingsState = remember(koin) { koin.get<SettingsState>() }
            val resolvedLanguage by settingsState.resolvedAppLanguage.collectAsState()

            key(resolvedLanguage) {
                FolderSpanTray(
                    isTraySupported = isTraySupported,
                    onOpenApp = openApp,
                    onRequestNewDevice = { item -> windowScope.launch { trayConnectDevice = item } },
                    onExit = { windowScope.launch { handleClose(DesktopCloseEvent.TrayExit) } },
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
            LaunchedEffect(mainState, desktopBrowserInbox) {
                val links = desktopBrowserInbox?.requests ?: return@LaunchedEffect
                for (link in links) {
                    if (mainState.openUrlDownloadDraft(link)) openApp()
                }
            }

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
        browserInbox?.close()
        runtimeJob?.cancel()
        // A native event loop failure may leave the main dispatcher unable to drain finalizers.
        runBlocking { withTimeoutOrNull(5_000) { runtimeJob?.join() } }
        try { pluginSleepObserver?.close() }
        finally {
            runtimeScope.cancel()
            shutdownHook?.let { hook -> runCatching { Runtime.getRuntime().removeShutdownHook(hook) } }
            instanceLock?.close()
        }
    }
    exitProcess(0)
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
