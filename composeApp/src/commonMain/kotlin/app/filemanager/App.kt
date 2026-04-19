package app.filemanager

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.filemanager.data.main.device.DeviceType
import app.filemanager.crash.installPlatformCrashHandler
import app.filemanager.notification.NotificationDeepLinkHandler
import app.filemanager.notification.RequestNotificationDispatcher
import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.notification.StartupPermissionReminderCoordinator
import app.filemanager.notification.initializeNotifications
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.PORT
import app.filemanager.service.http.server.HttpShareFileServer
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.service.http.server.toServerStartFailureMessage
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.ui.components.crash.CrashBoundary
import app.filemanager.ui.effects.OnAppResumeEffect
import app.filemanager.ui.screen.crash.CrashScreen
import app.filemanager.ui.screen.main.HomeScreen
import app.filemanager.ui.screen.main.MainScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.main.ColorSchemes
import app.filemanager.ui.state.main.CrashState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.NotificationState
import app.filemanager.ui.state.main.NotificationType
import app.filemanager.ui.state.main.toScreenState
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.ui.state.settings.ThemeMode
import app.filemanager.ui.theme.*
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import app.filemanager.utils.calculateWindowSizeClass
import cafe.adriel.voyager.core.screen.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private const val SYSTEM_SHARE_RESUME_REFRESH_RETRY_INTERVAL_MS = 500L
private const val SYSTEM_SHARE_RESUME_REFRESH_MAX_ATTEMPTS = 10

@Composable
fun FileManagerAppTheme(
    content: @Composable () -> Unit
) {
    val mainState = koinInject<MainState>()
    val settingsState = koinInject<SettingsState>()

    val remoteColorScheme by mainState.remoteColorScheme.collectAsState()
    val themeMode by settingsState.themeMode.collectAsState()
    val dynamicColorEnabled by settingsState.dynamicColorEnabled.collectAsState()
    val customColorEnabled by settingsState.customColorEnabled.collectAsState()
    val customSeedHex by settingsState.customSeedColor.collectAsState()
    val systemDarkTheme = isSystemInDarkTheme()
    val resolvedDarkTheme = when (themeMode) {
        ThemeMode.System -> systemDarkTheme
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    LaunchedEffect(resolvedDarkTheme) {
        mainState.setCurrentDarkTheme(resolvedDarkTheme)
    }

    val customSeedColor = parseHexColor(customSeedHex)
    val customColorScheme = customSeedColor?.let { item ->  CustomColorScheme(seed = item) }
    val customColorsActive = customColorEnabled && customColorScheme != null
    val isAndroid = PlatformType == DeviceType.Android
    val allowDynamicColor = dynamicColorEnabled && isAndroid && !customColorsActive

    val baseLightColorScheme = if (allowDynamicColor) {
        dynamicColorScheme(false) ?: getDefaultColorScheme(false)
    } else {
        getDefaultColorScheme(false)
    }
    val baseDarkColorScheme = if (allowDynamicColor) {
        dynamicColorScheme(true) ?: getDefaultColorScheme(true)
    } else {
        getDefaultColorScheme(true)
    }

    val lightColorScheme = if (customColorsActive) {
        baseLightColorScheme.withCustomColors(customColorScheme, darkTheme = false)
    } else {
        baseLightColorScheme
    }
    val darkColorScheme = if (customColorsActive) {
        baseDarkColorScheme.withCustomColors(customColorScheme, darkTheme = true)
    } else {
        baseDarkColorScheme
    }

    val overrideColorScheme = remoteColorScheme ?: if (customColorsActive) {
        if (resolvedDarkTheme) darkColorScheme else lightColorScheme
    } else null

    LaunchedEffect(lightColorScheme, darkColorScheme) {
        mainState.setCurrentColorSchemes(ColorSchemes(lightColorScheme, darkColorScheme))
    }

    FileManagerTheme(
        darkTheme = resolvedDarkTheme,
        dynamicColor = allowDynamicColor,
        overrideColorScheme = overrideColorScheme
    ) {
        content()
    }
}

internal fun shouldRefreshFileScreenOnResume(
    ignoreFirstResume: Boolean,
    currentScreen: Screen?,
    isFileLoading: Boolean
): Boolean {
    if (ignoreFirstResume || isFileLoading) return false
    return currentScreen is HomeScreen
}

internal fun shouldRetrySystemShareResumeRefresh(previousPaths: Set<String>, currentPaths: Set<String>): Boolean {
    return previousPaths == currentPaths
}

@Composable
fun App(
    overlayContent: @Composable () -> Unit = {}
) {
    val deviceState = koinInject<DeviceState>()
    val fileState = koinInject<FileState>()
    val mainState = koinInject<MainState>()
    val notificationState = koinInject<NotificationState>()
    val fileShareState = koinInject<FileShareState>()
    val crashState = koinInject<CrashState>()
    val settings = createSettings()
    val scope = rememberCoroutineScope()
    val loadingDevices by deviceState.loadingDevices.collectAsState()
    val isFileLoading by fileState.isLoading.collectAsState()
    val crashInfo by crashState.crashInfo.collectAsState()
    val restartToken by crashState.restartToken.collectAsState()
    var ignoreFirstResume by remember { mutableStateOf(true) }
    var pendingResumeRefreshJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) {
        installPlatformCrashHandler { item ->  crashState.recordCrash(item) }
    }

    FileManagerAppTheme {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            val windowSizeClass = calculateWindowSizeClass(maxWidth, maxHeight)
            mainState.windowSize = windowSizeClass
            val crashScreenState = crashInfo?.toScreenState()
            if (crashScreenState != null) {
                CrashScreen(
                    state = crashScreenState,
                    onRestart = { crashState.requestRestart() }
                )
            } else {
                key(restartToken) {
                    CrashBoundary {
                        Box(modifier = Modifier.fillMaxSize()) {
                            MainScreen(windowSizeClass)
                            overlayContent()
                        }
                    }
                }
            }
        }
    }

    // 应用从后台/隐藏恢复时触发设备扫描（扫描中则跳过）
    OnAppResumeEffect {
        val isFirstResume = ignoreFirstResume
        if (ignoreFirstResume) {
            ignoreFirstResume = false
        }

        val currentScreen = mainState.navigator?.lastItem
        if (shouldRefreshFileScreenOnResume(isFirstResume, currentScreen, isFileLoading)) {
            pendingResumeRefreshJob?.cancel()
            val resumeDesk = fileState.deskType.value
            val resumePath = fileState.path.value
            val initialVisiblePaths = fileState.fileAndFolder.map { item -> item.path }.toSet()
            val isSystemShareDesk = resumeDesk is Share && resumeDesk.protocol == ShareProtocol.System

            pendingResumeRefreshJob = scope.launch {
                if (!isSystemShareDesk) {
                    fileState.updateFileAndFolder()
                    return@launch
                }

                repeat(SYSTEM_SHARE_RESUME_REFRESH_MAX_ATTEMPTS) { attempt ->
                    val latestScreen = mainState.navigator?.lastItem
                    if (!shouldRefreshFileScreenOnResume(false, latestScreen, fileState.isLoading.value)) {
                        return@launch
                    }
                    if (fileState.deskType.value != resumeDesk || fileState.path.value != resumePath) {
                        return@launch
                    }

                    fileState.updateFileAndFolder()

                    val currentVisiblePaths = fileState.fileAndFolder.map { item -> item.path }.toSet()
                    val isLastAttempt = attempt == SYSTEM_SHARE_RESUME_REFRESH_MAX_ATTEMPTS - 1
                    if (!shouldRetrySystemShareResumeRefresh(initialVisiblePaths, currentVisiblePaths) || isLastAttempt) {
                        return@launch
                    }

                    delay(SYSTEM_SHARE_RESUME_REFRESH_RETRY_INTERVAL_MS)
                }
            }
        }

        if (isFirstResume || loadingDevices) return@OnAppResumeEffect

        scope.launch(Dispatchers.Default) {
            deviceState.scanner(
                getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, PORT)
            )
        }
    }

    LaunchedEffect(Unit) {
        initializeNotifications()
        NotificationDeepLinkHandler.register(
            mainState,
            notificationState,
            deviceState,
            fileShareState
        )
        StartupPermissionReminderCoordinator.evaluateAndNotify(notificationState)
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            deviceState.scanner(
                getAllIPAddresses(type = SocketClientIPEnum.IPV4_UP),
                settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, PORT)
            )
        }
    }

    LaunchedEffect(Unit) {
        if (fileShareState.initializeEasyShareIfNeeded()) {
            val httpShareFileServer = HttpShareFileServer.getInstance(fileShareState)
            val port = SettingsUtils.easyFileShare.getPort()
            runCatching {
                httpShareFileServer.start(port)
            }.onFailure { throwable ->
                val message = throwable.toServerStartFailureMessage(port)
                LogKit.e("简易分享自动启动失败: $message", throwable)
                val bundle = RequestNotificationFactory.buildCustomNotification(
                    kind = "easy_share_start_failed",
                    title = "简易分享启动失败",
                    message = message,
                    type = NotificationType.Error,
                    category = "分享"
                )
                RequestNotificationDispatcher.post(notificationState, bundle)
            }
        }
    }

}

expect fun openUrl(url: String?)
