package com.folderspan

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.text.intl.Locale
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.di.pluginModule
import com.folderspan.notification.NotificationPayload
import com.folderspan.plugin.*
import com.folderspan.ui.components.file.FileMenuAction
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.screen.main.ToolboxEntry
import com.folderspan.ui.screen.plugin.PluginConsentHost
import com.folderspan.ui.screen.plugin.PluginFeedbackHost
import com.folderspan.ui.screen.plugin.PluginManageScreen
import com.folderspan.ui.screen.plugin.PluginRuntimeEffect as StartPluginRuntime
import com.folderspan.ui.screen.plugin.openPluginPage
import com.folderspan.ui.screen.plugin.pluginFileMenuActions as buildPluginFileMenuActions
import com.folderspan.ui.screen.plugin.pluginIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import org.koin.core.Koin
import strings.AppStrings

internal fun pluginModules() = listOf(pluginModule)

@Composable
internal fun PluginContentHosts() {
    PluginConsentHost()
    PluginFeedbackHost()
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
    val repository = koinInject<PluginRepository>()
    val manager = koinInject<PluginRuntimeManager>()
    val plugins by repository.plugins.collectAsState()
    val unavailable by manager.unavailableReason.collectAsState()
    val locale = Locale.current.language
    return { selected, desk, path ->
        buildPluginFileMenuActions(plugins.values, unavailable == null, selected, desk, path, locale, manager, scope, onFailure)
    }
}

@Composable
internal fun pluginToolboxEntries(): List<ToolboxEntry> {
    val repository = koinInject<PluginRepository>()
    val manager = koinInject<PluginRuntimeManager>()
    val installed by repository.plugins.collectAsState()
    val unavailable by manager.unavailableReason.collectAsState()
    return pluginToolboxEntries(installed.values.toList(), unavailable == null)
}

@Composable
internal fun pluginToolboxEntries(installed: List<InstalledPlugin>, available: Boolean): List<ToolboxEntry> {
    val navigator = LocalAppNavigator.currentOrThrow
    val locale = Locale.current.language
    return listOf(
        ToolboxEntry("plugins", AppStrings.plugin_title, pluginIcon(null)) { navigator.push(PluginManageScreen) },
    ) + if (!available) emptyList() else installed.filter { it.enabled }
        .sortedBy { pluginLocalizedText(it.manifest.name, locale) }.flatMap { plugin ->
            plugin.manifest.contributes.toolboxPages.map { page ->
                ToolboxEntry("plugin:${plugin.manifest.id}/${page.id}", pluginLocalizedText(page.title, locale), pluginIcon(page.icon)) {
                    navigator.openPluginPage(plugin.manifest.id, page.id)
                }
            }
        }
}

internal fun handlePluginNotificationClick(data: NotificationPayload, scope: CoroutineScope, koin: () -> Koin): Boolean {
    val pluginId = data["pluginId"] ?: return false
    scope.launch {
        val manager = koin().get<PluginRuntimeManager>()
        try {
            manager.send(pluginId, buildJsonObject {
                put("type", "notificationClick")
                put("id", data["pluginNotificationId"].orEmpty())
                put("data", data["pluginData"]?.let(Json::parseToJsonElement) ?: JsonNull)
            })
        } catch (failure: Exception) { manager.appendLog(pluginId, "warn", failure.message.orEmpty()) }
    }
    return true
}
