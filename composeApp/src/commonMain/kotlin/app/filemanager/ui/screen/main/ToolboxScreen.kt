package app.filemanager.ui.screen.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.device.DeviceConnectionManagementScreen
import app.filemanager.ui.screen.network.NetworkManageScreen
import app.filemanager.ui.screen.sync.SyncManageScreen
import app.filemanager.ui.state.main.DrawerState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject

class ToolboxScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val drawerState = koinInject<DrawerState>()
        val isShowDevice by drawerState.isShowDevice.collectAsState()
        val isShowNetwork by drawerState.isShowNetwork.collectAsState()
        val isShowSync by drawerState.isShowSync.collectAsState()
        var showDrawerSettingsDialog by remember { mutableStateOf(false) }
        val tools = listOf(
            ToolboxEntry(
                title = "同步管理",
                icon = Icons.Default.Sync,
                onClick = { navigator.push(SyncManageScreen) },
            ),
            ToolboxEntry(
                title = "网络管理",
                icon = Icons.Default.Language,
                onClick = { navigator.push(NetworkManageScreen()) },
            ),
            ToolboxEntry(
                title = "设备连接管理",
                icon = Icons.Default.Devices,
                onClick = { navigator.push(DeviceConnectionManagementScreen()) },
            ),
        )

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("工具箱") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        IconButton(onClick = { showDrawerSettingsDialog = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "抽屉显示设置")
                        }
                    }
                )
            }
        ) { paddingValues ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            ) {
                items(tools, key = { item -> item.title }) { item ->
                    ToolboxGridItem(
                        item = item,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.95f),
                    )
                }
            }
        }

        if (showDrawerSettingsDialog) {
            DrawerVisibilitySettingsDialog(
                isShowDevice = isShowDevice,
                isShowNetwork = isShowNetwork,
                isShowSync = isShowSync,
                onShowDeviceChange = drawerState::updateShowDevice,
                onShowNetworkChange = drawerState::updateShowNetwork,
                onShowSyncChange = drawerState::updateShowSync,
                onDismiss = { showDrawerSettingsDialog = false }
            )
        }
    }
}

private data class ToolboxEntry(
    val title: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@Composable
private fun DrawerVisibilitySettingsDialog(
    isShowDevice: Boolean,
    isShowNetwork: Boolean,
    isShowSync: Boolean,
    onShowDeviceChange: (Boolean) -> Unit,
    onShowNetworkChange: (Boolean) -> Unit,
    onShowSyncChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("抽屉显示设置") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                DrawerVisibilityItem(
                    title = "设备",
                    checked = isShowDevice,
                    onCheckedChange = onShowDeviceChange
                )
                DrawerVisibilityItem(
                    title = "网络",
                    checked = isShowNetwork,
                    onCheckedChange = onShowNetworkChange
                )
                DrawerVisibilityItem(
                    title = "同步",
                    checked = isShowSync,
                    onCheckedChange = onShowSyncChange
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成")
            }
        }
    )
}

@Composable
private fun DrawerVisibilityItem(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ToolboxGridItem(
    item: ToolboxEntry,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = item.onClick,
        modifier = modifier,
        shape = RoundedCornerShape(0.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.Transparent
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(38.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
