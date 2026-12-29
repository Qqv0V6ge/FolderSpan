package com.folderspan.ui.screen.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.folderspan.permission.PermissionAction
import com.folderspan.permission.PermissionIds
import com.folderspan.permission.PermissionStatus
import com.folderspan.permission.PlatformPermission
import com.folderspan.permission.PlatformPermissionProvider
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.showLatestSnackbar
import com.folderspan.ui.effects.OnAppResumeEffect
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.settings.SettingsState
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

/**
 * 权限设置页面
 */
class PermissionSettingsScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val permissions = remember { PlatformPermissionProvider.permissions() }
        val permissionState = remember { PermissionSettingsStatusState(PlatformPermissionProvider::status) }
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var settingsGuide by remember { mutableStateOf<PlatformPermission?>(null) }
        val settingsState = koinInject<SettingsState>()
        val rootStartupRequestEnabled by settingsState.rootStartupRequestEnabled.collectAsState()

        LaunchedEffect(permissions) {
            permissionState.refresh(permissions)
        }

        OnAppResumeEffect {
            scope.launch { permissionState.refresh(permissions) }
        }

        SettingsScaffold(
            title = AppStrings.ui_permissions,
            onBack = navigator::pop,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            actions = {
                TextButton(
                    onClick = { scope.launch { permissionState.refresh(permissions) } },
                    enabled = !permissionState.refreshing,
                ) { Text(AppStrings.permission_refresh_action) }
            },
        ) { modifier ->
            GridList(
                modifier = modifier,
                isEmpty = permissions.isEmpty(),
                adaptiveMinCellSize = 400.dp,
                horizontalSpacing = 16.dp,
                verticalSpacing = 8.dp,
            ) {
                items(permissions, key = { item -> item.id }) { permission ->
                    val status = permissionState.statuses[permission.id] ?: PermissionStatus.Unknown
                    PermissionListItem(
                        permission = permission,
                        status = status,
                        onRequest = {
                            PlatformPermissionProvider.request(permission) { result ->
                                scope.launch {
                                    permissionState.onRequestResult(permission.id, result)
                                    permissionRequestMessage(permission, result)?.let { message ->
                                        snackbarHostState.showLatestSnackbar(message)
                                    }
                                }
                            }
                        },
                        onOpenSettings = {
                            if (permission.action == PermissionAction.ShowInstructions || !permission.settingsInstructions.isNullOrBlank()) {
                                settingsGuide = permission
                            } else {
                                PlatformPermissionProvider.openSettings(permission)
                            }
                        },
                        rootStartupRequestEnabled = rootStartupRequestEnabled,
                        onRootStartupRequestChange = settingsState::setRootStartupRequestEnabled
                    )
                }
            }
        }
        settingsGuide?.let { permission ->
            PermissionSettingsInstructionsDialog(permission, onDismiss = { settingsGuide = null })
        }
    }
}

@Composable
internal fun PermissionSettingsInstructionsDialog(
    permission: PlatformPermission,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(permission.title) },
        text = {
            Text(
                permission.settingsInstructions?.takeIf { it.isNotBlank() } ?: permission.description,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_confirm) } },
        modifier = modifier,
    )
}

@Composable
internal fun PermissionListItem(
    permission: PlatformPermission,
    status: PermissionStatus,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    rootStartupRequestEnabled: Boolean,
    onRootStartupRequestChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = permission.title.ifBlank { permission.id }
    val description = permission.description.ifBlank { AppStrings.ui_unknown_permissions }
    val action = permission.action
    val settingsLabel = if (permission.settingsInstructions.isNullOrBlank()) {
        AppStrings.ui_go_settings
    } else {
        AppStrings.permission_settings_instructions_action
    }
    val actionConfig = permissionActionConfig(
        action = action,
        status = status,
        settingsLabel = settingsLabel,
        onRequest = onRequest,
        onOpenSettings = onOpenSettings
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                AppStrings.ui_status_arg0.format(arg0 = permissionStatusLabel(status)),
                style = MaterialTheme.typography.labelLarge,
                color = if (status == PermissionStatus.Granted) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                actionConfig?.let { config ->
                    TextButton(onClick = config.onClick, enabled = config.enabled) {
                        Text(config.label)
                    }
                }
                if ((status == PermissionStatus.Unknown && action in setOf(PermissionAction.Request, PermissionAction.RequestOnce)) ||
                    (status == PermissionStatus.Denied && action == PermissionAction.Request) ||
                    (status == PermissionStatus.Unsupported && action != PermissionAction.ShowInstructions && !permission.settingsInstructions.isNullOrBlank())
                ) {
                    TextButton(onClick = onOpenSettings) {
                        Text(settingsLabel)
                    }
                }
            }
            if (permission.id == PermissionIds.Root) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        AppStrings.ui_request_root_startup_arg0.format(
                            arg0 = if (rootStartupRequestEnabled) AppStrings.ui_already_turned else AppStrings.ui_status_closed,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = rootStartupRequestEnabled,
                        onCheckedChange = onRootStartupRequestChange,
                        modifier = Modifier.semantics { contentDescription = title },
                    )
                }
            }
        }
    }
}

private data class PermissionActionConfig(
    val label: String,
    val enabled: Boolean,
    val onClick: () -> Unit
)

private fun permissionActionConfig(
    action: PermissionAction,
    status: PermissionStatus,
    settingsLabel: String,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit
): PermissionActionConfig? {
    if (action == PermissionAction.None) {
        return null
    }
    return when {
        action == PermissionAction.ShowInstructions -> PermissionActionConfig(
            label = AppStrings.permission_settings_instructions_action,
            enabled = true,
            onClick = onOpenSettings
        )
        status == PermissionStatus.Unsupported -> PermissionActionConfig(
            label = AppStrings.ui_not_available,
            enabled = false,
            onClick = {}
        )
        status == PermissionStatus.Granted || action == PermissionAction.OpenSettings ||
            action == PermissionAction.RequestOnce && status == PermissionStatus.Denied -> PermissionActionConfig(
            label = settingsLabel,
            enabled = true,
            onClick = onOpenSettings
        )
        else -> PermissionActionConfig(
            label = AppStrings.ui_request,
            enabled = true,
            onClick = onRequest
        )
    }
}

private fun permissionRequestMessage(permission: PlatformPermission, status: PermissionStatus): String? {
    val title = permission.title.ifBlank { permission.id }
    return when (status) {
        PermissionStatus.Granted -> AppStrings.ui_authorized_arg0.format(arg0 = title)
        PermissionStatus.Denied -> AppStrings.ui_arg0_authorization_denied.format(arg0 = title)
        PermissionStatus.Unsupported -> AppStrings.ui_arg0_not_available_current_platform_runtime.format(arg0 = title)
        PermissionStatus.NotDetermined -> AppStrings.ui_arg0_still_not_authorized.format(arg0 = title)
        PermissionStatus.Unknown -> if (permission.action == PermissionAction.RequestOnce) {
            AppStrings.permission_request_check_in_settings
        } else {
            AppStrings.permission_request_confirm_in_settings
        }
    }
}

private fun permissionStatusLabel(status: PermissionStatus): String = when (status) {
    PermissionStatus.Granted -> AppStrings.ui_authorized
    PermissionStatus.Denied -> AppStrings.ui_rejected
    PermissionStatus.NotDetermined -> AppStrings.ui_not_requested
    PermissionStatus.Unknown -> AppStrings.permission_status_confirm_in_settings
    PermissionStatus.Unsupported -> AppStrings.ui_not_supported
}

@Preview(widthDp = 360, heightDp = 400)
@Composable
private fun LocalNetworkPermissionPreview() {
    MaterialTheme {
        PermissionListItem(
            permission = PlatformPermission(
                PermissionIds.LocalNetwork,
                PermissionAction.Request,
                AppStrings.permission_local_network_title,
                AppStrings.permission_local_network_macos_description,
            ),
            status = PermissionStatus.Unknown,
            onRequest = {},
            onOpenSettings = {},
            rootStartupRequestEnabled = false,
            onRootStartupRequestChange = {},
        )
    }
}
