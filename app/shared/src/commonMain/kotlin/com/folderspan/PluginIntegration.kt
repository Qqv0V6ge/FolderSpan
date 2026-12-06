package com.folderspan

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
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
import com.folderspan.ui.screen.plugin.PluginPageScreen
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.screen.plugin.PluginRuntimeEffect as StartPluginRuntime
import com.folderspan.ui.screen.plugin.openPluginPage
import com.folderspan.ui.screen.plugin.pluginFileMenuActions as buildPluginFileMenuActions
import com.folderspan.ui.screen.plugin.pluginFallbackIcon
import com.folderspan.ui.screen.plugin.currentPluginLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import org.koin.core.Koin
import strings.AppStrings

internal fun pluginModules() = listOf(pluginModule)

@Composable
internal fun PluginContentHosts() {
    PluginConsentHost()
    PluginFilePickerHost()
    PluginFeedbackHost()
    val development = koinInject<PluginDevelopmentManager>()
    val mainState = koinInject<MainState>()
    val darkTheme by mainState.currentDarkTheme.collectAsState()
    val colorScheme = MaterialTheme.colorScheme
    val devtoolsTheme = remember(darkTheme, colorScheme) { pluginDevtoolsTheme(colorScheme, darkTheme) }
    SideEffect { development.updateDevtoolsTheme(devtoolsTheme) }
    val pending by PluginDevelopmentLinks.pending.collectAsState()
    LaunchedEffect(pending) {
        if (pending != null && mainState.navigator?.routes?.none { it.matchesScreen(PluginDevelopmentScreen) } != false) mainState.requestOpenScreen(PluginDevelopmentScreen)
    }
    LaunchedEffect(development, mainState) {
        development.openPages.collect {
            val navigator = mainState.navigator
            if (navigator == null) mainState.requestOpenScreen(PluginPageScreen(it.pluginId, it.pageId, it.projectId))
            else navigator.openPluginPage(it.pluginId, it.pageId, it.projectId)
        }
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
internal fun PluginRuntimeEffect() = StartPluginRuntime()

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
    val plugins by repository.plugins.collectAsState()
    val unavailable by manager.unavailableReason.collectAsState()
    val development = koinInject<PluginDevelopmentManager>()
    val developmentEnabled by development.enabled.collectAsState()
    val projects by development.projects.collectAsState()
    val environments = if (developmentEnabled) projects.keys.mapNotNull(development::environment) else emptyList()
    val developmentPlugins = environments.associateWith { it.repository.plugins.collectAsState().value }
    return { selected, desk, path ->
        buildPluginFileMenuActions(plugins.values, unavailable == null, selected, desk, path, manager, scope, onFailure, language = language) +
            environments.flatMap { environment ->
                buildPluginFileMenuActions(developmentPlugins[environment].orEmpty().values, true, selected, desk, path,
                    environment.runtime, scope, onFailure, "development/${environment.projectId}/",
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
    val navigator = LocalAppNavigator.currentOrThrow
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
                    iconContent = { modifier ->
                        PluginPackageIcon(plugin, icon, modifier, MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                ) {
                    navigator.openPluginPage(plugin.manifest.id, page.id, project.projectId)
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
                    iconContent = { modifier ->
                        PluginPackageIcon(plugin, icon, modifier, MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                ) {
                    navigator.openPluginPage(plugin.manifest.id, page.id)
                }
            }
        }
}

internal fun handlePluginNotificationClick(data: NotificationPayload, scope: CoroutineScope, koin: () -> Koin): Boolean {
    val pluginId = data["pluginId"] ?: return false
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
