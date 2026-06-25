package app.filemanager.ui.screen.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import org.koin.compose.koinInject

/**
 * 设置 -> 页面（二级页面）
 */
class PageSettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val drawerState = koinInject<DrawerState>()
        val isShowDevice by drawerState.isShowDevice.collectAsState()
        val isShowWebRtc by drawerState.isShowWebRtc.collectAsState()
        val isShowNetwork by drawerState.isShowNetwork.collectAsState()
        val isShowSync by drawerState.isShowSync.collectAsState()
        val isFileGridView by drawerState.isFileGridView.collectAsState()

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("页面") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "侧边栏",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item {
                    PageVisibilitySwitchItem(
                        title = "设备",
                        subtitle = "显示侧边栏中的设备页面",
                        checked = isShowDevice,
                        onCheckedChange = drawerState::updateShowDevice
                    )
                }

                item {
                    PageVisibilitySwitchItem(
                        title = "WebRTC",
                        subtitle = "显示侧边栏中的 WebRTC 页面",
                        checked = isShowWebRtc,
                        onCheckedChange = drawerState::updateShowWebRtc
                    )
                }

                item {
                    PageVisibilitySwitchItem(
                        title = "网络",
                        subtitle = "显示侧边栏中的网络页面",
                        checked = isShowNetwork,
                        onCheckedChange = drawerState::updateShowNetwork
                    )
                }

                item {
                    PageVisibilitySwitchItem(
                        title = "同步",
                        subtitle = "显示侧边栏中的同步页面",
                        checked = isShowSync,
                        onCheckedChange = drawerState::updateShowSync
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "文件",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item {
                    PageVisibilitySwitchItem(
                        title = "网格展示",
                        subtitle = "文件页面使用网格布局展示文件",
                        checked = isFileGridView,
                        onCheckedChange = drawerState::updateFileGridView
                    )
                }
            }
        }
    }
}

@Composable
private fun PageVisibilitySwitchItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    )
}
