package com.folderspan.ui.screen.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import strings.AppStrings

/**
 * 设置 -> 开发者设置（二级页面）
 */
class DeveloperSettingsScreen : AppScreenRoute {
    override val requiresSoftwareConsent: Boolean get() = true

    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow

        SettingsScaffold(AppStrings.ui_developer_settings, navigator::pop) { modifier ->
            GridList(
                modifier = modifier,
                adaptiveMinCellSize = 380.dp,
                horizontalSpacing = 16.dp,
                verticalSpacing = 8.dp,
            ) {
                item {
                    SettingsDestination(
                        AppStrings.ui_transmission_test,
                        AppStrings.ui_test_copy_download_delete_tasks_between_multiple_files_multiple,
                        Icons.Outlined.SwapHoriz,
                    ) { navigator.push(TransferTestScreen()) }
                }
                item {
                    SettingsDestination(
                        AppStrings.developer_cleanup_application_data_title,
                        AppStrings.developer_cleanup_application_data_description,
                        Icons.Outlined.DeleteSweep,
                        destructive = true,
                    ) { navigator.push(ApplicationDataCleanupScreen()) }
                }
            }
        }
    }
}
