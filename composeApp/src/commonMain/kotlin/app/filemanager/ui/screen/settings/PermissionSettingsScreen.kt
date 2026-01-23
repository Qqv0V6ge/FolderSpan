package app.filemanager.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.exception.EmptyDataException
import app.filemanager.permission.PermissionAction
import app.filemanager.permission.PermissionIds
import app.filemanager.permission.PermissionStatus
import app.filemanager.permission.PlatformPermission
import app.filemanager.permission.PlatformPermissionProvider
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.effects.OnAppResumeEffect
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch

/**
 * 权限设置页面
 */
class PermissionSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val permissions = remember { PlatformPermissionProvider.permissions() }
        val statusMap = remember { mutableStateMapOf<String, PermissionStatus>() }
        val scope = rememberCoroutineScope()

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
                exception = if (permissions.isEmpty()) EmptyDataException() else null
            ) {
                items(permissions, key = { it.id }) { permission ->
                    val status = statusMap[permission.id] ?: PermissionStatus.NotDetermined
                    PermissionListItem(
                        permission = permission,
                        status = status,
                        onRequest = {
                            PlatformPermissionProvider.request(permission) { result ->
                                statusMap[permission.id] = result
                            }
                        },
                        onOpenSettings = { PlatformPermissionProvider.openSettings(permission) }
                    )
                }
            }
        }
    }
}

private data class PermissionDisplay(
    val title: String,
    val description: String
)

@Composable
private fun PermissionListItem(
    permission: PlatformPermission,
    status: PermissionStatus,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val display = permissionDisplay(permission)
    val action = permission.action
    val actionConfig = permissionActionConfig(
        action = action,
        status = status,
        onRequest = onRequest,
        onOpenSettings = onOpenSettings
    )

    ListItem(
        headlineContent = { Text(display.title) },
        supportingContent = {
            Column {
                Text(display.description)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "状态: ${permissionStatusLabel(status)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            actionConfig?.let { config ->
                TextButton(onClick = config.onClick, enabled = config.enabled) {
                    Text(config.label)
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
}

private fun permissionDisplay(permission: PlatformPermission): PermissionDisplay = when (permission.id) {
    PermissionIds.ReadExternalStorage -> PermissionDisplay(
        title = "存储权限",
        description = "用于读取、写入与管理设备文件"
    )
    PermissionIds.AllFilesAccess -> PermissionDisplay(
        title = "所有文件访问",
        description = "允许访问所有路径的文件以完成管理操作"
    )
    PermissionIds.Notifications -> PermissionDisplay(
        title = "通知权限",
        description = "用于显示设备连接、分享与后台状态提示"
    )
    PermissionIds.BatteryOptimization -> PermissionDisplay(
        title = "电池优化",
        description = "允许忽略电池优化以保持后台稳定运行"
    )
    PermissionIds.Shizuku -> PermissionDisplay(
        title = "Shizuku 权限",
        description = "用于通过 Shizuku 执行受限的文件管理操作"
    )
    else -> PermissionDisplay(
        title = permission.id,
        description = "未知权限"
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

private fun permissionStatusLabel(status: PermissionStatus): String = when (status) {
    PermissionStatus.Granted -> "已授权"
    PermissionStatus.Denied -> "已拒绝"
    PermissionStatus.NotDetermined -> "未请求"
    PermissionStatus.Unsupported -> "不支持"
}
