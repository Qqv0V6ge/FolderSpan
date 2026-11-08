package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.*
import com.folderspan.utils.LogKit
import com.folderspan.ui.effects.UserNotificationLifecycleEffect
import com.folderspan.ui.state.main.MainState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import strings.AppStrings

internal fun pluginPermissionLabel(permission: String) = when (permission) {
    "storage" -> AppStrings.plugin_storage
    "files.read" -> AppStrings.plugin_files_read
    "files.write" -> AppStrings.plugin_files_write
    "network" -> AppStrings.plugin_network
    "notifications" -> AppStrings.plugin_notifications
    "alarms" -> AppStrings.plugin_alarms
    "account.read" -> AppStrings.plugin_account_read
    else -> permission
}

@Composable
internal fun PluginConsentHost() {
    val language = currentPluginLanguage()
    val controller = koinInject<PluginConsentController>()
    val pending by controller.request.collectAsState()
    val directories by controller.directoryRequest.collectAsState()
    DisposableEffect(controller) { controller.attachHost(); onDispose { controller.detachHost() } }
    pending?.let { request ->
        val manifest = request.details.manifest
        AlertDialog(
            onDismissRequest = { controller.respond(request, false) },
            title = { Text(AppStrings.plugin_consent) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = request.details.i18n.name(manifest, language),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "${manifest.id} · ${manifest.version}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        request.details.developmentSource?.let {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = AppStrings.plugin_dev_source + ": " + it,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                    request.details.i18n.description(manifest, language)?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (manifest.permissions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = AppStrings.plugin_permissions,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            manifest.permissions.forEach { permission ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.size(4.dp)
                                    ) {}
                                    Text(
                                        text = pluginPermissionLabel(permission),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                    PluginScopeDetails(manifest, directories = request.details.directoryGrants ?: manifest.files.directories)
                }
            },
            confirmButton = {
                FilledTonalButton({ controller.respond(request, true) }) {
                    Text(AppStrings.plugin_allow)
                }
            },
            dismissButton = {
                TextButton({ controller.respond(request, false) }) {
                    Text(AppStrings.ui_cancel)
                }
            },
        )
    }
    directories?.let { request ->
        PluginDirectoryRuleDialog(request.details.manifest, request.details.rules,
            onConfirm = { controller.respond(request, it) }, onDismiss = { controller.respond(request, null) },
            reason = request.details.reason, developmentSource = request.details.developmentSource,
            singleRule = request.details.rules.size == 1,
            availableSources = pluginDirectorySourceChoices(),
            displayName = request.details.i18n.name(request.details.manifest, language))
    }
}

@Composable
internal fun PluginScopeDetails(manifest: PluginManifest, modifier: Modifier = Modifier,
    directories: List<PluginDirectoryRule> = manifest.files.directories) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (manifest.permissions.any { it.startsWith("files.") }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AppStrings.plugin_endpoints,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = manifest.files.endpoints.joinToString(", "),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
        if (manifest.permissions.any { it.startsWith("files.") }) {
            Text("目录规则", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (directories.isEmpty()) Text("未授权任何目录", style = MaterialTheme.typography.bodyMedium)
            directories.forEach { rule ->
                Text("${rule.endpoint}${rule.id?.let { " · $it" }.orEmpty()}\n${rule.pattern}",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        if ("network" in manifest.permissions) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AppStrings.plugin_hosts,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = manifest.network.hosts.joinToString("\n"),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

@Composable
internal fun PluginRuntimeEffect() {
    val manager = koinInject<PluginRuntimeManager>()
    val scheduler = koinInject<PluginAlarmScheduler>()
    val development = koinInject<PluginDevelopmentManager>()
    LaunchedEffect(manager) {
        try {
            manager.initialize()
            development.initialize()
            scheduler.start(this)
            awaitCancellation()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { LogKit.w("Plugin initialization failed; see plugin management for details") }
        finally { scheduler.stop(); withContext(NonCancellable) { development.close(); manager.close() } }
    }
}

@Composable
internal fun PluginFeedbackHost() {
    val manager = koinInject<PluginRuntimeManager>()
    val repository = koinInject<PluginRepository>()
    val states by manager.states.collectAsState()
    val plugins by repository.plugins.collectAsState()
    val mainState = koinInject<MainState>()
    val language = currentPluginLanguage()
    val authorizationGeneration = com.folderspan.proPluginAuthorizationGeneration()
    var appForeground by remember { mutableStateOf(false) }
    val onForeground = remember { { value: Boolean -> appForeground = value } }
    UserNotificationLifecycleEffect(onForeground)
    PluginAuthorizationNoticeHost(states.filterKeys { it in plugins }.mapValues { (_, state) -> state.forAuthorizationGeneration(authorizationGeneration) },
        plugins.mapValues { (_, plugin) -> plugin.i18n.name(plugin.manifest, language) },
        appForeground && LocalWindowInfo.current.isWindowFocused,
        onManage = { mainState.requestOpenScreen(PluginManageScreen) })
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(manager) {
        manager.toasts.collect { event ->
            if (event.global) {
                val name = repository.plugins.value[event.pluginId]?.manifest?.name ?: event.pluginId
                snackbar.showSnackbar("$name · ${event.message}")
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) }
}
