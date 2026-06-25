package app.filemanager.ui.screen.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.permission.PermissionAction
import app.filemanager.permission.PermissionIds
import app.filemanager.permission.PermissionStatus
import app.filemanager.permission.PlatformPermission
import app.filemanager.permission.PlatformPermissionProvider
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.effects.OnAppResumeEffect
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import app.filemanager.ui.state.settings.SettingsState

/**
 * 权限设置页面
 */
class PermissionSettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val permissions = remember { PlatformPermissionProvider.permissions() }
        val statusMap = remember { mutableStateMapOf<String, PermissionStatus>() }
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val settingsState = koinInject<SettingsState>()
        val rootStartupRequestEnabled by settingsState.rootStartupRequestEnabled.collectAsState()

        suspend fun refreshStatuses() {
            permissions.forEach { permission ->
                statusMap[permission.id] = PlatformPermissionProvider.status(permission)
            }
        }

        LaunchedEffect(permissions) {
            refreshStatuses()
        }

        OnAppResumeEffect {
            scope.launch { refreshStatuses() }
        }

        AppScaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = { Text("权限") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                errorState = if (permissions.isEmpty()) {
                    GridListErrorState.EmptyData()
                } else {
                    null
                }
            ) {
                items(permissions, key = { item ->  item.id }) { permission ->
                    val status = statusMap[permission.id] ?: PermissionStatus.NotDetermined
                    PermissionListItem(
                        permission = permission,
                        status = status,
                        onRequest = {
                            PlatformPermissionProvider.request(permission) { result ->
                                statusMap[permission.id] = result
                                permissionRequestMessage(permission, result)?.let { message ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar(message)
                                    }
                                }
                            }
                        },
                        onOpenSettings = { PlatformPermissionProvider.openSettings(permission) },
                        rootStartupRequestEnabled = rootStartupRequestEnabled,
                        onRootStartupRequestChange = settingsState::setRootStartupRequestEnabled
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionListItem(
    permission: PlatformPermission,
    status: PermissionStatus,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    rootStartupRequestEnabled: Boolean,
    onRootStartupRequestChange: (Boolean) -> Unit
) {
    val title = permission.title.ifBlank { permission.id }
    val description = permission.description.ifBlank { "未知权限" }
    val action = permission.action
    val actionConfig = permissionActionConfig(
        action = action,
        status = status,
        onRequest = onRequest,
        onOpenSettings = onOpenSettings
    )

    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text(description)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "状态: ${permissionStatusLabel(status)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (permission.id == PermissionIds.Root) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "启动时请求 Root: ${if (rootStartupRequestEnabled) "已开启" else "已关闭"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        trailingContent = {
            Column {
                actionConfig?.let { config ->
                    TextButton(onClick = config.onClick, enabled = config.enabled) {
                        Text(config.label)
                    }
                }
                if (permission.id == PermissionIds.Root) {
                    Switch(
                        checked = rootStartupRequestEnabled,
                        onCheckedChange = onRootStartupRequestChange
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
}

private data class PermissionActionConfig(
    val label: String,
    val enabled: Boolean,
    val onClick: () -> Unit
)

private fun permissionActionConfig(
    action: PermissionAction,
    status: PermissionStatus,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit
): PermissionActionConfig? {
    if (action == PermissionAction.None) {
        return null
    }
    return when {
        status == PermissionStatus.Unsupported -> PermissionActionConfig(
            label = "不可用",
            enabled = false,
            onClick = {}
        )
        status == PermissionStatus.Granted -> PermissionActionConfig(
            label = "关闭",
            enabled = true,
            onClick = onOpenSettings
        )
        action == PermissionAction.OpenSettings -> PermissionActionConfig(
            label = "前往设置",
            enabled = true,
            onClick = onOpenSettings
        )
        else -> PermissionActionConfig(
            label = "请求",
            enabled = true,
            onClick = onRequest
        )
    }
}

private fun permissionRequestMessage(permission: PlatformPermission, status: PermissionStatus): String? {
    val title = permission.title.ifBlank { permission.id }
    return when (status) {
        PermissionStatus.Granted -> "已授权$title"
        PermissionStatus.Denied -> "${title}授权被拒绝"
        PermissionStatus.Unsupported -> "${title}在当前平台或运行方式下不可用"
        PermissionStatus.NotDetermined -> "${title}仍未授权"
    }
}

private fun permissionStatusLabel(status: PermissionStatus): String = when (status) {
    PermissionStatus.Granted -> "已授权"
    PermissionStatus.Denied -> "已拒绝"
    PermissionStatus.NotDetermined -> "未请求"
    PermissionStatus.Unsupported -> "不支持"
}
