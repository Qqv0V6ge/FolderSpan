package com.folderspan

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import com.folderspan.di.PluginAppearance
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.device.DeviceType
import com.folderspan.di.pluginModule
import com.folderspan.notification.NotificationPayload
import com.folderspan.plugin.*
import com.folderspan.ui.components.file.FileMenuAction
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.navigation.matchesScreen
import com.folderspan.ui.screen.main.ToolboxEntry
import com.folderspan.ui.screen.file.FileListExtensionLabel
import com.folderspan.ui.screen.file.loadPluginFileExtensionLabels
import com.folderspan.ui.screen.task.PluginTaskAction
import com.folderspan.ui.screen.task.PluginTaskItem
import com.folderspan.ui.screen.plugin.PluginConsentHost
import com.folderspan.ui.screen.plugin.PluginFilePickerHost
import com.folderspan.ui.screen.plugin.PluginFeedbackHost
import com.folderspan.ui.screen.plugin.PluginManageScreen
import com.folderspan.ui.screen.plugin.PluginDevelopmentScreen
import com.folderspan.ui.screen.plugin.PluginPackageIcon
import com.folderspan.ui.screen.plugin.pluginHasCustomIconBitmap
import com.folderspan.ui.screen.plugin.PendingPluginDevelopmentPages
import com.folderspan.ui.screen.plugin.PlatformPluginWindowLauncher
import com.folderspan.ui.screen.plugin.PluginWindowLaunchDispatcher
import com.folderspan.ui.screen.plugin.PluginProcessRuntimeCoordinator
import com.folderspan.ui.screen.plugin.PluginProcessWindowEffect
import com.folderspan.ui.screen.plugin.PluginStandaloneShell
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.screen.plugin.openPluginWindow
import com.folderspan.ui.screen.plugin.pluginFileMenuActions as buildPluginFileMenuActions
import com.folderspan.ui.screen.plugin.pluginFallbackIcon
import com.folderspan.ui.screen.plugin.currentPluginLanguage
import com.folderspan.ui.screen.plugin.pluginWindowForeground
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.serialization.json.*
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import org.koin.core.Koin
import org.koin.mp.KoinPlatformTools
import strings.AppStrings

internal const val MAIN_PLUGIN_HOST_ID = "main-window"

internal fun pluginModules() = listOf(pluginModule)

fun ensurePluginProcessRuntimeStarted(koin: Koin = KoinPlatformTools.defaultContext().get()) {
    koin.get<PluginProcessRuntimeCoordinator>().ensureStarted()
}

suspend fun shutdownPluginProcessRuntime(koin: Koin = KoinPlatformTools.defaultContext().get()) {
    koin.get<PluginProcessRuntimeCoordinator>().shutdown()
}

fun openStandalonePluginPage(target: PluginWindowTarget): Boolean =
    openPluginWindow(target.pluginId, target.pageId, target.projectId)

fun closeStandalonePluginPage(target: PluginWindowTarget) {
    PluginWindowLaunchDispatcher.fileWindow.closeIf { it == target }
    PlatformPluginWindowLauncher.close(target)
}

fun closeStandalonePluginProject(projectId: String) {
    PluginWindowLaunchDispatcher.fileWindow.closeIf { it.projectId == projectId }
    PlatformPluginWindowLauncher.closeProject(projectId)
}

fun navigateMainAppForPluginRecovery(mainState: MainState, route: PluginMainRecoveryRoute) {
    when (route) {
        PluginMainRecoveryRoute.SignIn -> proPluginSignInScreen()?.let(mainState::requestOpenScreen)
        PluginMainRecoveryRoute.Marketplace -> proMarketplaceScreen()?.let(mainState::requestOpenScreen)
        PluginMainRecoveryRoute.Orders -> proPluginOrdersScreen()?.let(mainState::requestOpenScreen)
        PluginMainRecoveryRoute.ManagePlugins -> mainState.requestOpenScreen(PluginManageScreen)
        PluginMainRecoveryRoute.WelcomeAgreement -> SettingsUtils.ensureSoftwareConsent()
    }
}

@Composable
fun PluginStandaloneWindowContent(
    target: PluginWindowTarget,
    hostId: String,
    isWindowFocused: Boolean = true,
    onCloseContainer: () -> Unit,
    onOpenMainRecovery: (PluginMainRecoveryRoute) -> Unit,
    onMetadataChanged: (title: String, pluginName: String, iconBytes: ByteArray?) -> Unit = { _, _, _ -> },
) = PluginStandaloneShell(target, hostId, isWindowFocused, onCloseContainer, onOpenMainRecovery, onMetadataChanged)

@Composable
private fun BlockedPluginPageHost() {
    val pending = PluginWindowLaunchDispatcher.blocked
    val blocked by pending.collectAsState()
    val retry = blocked ?: return
    val repository = koinInject<PluginRepository>()
    val runtime = koinInject<PluginRuntimeManager>()
    val installed by repository.plugins.collectAsState()
    val accepted by SettingsUtils.welcomeAgreementAccepted.collectAsState()
    val unavailable by runtime.unavailableReason.collectAsState()
    val page = retry.page
    val current = installed[page.pluginId]
    fun dismiss() { pending.compareAndSet(retry, null) }
    DisposableEffect(retry) { onDispose { dismiss() } }
    if (!accepted || unavailable != null || current == null || !retry.canRetry(current)) {
        SideEffect { dismiss() }
        return
    }
    val language = currentPluginLanguage()
    val name = current.i18n.name(current.manifest, language)
    val title = current.manifest.contributes.toolboxPages.firstOrNull { it.id == page.pageId }
        ?.let { current.i18n.pageTitle(it, language) } ?: page.pageId
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(AppStrings.plugin_dev_open) },
        text = { Text("$name · $title\n${AppStrings.plugin_page_popup_blocked}") },
        confirmButton = {
            TextButton(onClick = {
                if (pending.value === retry && SettingsUtils.welcomeAgreementAccepted.value &&
                    runtime.unavailableReason.value == null && retry.canRetry(repository.plugins.value[page.pluginId])) {
                    if (PluginWindowLaunchDispatcher.open(page)) dismiss()
                } else dismiss()
            }) { Text(AppStrings.ui_notification_retry) }
        },
        dismissButton = { TextButton(onClick = ::dismiss) { Text(AppStrings.ui_cancel) } },
    )
}

@Composable
internal fun PluginContentHosts() {
    val focused = LocalWindowInfo.current.isWindowFocused
    val mainState = koinInject<MainState>()
    if (PlatformType == DeviceType.JS) {
        BlockedPluginPageHost()
        val window = PluginWindowLaunchDispatcher.fileWindow
        val active by window.session.collectAsState()
        active?.let { session -> key(session) {
            val page = session.target
            DisposableEffect(session) { onDispose { window.close(session) } }
            Dialog(
                onDismissRequest = { window.close(session) },
                properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
            ) {
                PluginStandaloneWindowContent(
                    page, "file:${page.containerKey}", LocalWindowInfo.current.isWindowFocused,
                    onCloseContainer = { window.close(session) },
                    onOpenMainRecovery = { route ->
                        window.close(session)
                        navigateMainAppForPluginRecovery(mainState, route)
                    },
                )
            }
        } }
    }
    PluginConsentHost(MAIN_PLUGIN_HOST_ID, isWindowFocused = focused)
    PluginFilePickerHost(MAIN_PLUGIN_HOST_ID, isWindowFocused = focused, videoLifecycleKey = mainState.navigator?.routes?.lastOrNull())
    PluginFeedbackHost()
    val development = koinInject<PluginDevelopmentManager>()
    val darkTheme by mainState.currentDarkTheme.collectAsState()
    val colorScheme = MaterialTheme.colorScheme
    val devtoolsTheme = remember(darkTheme, colorScheme) { pluginDevtoolsTheme(colorScheme, darkTheme) }
    val appearance = koinInject<PluginAppearance>()
    val fontScale = LocalDensity.current.fontScale.toDouble()
    SideEffect {
        development.updateDevtoolsTheme(devtoolsTheme)
        appearance.snapshot.value = PluginSystemInfoSnapshot(
            theme = if (darkTheme) "dark" else "light", fontScale = fontScale,
            primaryColor = "#" + colorScheme.primary.toArgb().toUInt().toString(16).padStart(8, '0').takeLast(6),
        )
    }
    val pending by PluginDevelopmentLinks.pending.collectAsState()
    val softwareConsent by SettingsUtils.welcomeAgreementAccepted.collectAsState()
    if (softwareConsent) {
        val directories = koinInject<PluginDeviceDirectories>()
        DisposableEffect(directories) {
            val registration = directories.serve()
            onDispose { registration.close() }
        }
    }
    LaunchedEffect(pending, softwareConsent) {
        if (pending != null && mainState.navigator?.routes?.none { it.matchesScreen(PluginDevelopmentScreen) } != false) mainState.requestOpenScreen(PluginDevelopmentScreen)
    }
    val pendingPages = koinInject<PendingPluginDevelopmentPages>()
    LaunchedEffect(development, pendingPages) {
        development.openPages.collect { pendingPages.open(it) }
    }
}

internal fun pluginDevtoolsTheme(colors: ColorScheme, dark: Boolean) = buildJsonObject {
    put("dark", dark)
    putJsonObject("colors") {
        fun color(name: String, value: Color) = put(name, "#" + (value.toArgb() and 0xffffff).toString(16).padStart(6, '0'))
        color("primary", colors.primary); color("onPrimary", colors.onPrimary)
        color("primaryContainer", colors.primaryContainer); color("onPrimaryContainer", colors.onPrimaryContainer)
        color("secondary", colors.secondary); color("onSecondary", colors.onSecondary)
        color("secondaryContainer", colors.secondaryContainer); color("onSecondaryContainer", colors.onSecondaryContainer)
        color("tertiary", colors.tertiary); color("onTertiary", colors.onTertiary)
        color("tertiaryContainer", colors.tertiaryContainer); color("onTertiaryContainer", colors.onTertiaryContainer)
        color("surface", colors.surface); color("onSurface", colors.onSurface)
        color("surfaceContainer", colors.surfaceContainer); color("surfaceContainerHigh", colors.surfaceContainerHigh)
        color("surfaceContainerHighest", colors.surfaceContainerHighest); color("onSurfaceVariant", colors.onSurfaceVariant)
        color("outline", colors.outline); color("outlineVariant", colors.outlineVariant)
        color("error", colors.error); color("onError", colors.onError)
        color("errorContainer", colors.errorContainer); color("onErrorContainer", colors.onErrorContainer)
    }
}

@Composable
internal fun PluginRuntimeEffect() {
    val koin = getKoin()
    LaunchedEffect(koin) { ensurePluginProcessRuntimeStarted(koin) }
    PluginProcessWindowEffect()
}

@Composable
internal fun PluginFileFeedbackEffect(snackbar: SnackbarHostState) {
    val manager = koinInject<PluginRuntimeManager>()
    LaunchedEffect(manager) {
        manager.toasts.collect { if (!it.global) snackbar.showSnackbar(it.message) }
    }
}

@Composable
internal fun pluginFileMenuActionsProvider(
    scope: CoroutineScope,
    toolbar: Boolean = false,
    onFailure: suspend (String) -> Unit,
): (List<FileSimpleInfo>, DiskBase, String) -> List<FileMenuAction> {
    val language = currentPluginLanguage()
    val repository = koinInject<PluginRepository>()
    val manager = koinInject<PluginRuntimeManager>()
    val picker = koinInject<PluginFilePickerController>()
    val plugins by repository.plugins.collectAsState()
    val consent = koinInject<PluginConsentController>()
    val unavailable by manager.unavailableReason.collectAsState()
    val development = koinInject<PluginDevelopmentManager>()
    val developmentEnabled by development.enabled.collectAsState()
    val projects by development.projects.collectAsState()
    val environments = if (developmentEnabled) projects.keys.mapNotNull(development::environment) else emptyList()
    val developmentPlugins = environments.associateWith { it.repository.plugins.collectAsState().value }
    return { selected, desk, path ->
        val capturePreviewOrigin = { popupFocused: Boolean ->
            if (PlatformType == DeviceType.Android && popupFocused) {
                picker.videoPreview.captureFocusedFileMenu(MAIN_PLUGIN_HOST_ID)
            } else {
                picker.videoPreview.capture(MAIN_PLUGIN_HOST_ID)
            }
        }
        buildPluginFileMenuActions(plugins.values, unavailable == null, selected, desk, path, manager, scope, onFailure,
            capturePreviewOrigin, language = language, consent = consent, toolbar = toolbar) +
            environments.flatMap { environment ->
                buildPluginFileMenuActions(developmentPlugins[environment].orEmpty().values, true, selected, desk, path,
                    environment.runtime, scope, onFailure, capturePreviewOrigin, "development/${environment.projectId}/",
                    { development.environment(environment.projectId) === environment }, language, consent, toolbar, environment.projectId)
            }
    }
}

@Composable
internal fun pluginFileExtensionLanguage(): String = currentPluginLanguage()

@Composable
internal fun pluginFileExtensionGeneration(): Any =
    koinInject<PluginRepository>().plugins.collectAsState().value.keys.toList()

internal suspend fun loadPluginFileExtensionLabelsForHost(
    files: List<FileSimpleInfo>,
    revision: Long,
    language: String,
): Map<String, List<FileListExtensionLabel>> {
    val koin = KoinPlatformTools.defaultContext().get()
    val repository = koin.get<PluginRepository>()
    val runtime = koin.get<PluginRuntimeManager>()
    return loadPluginFileExtensionLabels(repository, runtime, files, revision, language)
}

@Composable
internal fun pluginToolboxEntries(): List<ToolboxEntry> {
    val language = currentPluginLanguage()
    val repository = koinInject<PluginRepository>()
    val manager = koinInject<PluginRuntimeManager>()
    val installed by repository.plugins.collectAsState()
    val unavailable by manager.unavailableReason.collectAsState()
    val development = koinInject<PluginDevelopmentManager>()
    val enabled by development.enabled.collectAsState()
    val projects by development.projects.collectAsState()
    val pendingPages = koinInject<PendingPluginDevelopmentPages>()
    val entries = if (!enabled) emptyList() else projects.values.sortedBy { project ->
        project.manifest?.let { project.i18n.name(it, language) } ?: project.projectId
    }.flatMap { project ->
        val environment = development.environment(project.projectId) ?: return@flatMap emptyList()
        val plugins by environment.repository.plugins.collectAsState()
        plugins.values.filter { it.enabled }.flatMap { plugin ->
            val pluginName = plugin.i18n.name(plugin.manifest, language)
            plugin.manifest.contributes.visibleToolboxPages.map { page ->
                val icon = page.icon ?: plugin.manifest.icon
                ToolboxEntry(
                    id = "plugin:development/${project.projectId}/${plugin.manifest.id}/${page.id}",
                    title = "${plugin.i18n.pageTitle(page, language)} · ${AppStrings.plugin_dev_title}",
                    icon = pluginFallbackIcon(),
                    subtitle = pluginName,
                    pluginId = "dev:${project.projectId}:${plugin.manifest.id}",
                    isDevelopment = true,
                    fullBleedCustomIcon = pluginHasCustomIconBitmap(plugin, icon),
                    iconContent = { modifier ->
                        PluginPackageIcon(plugin, icon, modifier, MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                ) {
                    pendingPages.open(PluginDevelopmentOpenPage(project.projectId, plugin.manifest.id, page.id))
                }
            }
        }
    }
    return pluginToolboxEntries(installed.values.toList(), unavailable == null, language) + entries +
        pluginApplicationEntries("toolbox.pages") + pluginApplicationEntries("commands")
}

@Composable
internal fun PluginFileDetails(file: FileSimpleInfo) {
    val repository = getKoin().getOrNull<PluginRepository>() ?: return
    val runtime = getKoin().getOrNull<PluginRuntimeManager>() ?: return
    val accepted by SettingsUtils.welcomeAgreementAccepted.collectAsState()
    val unavailable by runtime.unavailableReason.collectAsState()
    if (!accepted || unavailable != null) return
    val installed by repository.plugins.collectAsState()
    val language = currentPluginLanguage()
    val snapshot = file.copy()
    val choices = remember(installed, snapshot) { pluginFileViews(installed.values, snapshot) }
    if (choices.isEmpty()) return
    key(snapshot, language) {
        com.folderspan.ui.screen.plugin.PluginFileViewPanel(choices, installed, language, runtime) { view ->
            runtime.loadFileView(view, snapshot, language)
        }
    }
}

@Composable
internal fun pluginTaskCenterItems(): List<PluginTaskItem> {
    val koin = getKoin()
    val host = koin.getOrNull<PluginHostApi>() ?: return emptyList()
    val repository = koin.getOrNull<PluginRepository>() ?: return emptyList()
    val runtime = koin.getOrNull<PluginRuntimeManager>() ?: return emptyList()
    val accepted by SettingsUtils.welcomeAgreementAccepted.collectAsState()
    val unavailable by runtime.unavailableReason.collectAsState()
    if (!accepted || unavailable != null) return emptyList()
    val installed by repository.plugins.collectAsState()
    if (installed.isEmpty()) return emptyList()
    val focused = pluginWindowForeground() && LocalWindowInfo.current.isWindowFocused
    val generation = proPluginAuthorizationGeneration()
    var verified by remember(host, installed, generation) { mutableStateOf(false) }
    LaunchedEffect(host, installed, generation, focused) {
        if (!focused) return@LaunchedEffect
        while (isActive) {
            verified = try {
                host.refreshTaskCenter()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            delay(1_000)
        }
    }
    if (!verified) return emptyList()
    val entries by host.taskCenter.collectAsState()
    val language = currentPluginLanguage()
    val scope = rememberCoroutineScope()
    var pending by remember(host) { mutableStateOf(emptySet<Pair<String, String>>()) }
    return remember(host, runtime, installed, language, entries, pending) {
        entries.mapNotNull { entry ->
            val id = entry.pluginId
            val plugin = installed[id]?.takeIf { it.enabled } ?: return@mapNotNull null
            val key = id to entry.ref
            fun submit(work: suspend () -> Unit) {
                if (key in pending) return
                pending += key
                scope.launch {
                    try {
                        val current = repository.plugins.value[id]
                        if (!SettingsUtils.welcomeAgreementAccepted.value || current == null ||
                            !current.sameAuthorizationAs(plugin) || runtime.unavailableReason.value != null
                        ) {
                            runtime.reportCommandFailure(id, AppStrings.plugin_command_changed)
                            return@launch
                        }
                        work()
                        host.refreshTaskCenter()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (failure !is PluginApiException || failure.code != "cancelled") {
                            runtime.reportCommandFailure(id, AppStrings.plugin_task_action_failed)
                        }
                    } finally {
                        pending -= key
                    }
                }
            }
            PluginTaskItem(
                pluginId = id, ref = entry.ref, title = entry.title, operation = entry.operation,
                state = entry.state, completed = entry.completed, total = entry.total, busy = key in pending,
                onPause = if ("pause" in entry.actions) ({ submit { host.controlTask(entry, "pause") } }) else null,
                onCancel = if ("cancel" in entry.actions) ({ submit { host.controlTask(entry, "cancel") } }) else null,
                resumeHint = "resume" in entry.actions,
                retryHint = "retry" in entry.actions,
                commands = plugin.extensions.targets["tasks.actions"].orEmpty().map { target ->
                    PluginTaskAction(plugin.extensions.title(target, language)) {
                        submit { host.invokeTaskAction(entry, target.id, runtime) }
                    }
                },
            )
        }
    }
}

/** Only signed targets supply callbacks. Enumeration never starts an engine. */
@Composable
internal fun pluginApplicationEntries(
    point: String,
    arguments: JsonElement = JsonNull,
    onResult: (suspend (JsonElement) -> Unit)? = null,
): List<ToolboxEntry> {
    val repository = getKoin().getOrNull<PluginRepository>() ?: return emptyList()
    val runtime = getKoin().getOrNull<PluginRuntimeManager>() ?: return emptyList()
    val installed by repository.plugins.collectAsState()
    val unavailable by runtime.unavailableReason.collectAsState()
    val accepted by SettingsUtils.welcomeAgreementAccepted.collectAsState()
    val language = currentPluginLanguage()
    val scope = rememberCoroutineScope()
    if (!accepted || unavailable != null) return emptyList()
    val icon = pluginFallbackIcon()
    return installed.values.sortedBy { it.i18n.name(it.manifest, language) }.flatMap { plugin ->
        val id = plugin.manifest.id
        plugin.extensions.targets[point].orEmpty().map { target ->
            val title = plugin.extensions.title(target, language)
            ToolboxEntry(
                id = "plugin:$id/target:${target.id}",
                title = title,
                icon = icon,
                subtitle = plugin.i18n.name(plugin.manifest, language),
                pluginId = id,
                shortcut = target.shortcut,
            ) entry@{
                val current = repository.plugins.value[id]
                if (!SettingsUtils.welcomeAgreementAccepted.value || current == null || !current.sameAuthorizationAs(plugin) ||
                    target !in current.extensions.targets[point].orEmpty()) {
                    runtime.reportCommandFailure(id, AppStrings.plugin_command_changed)
                    return@entry
                }
                val page = target.page
                if (page != null) {
                    if (!PluginWindowLaunchDispatcher.openPage(plugin, page, target) && PlatformType != DeviceType.JS) {
                        runtime.reportCommandFailure(id, AppStrings.plugin_command_page_blocked)
                    }
                } else scope.launch {
                    try {
                            val result = runtime.invokeApplicationTarget(plugin, target, arguments) { pageId ->
                            PluginWindowLaunchDispatcher.openFilePage(PluginWindowTarget(id, pageId))
                        }
                            onResult?.invoke(result)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (failure !is PluginApiException || failure.code != "cancelled") {
                            runtime.reportCommandFailure(id, AppStrings.plugin_runtime_execution_failed)
                        }
                    }
                }
            }
        }
    }
}

private val commandDigits = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

@Composable
internal fun pluginCommandKeys(): Modifier {
    val entries = pluginApplicationEntries("shortcuts")
    val focused = LocalWindowInfo.current.isWindowFocused
    val held = remember(focused, entries.map { it.id }) { mutableSetOf<Key>() }
    if (!focused || entries.isEmpty()) return Modifier
    return Modifier.onKeyEvent { event ->
        if (event.type == KeyEventType.KeyUp) return@onKeyEvent held.remove(event.key)
        if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed || !event.isShiftPressed ||
            event.isAltPressed || event.isMetaPressed) return@onKeyEvent false
        val digit = commandDigits.indexOf(event.key) + 1
        val entry = entries.singleOrNull { it.shortcut == "Ctrl+Shift+$digit" } ?: return@onKeyEvent false
        if (held.add(event.key)) entry.onClick()
        true
    }
}

@Composable
internal fun pluginToolboxEntries(installed: List<InstalledPlugin>, available: Boolean, language: String = "en"): List<ToolboxEntry> {
    val navigator = LocalAppNavigator.currentOrThrow
    return listOf(
        ToolboxEntry("plugins", AppStrings.plugin_title, pluginFallbackIcon()) { navigator.push(PluginManageScreen) },
    ) + if (!available) emptyList() else installed.filter { it.enabled }
        .sortedBy { it.i18n.name(it.manifest, language) }.flatMap { plugin ->
            val pluginName = plugin.i18n.name(plugin.manifest, language)
            plugin.manifest.contributes.visibleToolboxPages.map { page ->
                val icon = page.icon ?: plugin.manifest.icon
                ToolboxEntry(
                    id = "plugin:${plugin.manifest.id}/${page.id}",
                    title = plugin.i18n.pageTitle(page, language),
                    icon = pluginFallbackIcon(),
                    subtitle = pluginName,
                    pluginId = plugin.manifest.id,
                    isDevelopment = false,
                    fullBleedCustomIcon = pluginHasCustomIconBitmap(plugin, icon),
                    iconContent = { modifier ->
                        PluginPackageIcon(plugin, icon, modifier, MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                ) {
                    PluginWindowLaunchDispatcher.openPage(plugin, page.id)
                }
            }
        }
}

internal fun handlePluginNotificationClick(data: NotificationPayload, scope: CoroutineScope, koin: () -> Koin): Boolean {
    val pluginId = data["pluginId"] ?: return false
    if (!SettingsUtils.welcomeAgreementAccepted.value) return true
    scope.launch {
        val projectId = data["pluginProjectId"]
        val environment = projectId?.let { koin().get<PluginDevelopmentManager>().environment(it) }
        if (projectId != null && environment == null) return@launch
        val manager = environment?.runtime ?: koin().get<PluginRuntimeManager>()
        try {
            manager.sendUserEvent(pluginId, buildJsonObject {
                put("type", "notificationClick")
                put("id", data["pluginNotificationId"].orEmpty())
                put("data", data["pluginData"]?.let(Json::parseToJsonElement) ?: JsonNull)
            })
        } catch (failure: Exception) { manager.appendLog(pluginId, "warn", failure.message.orEmpty()) }
    }
    return true
}

internal object PluginDevelopmentLinks {
    val pending = MutableStateFlow<String?>(null)
}

internal fun acceptPluginDevelopmentLink(value: String?): Boolean {
    if (value == null || value.length > 8192) return false
    val url = runCatching { Url(value) }.getOrNull() ?: return false
    val local = url.protocol.name == "folderspan" && url.host == "plugin-development"
    val cloud = url.protocol == URLProtocol.HTTPS && url.encodedPath == "/connect"
    if (!local && !cloud) return false
    PluginDevelopmentLinks.pending.value = value
    return true
}
