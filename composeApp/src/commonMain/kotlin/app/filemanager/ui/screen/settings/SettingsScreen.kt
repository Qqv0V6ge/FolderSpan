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
import app.filemanager.pro.presentation.navigation.ProRoutes
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.onboarding.OnboardingScreen
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow

/**
 * 设置页面
 */
class SettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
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
                title = "安全",
                subtitle = "配置本地敏感数据加密参数",
                onClick = { navigator.push(SecuritySettingsScreen()) }
            ),
            SettingItem(
                title = "数据同步",
                subtitle = "手动选择书签、设备、角色、设置等数据进行同步",
                onClick = { navigator.push(ProRoutes.manualDataSyncScreen()) }
            ),
            SettingItem(
                title = "文件共享",
                subtitle = "配置文件共享服务设置",
                onClick = { navigator.push(FileShareSettingsScreen()) }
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
                title = "引导页",
                subtitle = "重新查看快捷分享、设备分享、跨设备文件操作与第三方网盘介绍",
                onClick = { navigator.push(OnboardingScreen(forceView = true)) }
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
        settingsItems.add(
            SettingItem(
                title = "开发者设置",
                subtitle = "进入调试与测试工具",
                onClick = { navigator.push(DeveloperSettingsScreen()) }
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
                    key = { item -> item.title }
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
