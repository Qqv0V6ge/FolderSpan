package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.folderspan.PluginWindowTarget
import com.folderspan.plugin.*
import com.folderspan.ui.effects.UserNotificationLifecycleEffect
import com.folderspan.ui.state.main.MainState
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
internal fun PluginConsentHost(hostId: String, target: PluginWindowTarget? = null, isWindowFocused: Boolean = true) {
    val language = currentPluginLanguage()
    val controller = koinInject<PluginConsentController>()
    val pending by controller.request.collectAsState()
    val directories by controller.directoryRequest.collectAsState()
    val maintenance by controller.maintenanceRequest.collectAsState()
    val foreground = pluginWindowForeground()
    SideEffect {
        controller.registerHost(PluginUiHostRegistration(hostId, target?.pluginId, target?.projectId, isWindowFocused, foreground))
    }
    DisposableEffect(controller, hostId) { onDispose { controller.unregisterHost(hostId) } }
    maintenance?.takeIf { it.targetHostId == hostId }?.let { request ->
        AlertDialog(
            onDismissRequest = { controller.respond(request, false) },
            title = { Text(if (request.clearData) AppStrings.plugin_storage_clear_confirm_title else AppStrings.plugin_uninstall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${request.manifest.id} · ${request.manifest.version}")
                    Text(if (request.clearData) AppStrings.plugin_storage_clear_hint else AppStrings.plugin_uninstall_message)
                }
            },
            confirmButton = { TextButton({ controller.respond(request, true) }) { Text(AppStrings.ui_confirm) } },
            dismissButton = { TextButton({ controller.respond(request, false) }) { Text(AppStrings.ui_cancel) } },
        )
    }
    pending?.takeIf { it.targetHostId == hostId }?.let { request ->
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
    directories?.takeIf { it.targetHostId == hostId }?.let { request ->
        PluginDirectoryRuleDialog(request.details.manifest, request.details.rules,
            onConfirm = { controller.respond(request, it) }, onDismiss = { controller.respond(request, null) },
            reason = request.details.reason, developmentSource = request.details.developmentSource,
            singleRule = request.details.singleRule,
            availableSources = pluginDirectorySourceChoices(),
            displayName = request.details.i18n.name(request.details.manifest, language))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginScopeDetails(
    manifest: PluginManifest,
    modifier: Modifier = Modifier,
    directories: List<PluginDirectoryRule> = manifest.files.directories,
    onEditDirectories: (() -> Unit)? = null,
    editDirectoriesEnabled: Boolean = true,
) {
    val hasFilePermissions = manifest.permissions.any { it.startsWith("files.") }
    val hasNetworkPermission = "network" in manifest.permissions
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (hasFilePermissions) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AppStrings.plugin_endpoints,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    manifest.files.endpoints.forEach { endpoint ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = endpoint,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            if (hasNetworkPermission || true) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = AppStrings.plugin_directory_rules,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onEditDirectories != null) {
                        FilledTonalButton(
                            onClick = onEditDirectories,
                            enabled = editDirectoriesEnabled,
                            shapes = ButtonDefaults.shapes(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = AppStrings.plugin_edit_directory_grants,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                if (directories.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = AppStrings.plugin_directory_rules_empty,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        directories.forEach { rule ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = rule.pattern,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = "${rule.endpoint}${rule.id?.let { " · $it" }.orEmpty()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (hasFilePermissions && hasNetworkPermission) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        }
        if (hasNetworkPermission) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AppStrings.plugin_hosts,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    manifest.network.hosts.forEach { host ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Language,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = host,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun pluginWindowForeground(): Boolean {
    var foreground by remember { mutableStateOf(false) }
    UserNotificationLifecycleEffect(remember { { value: Boolean -> foreground = value } })
    return foreground
}

@Composable
internal fun PluginProcessWindowEffect() {
    val coordinator = koinInject<PluginProcessRuntimeCoordinator>()
    val host = remember { Any() }
    UserNotificationLifecycleEffect(remember(coordinator, host) {
        { foreground -> coordinator.setHostForeground(host, foreground) }
    })
    DisposableEffect(coordinator, host) { onDispose { coordinator.removeHost(host) } }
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
    val toastLanguage by rememberUpdatedState(language)
    LaunchedEffect(manager) {
        manager.toasts.collect { event ->
            if (event.global) {
                val name = repository.plugins.value[event.pluginId]?.let { it.i18n.name(it.manifest, toastLanguage) }
                    ?: event.pluginId
                snackbar.showSnackbar("$name · ${event.message}")
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) }
}
