package com.folderspan.ui.screen.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.AppBuildConfig
import com.folderspan.localization.ResolvedAppLanguage
import com.folderspan.permission.PlatformPermissionProvider
import com.folderspan.proManualDataSyncScreen
import com.folderspan.ui.components.layout.groupedListItemShape
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.state.settings.ThemeMode
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import com.folderspan.utils.currentAppVersion
import org.koin.compose.koinInject
import strings.AppStrings

class SettingsScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settings = koinInject<SettingsState>()
        val themeMode by settings.themeMode.collectAsState()
        val language by settings.resolvedAppLanguage.collectAsState()

        SettingsPage(
            themeMode = themeMode,
            language = language,
            dataSyncScreen = proManualDataSyncScreen(),
            showPermissions = remember { PlatformPermissionProvider.permissions().isNotEmpty() },
            showDeveloper = AppBuildConfig.BUILD_TYPE == "debug",
            onOpen = { navigator.push(it) },
            onBack = { navigator.pop() },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPage(
    themeMode: ThemeMode,
    language: ResolvedAppLanguage,
    dataSyncScreen: AppScreenRoute?,
    showPermissions: Boolean,
    showDeveloper: Boolean,
    onOpen: (AppScreenRoute) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
) {
    val personal = listOf(
        SettingItem(
            "appearance-language", null, AppStrings.settings_appearance_language_title,
            appearanceSummary(themeMode, language),
        ) { onOpen(AppearanceSettingsScreen()) },
        SettingItem(
            "page", Icons.AutoMirrored.Outlined.ViewSidebar, AppStrings.ui_page,
            AppStrings.ui_configure_sidebar_display_switch,
        ) { onOpen(PageSettingsScreen()) },
    )
    val device = buildList {
        add(SettingItem(
            "device-info", Icons.Outlined.Devices, AppStrings.ui_device_information,
            AppStrings.ui_view_edit_current_device_information,
        ) { onOpen(DeviceInfoScreen()) })
        add(SettingItem(
            "directories", Icons.Outlined.FolderOpen, AppStrings.ui_directory,
            AppStrings.ui_view_system_application_directory_paths,
        ) { onOpen(DirectoriesSettingsScreen()) })
        if (showPermissions) {
            add(SettingItem(
                "permissions", Icons.Outlined.Shield, AppStrings.ui_permissions,
                AppStrings.ui_view_request_platform_permissions,
            ) { onOpen(PermissionSettingsScreen()) })
        }
    }
    val sharing = buildList {
        add(SettingItem(
            "file-share", Icons.Outlined.Lan, AppStrings.ui_file_sharing,
            AppStrings.ui_configure_file_sharing_service_settings,
        ) { onOpen(FileShareSettingsScreen()) })
        add(SettingItem(
            "easy-file-share", Icons.Outlined.Link, AppStrings.ui_quick_sharing,
            AppStrings.ui_configure_quick_sharing_service_settings,
        ) { onOpen(EasyFileShareSettingsScreen()) })
        if (dataSyncScreen != null) {
            add(SettingItem(
                "data-sync", Icons.Outlined.Sync, AppStrings.ui_data_synchronization,
                AppStrings.ui_manually_select_bookmarks_devices_roles_settings_other_data_sync,
            ) { onOpen(dataSyncScreen) })
        }
    }
    val app = buildList {
        add(SettingItem(
            "about-software", Icons.Outlined.Info, AppStrings.settings_about_software_title,
            AppStrings.settings_about_software_subtitle.format(arg0 = currentAppVersion()),
        ) { onOpen(AboutSoftwareScreen()) })
        if (showDeveloper) {
            add(SettingItem(
                "developer", Icons.Outlined.Code, AppStrings.ui_developer_settings,
                AppStrings.ui_enter_debugging_testing_tools,
            ) { onOpen(DeveloperSettingsScreen()) })
        }
    }

    AppScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(AppStrings.settings_title, Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = AppStrings.ui_return)
                    }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val width = calculateWindowSizeClass(maxWidth, maxHeight)
            val compact = width == WindowSizeClass.Compact || width == WindowSizeClass.Medium
            val inset = if (compact) 16.dp else 24.dp
            FlowRow(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(start = inset, end = inset, bottom = 24.dp),
                maxItemsInEachRow = settingsColumnCount(width, separatingPaneGap),
                horizontalArrangement = Arrangement.spacedBy(maxOf(inset, separatingPaneGap)),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                val groupModifier = Modifier.weight(1f)
                SettingsGroup(AppStrings.settings_section_personalization, personal, groupModifier)
                SettingsGroup(AppStrings.ui_current_device, device, groupModifier)
                SettingsGroup(
                    if (dataSyncScreen == null) AppStrings.settings_section_sharing
                    else AppStrings.settings_section_sharing_sync,
                    sharing,
                    groupModifier,
                )
                SettingsGroup(AppStrings.settings_section_app, app, groupModifier)
            }
        }
    }
}

internal fun settingsColumnCount(width: WindowSizeClass, separatingPaneGap: Dp): Int = when {
    separatingPaneGap > 0.dp -> 2
    width == WindowSizeClass.Compact -> 1
    width == WindowSizeClass.ExtraLarge -> 4
    else -> 2
}

private fun appearanceSummary(mode: ThemeMode, language: ResolvedAppLanguage): String {
    val languageName = when (language) {
        ResolvedAppLanguage.English -> AppStrings.language_english_title
        ResolvedAppLanguage.SimplifiedChinese -> AppStrings.language_simplified_chinese_title
    }
    return AppStrings.settings_appearance_language_subtitle.format(arg0 = mode.title, arg1 = languageName)
}

private data class SettingItem(
    val id: String,
    val icon: ImageVector?,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

@Composable
private fun SettingsGroup(title: String, items: List<SettingItem>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.primary,
            modifier = Modifier.padding(start = 16.dp, bottom = 6.dp).semantics { heading() },
        )
        items.forEachIndexed { index, item ->
            key(item.id) {
                ListItem(
                    headlineContent = { Text(item.title, style = MaterialTheme.typography.titleMedium) },
                    supportingContent = { Text(item.subtitle) },
                    leadingContent = {
                        if (item.icon == null) {
                            Canvas(Modifier.size(32.dp)) {
                                drawArc(colors.primary, 180f, 180f, true)
                                drawArc(colors.tertiary, 0f, 90f, true)
                                drawArc(colors.secondaryContainer, 90f, 90f, true)
                            }
                        } else {
                            Icon(item.icon, contentDescription = null, modifier = Modifier.padding(4.dp))
                        }
                    },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                    colors = ListItemDefaults.colors(
                        containerColor = colors.surfaceContainerLowest,
                        leadingIconColor = colors.primary,
                    ),
                    modifier = Modifier.fillMaxWidth()
                        .clip(groupedListItemShape(index, items.size))
                        .clickable(role = Role.Button, onClick = item.onClick),
                )
            }
        }
    }
}
