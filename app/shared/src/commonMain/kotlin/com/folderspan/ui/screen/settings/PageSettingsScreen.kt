package com.folderspan.ui.screen.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.folderspan.PRO_AVAILABLE
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.main.DrawerState
import org.koin.compose.koinInject
import strings.AppStrings

/**
 * 设置 -> 页面（二级页面）
 */
class PageSettingsScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val drawerState = koinInject<DrawerState>()
        val isShowDevice by drawerState.isShowDevice.collectAsState()
        val isShowNetwork by drawerState.isShowNetwork.collectAsState()
        val isShowSync by drawerState.isShowSync.collectAsState()
        val isFileGridView by drawerState.isFileGridView.collectAsState()

        SettingsScaffold(AppStrings.ui_page, navigator::pop) { modifier ->
            SettingsColumns(
                modifier = modifier,
                first = {
                    SettingsSection(AppStrings.ui_sidebar, Icons.AutoMirrored.Outlined.ViewSidebar) {
                        SettingsSwitch(
                            AppStrings.ui_lan_devices, AppStrings.ui_show_device_page_sidebar,
                            isShowDevice, drawerState::updateShowDevice,
                        )
                        if (PRO_AVAILABLE) AdditionalDevicePageSettings(drawerState)
                        SettingsSwitch(
                            AppStrings.ui_network, AppStrings.ui_show_web_pages_sidebar,
                            isShowNetwork, drawerState::updateShowNetwork,
                        )
                        SettingsSwitch(
                            AppStrings.ui_sync, AppStrings.ui_show_sync_page_sidebar,
                            isShowSync, drawerState::updateShowSync,
                        )
                    }
                },
                second = {
                    SettingsSection(AppStrings.ui_file, Icons.Outlined.GridView) {
                        SettingsSwitch(
                            AppStrings.ui_grid_display, AppStrings.ui_file_page_uses_grid_layout_display_files,
                            isFileGridView, drawerState::updateFileGridView,
                        )
                    }
                },
            )
        }
    }
}
