package app.filemanager.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.filemanager.permission.PlatformPermissionProvider
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow

/**
 * 设置页面
 */
class SettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val permissions = remember { PlatformPermissionProvider.permissions() }
        val settingsItems = listOf(
            SettingItem(
                title = "外观",
                subtitle = "切换主题模式、动态取色与自定义主题色",
                onClick = { navigator.push(AppearanceSettingsScreen()) }
            ),
            SettingItem(
                title = "页面",
                subtitle = "配置侧边栏显示开关",
                onClick = { navigator.push(PageSettingsScreen()) }
            ),
            SettingItem(
                title = "插件",
                subtitle = "配置插件存储上限",
                onClick = { navigator.push(PluginSettingsScreen()) }
            ),
            SettingItem(
                title = "文件共享",
                subtitle = "配置文件共享服务设置",
                onClick = { navigator.push(FileShareSettingsScreen()) }
            ),
            SettingItem(
                title = "WebRTC 测试",
                subtitle = "数据通道文件收发测试",
                onClick = { navigator.push(WebRtcTestSettingsScreen()) }
            ),
            SettingItem(
                title = "快捷分享",
                subtitle = "配置快捷分享服务设置",
                onClick = { navigator.push(EasyFileShareSettingsScreen()) }
            ),
            SettingItem(
                title = "目录",
                subtitle = "查看系统与应用目录路径",
                onClick = { navigator.push(DirectoriesSettingsScreen()) }
            ),
            SettingItem(
                title = "开源库",
                subtitle = "查看第三方库与许可证",
                onClick = { navigator.push(AboutLibrariesSettingsScreen()) }
            ),
        ).toMutableList()

        if (permissions.isNotEmpty()) {
            settingsItems.add(
                SettingItem(
                    title = "权限",
                    subtitle = "查看与请求平台权限",
                    onClick = { navigator.push(PermissionSettingsScreen()) }
                )
            )
        }

        settingsItems.add(
            SettingItem(
                title = "设备信息",
                subtitle = "查看与编辑当前设备信息",
                onClick = { navigator.push(DeviceInfoScreen()) }
            )
        )

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("设置") },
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
                    .padding(padding)
            ) {
                items(
                    items = settingsItems,
                ) { item ->
                    ListItem(
                        headlineContent = { Text(item.title) },
                        supportingContent = { Text(item.subtitle) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = item.onClick)
                    )
                }
            }
        }
    }
}

private data class SettingItem(
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit
)
