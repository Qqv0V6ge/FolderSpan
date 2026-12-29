package com.folderspan.ui.screen.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.device.DeviceRole
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.di.commonScreenModule
import com.folderspan.service.createDatabase
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.BackStackAppNavigator
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.toAppRoute
import com.folderspan.ui.state.device.DeviceRoleState
import com.folderspan.ui.state.settings.ThemeMode
import com.folderspan.ui.theme.FolderSpanTheme
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.Settings
import io.github.skeptick.libres.LibresSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import strings.AppStrings
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class SettingsSubpageTest : ChineseLocalizationTest() {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val preferences = createInMemorySettings(
        SettingsUtils.KEY_APPEARANCE_THEME_MODE to ThemeMode.Light.name,
        SettingsUtils.KEY_APPEARANCE_DYNAMIC_COLOR to false,
        SettingsUtils.KEY_EASY_FILE_SHARE_ALLOW_UPLOAD to false,
        SettingsUtils.KEY_REMOTE_OPEN_DOWNLOAD_DIR to "/storage/emulated/0/Download",
    )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        FolderSpanDatabase.Schema.create(driver)
        DatabaseReady.markReady()
        SettingsUtils.init(preferences)
        startKoin {
            modules(commonScreenModule, module {
                single<SqlDriver> { driver }
                single { createDatabase(driver) }
                single<Settings> { preferences }
                single {
                    DeviceRoleState(get(), driver).apply {
                        roles.add(DeviceRole(1L, AppStrings.ui_tourists, null, 0L))
                    }
                }
            })
        }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
        driver.close()
        Dispatchers.resetMain()
    }

    private fun checkPage(
        screen: AppScreenRoute,
        width: Int,
        height: Int,
        english: Boolean = false,
        scale: Float = 1f,
        check: SkikoComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat()), density = Density(1f, scale)) {
        LibresSettings.languageCode = if (english) "en" else "zhHans"
        val navigator = BackStackAppNavigator(mutableListOf(AppRoute.Home, screen.toAppRoute()))
        setContent {
            FolderSpanTheme(darkTheme = english, dynamicColor = false) {
                CompositionLocalProvider(LocalAppNavigator provides navigator) { screen.Content() }
            }
        }
        snapshot("${screen::class.simpleName}-$width")
        check()
        onNodeWithContentDescription(AppStrings.ui_return).performClick()
        runOnIdle { assertEquals(AppRoute.Home, navigator.currentRoute) }
    }

    private fun SkikoComposeUiTest.snapshot(name: String) {
        val root = System.getenv("FOLDERSPAN_TEST_SCREENSHOTS") ?: return
        val file = File(root, "$name.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test
    fun appearanceAndLanguageReflowTogether() {
        for ((width, height) in listOf(360 to 800, 640 to 360, 720 to 900, 1024 to 456, 1366 to 900, 1600 to 900, 2560 to 1080)) {
            checkPage(AppearanceSettingsScreen(), width, height, english = width == 1366) {
                onNodeWithText(AppStrings.ui_light_mode).assertIsDisplayed()
                onNodeWithText(AppStrings.ui_always_use_light_theme).assertExists()
                val appearance = onNodeWithText(AppStrings.settings_appearance_title).getUnclippedBoundsInRoot()
                val language = onNodeWithText(AppStrings.settings_language_title).getUnclippedBoundsInRoot()
                if (width >= 1024) assertTrue(appearance.right < language.left)
                else assertTrue(appearance.bottom < language.top)
                onNodeWithTag("language-option-English").performScrollTo().assertIsDisplayed()
                onNodeWithText(AppStrings.ui_custom_color).performScrollTo().performClick().assertIsOn()
                onNodeWithText(AppStrings.ui_adjust).performScrollTo().assertIsDisplayed()
                snapshot("palette-$width")
                onNodeWithText(AppStrings.ui_custom_color).performScrollTo().performClick().assertIsOff()
            }
        }
    }

    @Test
    fun fileViewSwitchPersistsAndQuickShareKeepsAccessModesExclusive() {
        checkPage(PageSettingsScreen(), 1024, 440) {
            onNodeWithText(AppStrings.ui_grid_display).assertIsOff().performClick().assertIsOn()
            assertTrue(preferences.getBoolean(SettingsUtils.KEY_FILE_VIEW_GRID, false))
            snapshot("grid-enabled")
        }
        checkPage(EasyFileShareSettingsScreen(), 1024, 780) {
            onNodeWithText(AppStrings.ui_automatically_allowed_default).assertIsOn()
            onNodeWithText(AppStrings.ui_default_password_access).performScrollTo().performClick().assertIsOn()
            onNodeWithText(AppStrings.ui_automatically_allowed_default).assertIsOff()
            onNodeWithText(AppStrings.ui_automatically_allowed_default).performClick().assertIsOn()
            onNodeWithText(AppStrings.ui_default_password_access).assertIsOff()
        }
        checkPage(EasyFileShareSettingsScreen(), 360, 720, english = true, scale = 1.3f) {
            onNodeWithText(AppStrings.ui_device_allows_hidden_files_default).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun fileSharingPolicyAndDestinationRemainReachable() {
        for ((width, height) in listOf(360 to 800, 1024 to 594)) {
            checkPage(FileShareSettingsScreen(), width, height) {
                onNodeWithText(AppStrings.ui_select_role).performScrollTo().assertIsDisplayed()
                onNodeWithText(AppStrings.ui_download_catalog).performScrollTo().assertIsDisplayed()
                snapshot("remote-$width")
                val accessKey = onNodeWithText(AppStrings.ui_enable_access_key_verification)
                accessKey.performScrollTo().assertIsOff().performClick()
                onNodeWithText(AppStrings.ui_set_file_sharing_access_key).assertIsDisplayed()
                onNodeWithText(AppStrings.ui_cancel).performClick()
                accessKey.assertIsOff()
            }
        }
    }

    @Test
    fun toolsExposeTheirDestinations() {
        checkPage(DeveloperSettingsScreen(), 1024, 440) {
            onNodeWithText(AppStrings.developer_cleanup_application_data_title).assertHasClickAction()
        }
        checkPage(TransferTestScreen(), 1024, 760) {
            onNodeWithText(AppStrings.ui_delete_device_files).performScrollTo().performClick()
            onNodeWithText(AppStrings.ui_cancel).performClick()
            onNodeWithText(AppStrings.ui_confirm).assertDoesNotExist()
        }
    }
}
