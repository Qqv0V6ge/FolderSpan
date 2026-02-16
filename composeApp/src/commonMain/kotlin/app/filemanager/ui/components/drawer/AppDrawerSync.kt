package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.ui.screen.sync.SyncEditScreen
import app.filemanager.ui.screen.sync.SyncManageScreen
import app.filemanager.ui.screen.sync.SyncRunDetailScreen
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.SyncRunStatus
import app.filemanager.ui.state.main.SyncState
import org.koin.compose.koinInject

@Composable
fun AppDrawerSync() {
    val mainState = koinInject<MainState>()
    val syncState = koinInject<SyncState>()
    val drawerState = koinInject<DrawerState>()
    val isExpandSync by drawerState.isExpandSync.collectAsState()
    val tasks = syncState.tasks.sortedByDescending { item -> item.updatedAt }

    AppDrawerItem(
        title = "同步(${tasks.size})",
        actions = {
            Row {
                Icon(
                    Icons.Default.Add,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(SyncEditScreen()) }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Settings,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(SyncManageScreen) }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (isExpandSync) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { drawerState.updateExpandSync(!isExpandSync) }
                )
            }
        }
    ) {
        if (!isExpandSync) return@AppDrawerItem

        if (tasks.isEmpty()) {
            NavigationDrawerItem(
                icon = { Icon(Icons.Default.Sync, contentDescription = null) },
                label = { Text("暂无同步任务") },
                selected = false,
                onClick = { mainState.pushScreen(SyncEditScreen()) },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
            return@AppDrawerItem
        }

        for (task in tasks) {
            NavigationDrawerItem(
                icon = { SyncStatusIcon(task.lastStatus) },
                label = {
                    Column {
                        Text(
                            text = task.name.ifBlank { "未命名同步" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = syncStatusLabel(task.lastStatus),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                selected = false,
                badge = {
                    Icon(
                        if (task.lastStatus == SyncRunStatus.Running) Icons.Default.Stop else Icons.Default.PlayArrow,
                        if (task.lastStatus == SyncRunStatus.Running) "停止同步" else "立即同步",
                        Modifier
                            .clip(RoundedCornerShape(25.dp))
                            .clickable {
                                if (task.lastStatus == SyncRunStatus.Running) {
                                    syncState.cancelActiveRun(task.id)
                                } else {
                                    syncState.runNow(task.id)
                                }
                            }
                    )
                },
                onClick = { mainState.pushScreen(SyncRunDetailScreen(task.id)) },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }
    }
}

@Composable
private fun SyncStatusIcon(status: SyncRunStatus) {
    when (status) {
        SyncRunStatus.Running -> CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 3.dp
        )

        SyncRunStatus.Success -> Icon(Icons.Default.CheckCircle, contentDescription = null)
        SyncRunStatus.Queued -> Icon(Icons.Default.Schedule, contentDescription = null)
        SyncRunStatus.PartialSuccess -> Icon(Icons.Outlined.ErrorOutline, contentDescription = null)
        SyncRunStatus.Failure -> Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error
        )

        SyncRunStatus.Canceled -> Icon(Icons.Default.Stop, contentDescription = null)
        SyncRunStatus.Idle -> Icon(Icons.Default.Sync, contentDescription = null)
    }
}

private fun syncStatusLabel(status: SyncRunStatus): String {
    return when (status) {
        SyncRunStatus.Idle -> "空闲"
        SyncRunStatus.Queued -> "排队中"
        SyncRunStatus.Running -> "执行中"
        SyncRunStatus.Success -> "成功"
        SyncRunStatus.PartialSuccess -> "部分成功"
        SyncRunStatus.Failure -> "失败"
        SyncRunStatus.Canceled -> "已取消"
    }
}
