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
    "files.selection" -> AppStrings.plugin_perm_files_selection
    "files.watch" -> AppStrings.plugin_perm_files_watch
    "files.provider" -> AppStrings.plugin_perm_files_provider
    "storage.local" -> AppStrings.plugin_perm_storage_local
    "storage.secure" -> AppStrings.plugin_perm_storage_secure
    "database" -> AppStrings.plugin_perm_database
    "network.realtime" -> AppStrings.plugin_perm_network_realtime
    "oauth" -> AppStrings.plugin_perm_oauth
    "clipboard.read" -> AppStrings.plugin_perm_clipboard_read
    "clipboard.write" -> AppStrings.plugin_perm_clipboard_write
    "share" -> AppStrings.plugin_perm_share
    "camera" -> AppStrings.plugin_perm_camera
    "photos" -> AppStrings.plugin_perm_photos
    "devices" -> AppStrings.plugin_perm_devices
    "system.info" -> AppStrings.plugin_perm_system_info
    "events" -> AppStrings.plugin_perm_events
    "background" -> AppStrings.plugin_perm_background
    "services.call" -> AppStrings.plugin_perm_services_call
    "services.provide" -> AppStrings.plugin_perm_services_provide
    else -> permission
}

internal val PluginManifest.requestsDirectoryAccess: Boolean
    get() = "files.read" in permissions || "files.write" in permissions

internal val PluginManifest.hasExtensionDisclosure: Boolean
    get() = "files.selection" in permissions || "background" in permissions || "services.call" in permissions ||
        "services.provide" in permissions || "events" in permissions ||
        contributes.commands.any { it.background || it.external }

@Composable
internal fun PluginExtensionDisclosure(manifest: PluginManifest, modifier: Modifier = Modifier, listSubscriptions: Boolean = true) {
    if (!manifest.hasExtensionDisclosure) return
    val declarations = manifest.contributes
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(AppStrings.plugin_scope_extensions, style = MaterialTheme.typography.titleSmall)
        Text(AppStrings.plugin_scope_availability, style = MaterialTheme.typography.bodyMedium)
        if ("files.selection" in manifest.permissions) {
            Text(AppStrings.plugin_scope_selection, style = MaterialTheme.typography.bodyMedium)
        }
        if ("background" in manifest.permissions || declarations.commands.any { it.background || it.external }) {
            Text(AppStrings.plugin_scope_background, style = MaterialTheme.typography.bodyMedium)
        }
        PluginScopeEntries(AppStrings.plugin_scope_commands, declarations.commands.filter { it.background || it.external }
            .map { "${it.id} · ${it.triggers.joinToString()}" })
        if (listSubscriptions) {
            PluginScopeEntries(AppStrings.plugin_scope_subscriptions, declarations.subscriptions.map { "${it.event} · ${it.command}" })
        }
        PluginScopeEntries(AppStrings.plugin_scope_services, declarations.services.map { "${it.id} · ${it.version} · ${it.command}" })
        PluginScopeEntries(AppStrings.plugin_scope_recipients, declarations.dependencies.map { "${it.plugin} · ${it.service} · ${it.version}" })
    }
}

@Composable
private fun PluginScopeEntries(title: String, entries: List<String>) {
    if (entries.isEmpty()) return
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(entries.joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun PluginConsentHost(hostId: String, target: PluginWindowTarget? = null, isWindowFocused: Boolean = true) {
    val language = currentPluginLanguage()
    val controller = koinInject<PluginConsentController>()
    val pending by controller.request.collectAsState()
    val directories by controller.directoryRequest.collectAsState()
    val device by controller.deviceRequest.collectAsState()
    val selection by controller.selectionRequest.collectAsState()
    val foreground = pluginWindowForeground()
    SideEffect {
        controller.registerHost(PluginUiHostRegistration(hostId, target?.pluginId, target?.projectId, isWindowFocused, foreground))
    }
    DisposableEffect(controller, hostId) { onDispose { controller.unregisterHost(hostId) } }
    device?.takeIf { it.targetHostId == hostId }?.let { request ->
        val plugin = request.plugin
        key(request) {
            PluginDeviceConsentDialog(
                deviceId = request.deviceId,
                directory = request.directory,
                write = request.write,
                active = isWindowFocused && foreground && (plugin != null || target == null),
                pluginName = plugin?.let { it.i18n.name(it.manifest, language) },
                pluginId = plugin?.manifest?.id,
                onDecision = { controller.respond(request, it) },
            )
        }
    }
    selection?.takeIf { it.targetHostId == hostId }?.let { request ->
        PluginSelectionDialog(request.plugin, request.target, request.files, language) { controller.respond(request, it) }
    }
    pending?.takeIf { it.targetHostId == hostId }?.let { request ->
        val manifest = request.details.manifest
        val previous = request.details.previous
        val permissions = if (previous == manifest) request.details.permissions else manifest.permissions
        var selected by remember(request) { mutableStateOf(request.initialGrants.orEmpty()) }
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
                    if (previous != null && previous.version != manifest.version && request.details.developmentSource == null) {
                        Text(AppStrings.plugin_scope_upgrade, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (permissions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = AppStrings.plugin_permissions,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            permissions.forEach { permission ->
                                if (request.initialGrants != null) {
                                    PluginPermissionRowContent(
                                        permission = permission,
                                        checked = permission in selected,
                                        enabled = true,
                                        onToggle = { selected = if (it) selected + permission else selected - permission },
                                    )
                                } else Row(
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
                    PluginExtensionDisclosure(manifest)
                }
            },
            confirmButton = {
                FilledTonalButton({ controller.respond(request, true, selected) }) {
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
        if (request.details.deviceWrite != null && (!isWindowFocused || !foreground)) {
            LaunchedEffect(request) { controller.respond(request, null) }
        } else key(request) {
            PluginDirectoryRuleDialog(request.details.manifest, request.details.rules,
                onConfirm = { controller.respond(request, it) }, onDismiss = { controller.respond(request, null) },
                reason = request.details.reason, developmentSource = request.details.developmentSource,
                singleRule = request.details.rules.size == 1,
                deviceWrite = request.details.deviceWrite,
                availableSources = pluginDirectorySourceChoices(),
                displayName = request.details.i18n.name(request.details.manifest, language))
        }
    }
}

@Composable
internal fun PluginSelectionDialog(plugin: InstalledPlugin, target: PluginTarget, files: List<PluginSelectionPreview>,
    language: String, onDecision: (Boolean) -> Unit) {
    val manifest = plugin.manifest
    AlertDialog(
        onDismissRequest = { onDecision(false) },
        title = { Text(AppStrings.plugin_selection_review) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(plugin.i18n.name(manifest, language) + " · " + plugin.extensions.title(target, language),
                    style = MaterialTheme.typography.titleMedium)
                Text("${manifest.id} · ${manifest.version}", style = MaterialTheme.typography.bodySmall)
                Text(AppStrings.plugin_selection_lifetime)
                if (target.selection == "create") Text(AppStrings.plugin_selection_no_overwrite)
                files.forEach { item ->
                    HorizontalDivider()
                    Text(AppStrings.plugin_selection_input, style = MaterialTheme.typography.labelLarge)
                    Text(item.input)
                    item.output?.let { path ->
                        Text(AppStrings.plugin_selection_output, style = MaterialTheme.typography.labelLarge)
                        Text(path)
                    }
                }
            }
        },
        confirmButton = { FilledTonalButton({ onDecision(true) }) { Text(AppStrings.plugin_selection_once) } },
        dismissButton = { TextButton({ onDecision(false) }) { Text(AppStrings.ui_cancel) } },
    )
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
    val hasFilePermissions = manifest.requestsDirectoryAccess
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

            Text(AppStrings.plugin_scope_directories, style = MaterialTheme.typography.bodyMedium)
            if (directories.any { it.endpoint == "device" }) {
                Text(AppStrings.plugin_device_metadata_only, style = MaterialTheme.typography.bodyMedium)
            }
            if (directories.any { it.endpoint == "share" || it.endpoint == "network" }) {
                Text(AppStrings.plugin_remote_metadata_only, style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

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
