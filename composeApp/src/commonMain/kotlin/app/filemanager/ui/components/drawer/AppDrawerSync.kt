package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import app.filemanager.ui.screen.sync.SyncEditScreen
import app.filemanager.ui.screen.sync.SyncManageScreen
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.SyncState
import org.koin.compose.koinInject

@Composable
fun AppDrawerSync() {
    val mainState = koinInject<MainState>()
    val drawerState = koinInject<DrawerState>()
    val syncState = koinInject<SyncState>()
    val isExpandSync by drawerState.isExpandSync.collectAsState()

    AppDrawerItem(
        "同步(${syncState.tasks.size})",
        actions = {
            Row {
                Icon(
                    Icons.Default.Add,
                    null,
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(SyncEditScreen()) }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (isExpandSync) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    null,
                    Modifier
                        .clip(RoundedCornerShape(25.dp))
                        .clickable { drawerState.updateExpandSync(!isExpandSync) }
                )
            }
        }
    ) {
        if (!isExpandSync) return@AppDrawerItem

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Sync, contentDescription = null) },
            label = { Text("同步管理") },
            selected = false,
            onClick = { mainState.pushScreen(SyncManageScreen) },
            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
        )

        syncState.tasks.take(5).forEach { task ->
            NavigationDrawerItem(
                icon = { Icon(Icons.Default.Sync, contentDescription = null) },
                label = {
                    Text(
                        task.name.ifBlank { "未命名同步" },
                        maxLines = 1,
                    )
                },
                selected = false,
                onClick = {
                    mainState.pushScreen(SyncManageScreen)
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }
    }
}
