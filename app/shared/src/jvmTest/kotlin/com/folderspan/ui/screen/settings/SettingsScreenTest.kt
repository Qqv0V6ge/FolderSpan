package com.folderspan.ui.screen.settings

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import com.folderspan.localization.ResolvedAppLanguage
import com.folderspan.proManualDataSyncScreen
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.state.settings.ThemeMode
import com.folderspan.ui.theme.FolderSpanTheme
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.currentAppVersion
import io.github.skeptick.libres.LibresSettings
import strings.AppStrings
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettingsScreenTest : ChineseLocalizationTest() {
    @Test
    fun settingsStayReachableAcrossWindowSizesAndBuilds() {
        SettingsUtils.init(createInMemorySettings())
        checkPage(360, 800)
        checkPage(640, 360, showPermissions = true)
        checkPage(720, 900)
        checkPage(1024, 768)
        checkPage(1366, 900, english = true, showDeveloper = true)
        checkPage(1600, 900, showPermissions = true, showDeveloper = true)
        checkPage(2560, 1080)
        checkPage(320, 720, english = true, fontScale = 1.4f, dataSyncScreen = null)
    }

    private fun checkPage(
        width: Int,
        height: Int,
        english: Boolean = false,
        fontScale: Float = 1f,
        showPermissions: Boolean = false,
        showDeveloper: Boolean = false,
        dataSyncScreen: AppScreenRoute? = proManualDataSyncScreen(),
    ) = runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f, fontScale)) {
        val language = if (english) ResolvedAppLanguage.English else ResolvedAppLanguage.SimplifiedChinese
        LibresSettings.languageCode = language.libresLanguageCode
        var opened: AppScreenRoute? = null
        var returned = false
        setContent {
            FolderSpanTheme(darkTheme = english, dynamicColor = false) {
                SettingsPage(
                    themeMode = if (english) ThemeMode.Dark else ThemeMode.Light,
                    language = language,
                    dataSyncScreen = dataSyncScreen,
                    showPermissions = showPermissions,
                    showDeveloper = showDeveloper,
                    onOpen = { opened = it },
                    onBack = { returned = true },
                )
            }
        }
        fun bounds(title: String) = onNodeWithText(title).getUnclippedBoundsInRoot()
        val appearance = bounds(AppStrings.settings_appearance_language_title)
        val device = bounds(AppStrings.ui_device_information)
        val sharing = bounds(AppStrings.ui_file_sharing)
        if (width < 600) {
            assertTrue(appearance.bottom <= device.top && device.bottom <= sharing.top)
        } else {
            assertTrue(appearance.right <= device.left)
            if (width < 1600) {
                assertTrue(appearance.bottom <= sharing.top)
            } else {
                assertTrue(device.right <= sharing.left)
                assertTrue(sharing.right <= bounds(AppStrings.settings_about_software_title).left)
            }
        }
        val theme = if (english) AppStrings.ui_dark_mode else AppStrings.ui_light_mode
        val languageName = if (english) AppStrings.language_english_title else AppStrings.language_simplified_chinese_title
        onNodeWithText(AppStrings.settings_appearance_language_subtitle.format(theme, languageName)).assertIsDisplayed()
        onNodeWithText(AppStrings.settings_about_software_subtitle.format(currentAppVersion())).assertExists()
        val section = if (dataSyncScreen == null) AppStrings.settings_section_sharing else AppStrings.settings_section_sharing_sync
        onNodeWithText(section).assertExists()
        System.getenv("FOLDERSPAN_TEST_SCREENSHOTS")?.let { dir ->
            val file = File(dir, "settings-${width}x$height.png")
            file.parentFile.mkdirs()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
        }

        fun open(title: String): AppScreenRoute? {
            opened = null
            onNodeWithText(title).performScrollTo().assertIsDisplayed().performClick()
            return opened
        }
        assertIs<AppearanceSettingsScreen>(open(AppStrings.settings_appearance_language_title))
        assertIs<PageSettingsScreen>(open(AppStrings.ui_page))
        assertIs<DeviceInfoScreen>(open(AppStrings.ui_device_information))
        assertIs<DirectoriesSettingsScreen>(open(AppStrings.ui_directory))
        if (showPermissions) assertIs<PermissionSettingsScreen>(open(AppStrings.ui_permissions))
        else onNodeWithText(AppStrings.ui_permissions).assertDoesNotExist()
        assertIs<FileShareSettingsScreen>(open(AppStrings.ui_file_sharing))
        assertIs<EasyFileShareSettingsScreen>(open(AppStrings.ui_quick_sharing))
        if (dataSyncScreen != null) assertSame(dataSyncScreen, open(AppStrings.ui_data_synchronization))
        else onNodeWithText(AppStrings.ui_data_synchronization).assertDoesNotExist()
        onNodeWithText(if (english) "Laboratory" else "实验室").assertDoesNotExist()
        assertIs<AboutSoftwareScreen>(open(AppStrings.settings_about_software_title))
        if (showDeveloper) assertIs<DeveloperSettingsScreen>(open(AppStrings.ui_developer_settings))
        else onNodeWithText(AppStrings.ui_developer_settings).assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.ui_return).assertIsDisplayed().performClick()
        assertTrue(returned)
    }
}
