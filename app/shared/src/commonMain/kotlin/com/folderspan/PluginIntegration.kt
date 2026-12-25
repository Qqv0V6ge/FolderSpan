package com.folderspan

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalWindowInfo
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
import com.folderspan.ui.screen.plugin.PluginConsentHost
import com.folderspan.ui.screen.plugin.PluginFilePickerHost
import com.folderspan.ui.screen.plugin.PluginFeedbackHost
import com.folderspan.ui.screen.plugin.PluginManageScreen
import com.folderspan.ui.screen.plugin.PluginDevelopmentScreen
import com.folderspan.ui.screen.plugin.PluginPackageIcon
import com.folderspan.ui.screen.plugin.pluginHasCustomIconBitmap
import com.folderspan.ui.screen.plugin.PendingPluginDevelopmentPages
import com.folderspan.ui.screen.plugin.PlatformPluginWindowLauncher
import com.folderspan.ui.screen.plugin.PluginProcessRuntimeCoordinator
import com.folderspan.ui.screen.plugin.PluginProcessWindowEffect
import com.folderspan.ui.screen.plugin.PluginStandaloneShell
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.screen.plugin.openPluginWindow
import com.folderspan.ui.screen.plugin.pluginFileMenuActions as buildPluginFileMenuActions
import com.folderspan.ui.screen.plugin.pluginFallbackIcon
import com.folderspan.ui.screen.plugin.currentPluginLanguage
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CoroutineScope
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

fun closeStandalonePluginPage(target: PluginWindowTarget) = PlatformPluginWindowLauncher.close(target)

fun closeStandalonePluginProject(projectId: String) = PlatformPluginWindowLauncher.closeProject(projectId)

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
internal fun PluginContentHosts() {
    val focused = LocalWindowInfo.current.isWindowFocused
    val mainState = koinInject<MainState>()
    PluginConsentHost(MAIN_PLUGIN_HOST_ID, isWindowFocused = focused)
    PluginFilePickerHost(MAIN_PLUGIN_HOST_ID, isWindowFocused = focused, videoLifecycleKey = mainState.navigator?.routes?.lastOrNull())
    PluginFeedbackHost()
    val development = koinInject<PluginDevelopmentManager>()
    val darkTheme by mainState.currentDarkTheme.collectAsState()
    val colorScheme = MaterialTheme.colorScheme
    val devtoolsTheme = remember(darkTheme, colorScheme) { pluginDevtoolsTheme(colorScheme, darkTheme) }
    SideEffect { development.updateDevtoolsTheme(devtoolsTheme) }
    val pending by PluginDevelopmentLinks.pending.collectAsState()
    val softwareConsent by SettingsUtils.welcomeAgreementAccepted.collectAsState()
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
    onFailure: suspend (String) -> Unit,
): (List<FileSimpleInfo>, DiskBase, String) -> List<FileMenuAction> {
    val language = currentPluginLanguage()
    val repository = koinInject<PluginRepository>()
    val manager = koinInject<PluginRuntimeManager>()
    val picker = koinInject<PluginFilePickerController>()
    val plugins by repository.plugins.collectAsState()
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
            capturePreviewOrigin, language = language) +
            environments.flatMap { environment ->
                buildPluginFileMenuActions(developmentPlugins[environment].orEmpty().values, true, selected, desk, path,
                    environment.runtime, scope, onFailure, capturePreviewOrigin, "development/${environment.projectId}/",
                    { development.environment(environment.projectId) === environment }, language)
            }
    }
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
    return pluginToolboxEntries(installed.values.toList(), unavailable == null, language) + entries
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
                    openPluginWindow(plugin.manifest.id, page.id)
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
