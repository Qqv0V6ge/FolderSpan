package com.folderspan.ui.screen.main

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.PRO_AVAILABLE
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.ui.screen.file.filter.FileFilterScreen
import com.folderspan.ui.screen.file.share.FileShareManageScreen
import com.folderspan.utils.SettingsUtils
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ToolboxScreenTest {
    @Test
    fun toolboxOpensFileFiltersAndShares() = runComposeUiTest {
        SettingsUtils.init(createInMemorySettings())
        SettingsUtils.setWelcomeAgreementAccepted(true)
        val navigator = MutableAppNavigator(AppRoute.Home)
        setContent {
            CompositionLocalProvider(LocalAppNavigator provides navigator) {
                MaterialTheme { ToolboxScreen().Content() }
            }
        }

        onNodeWithText(AppStrings.ui_device_management).assertIsDisplayed()
        if (PRO_AVAILABLE) {
            onNodeWithText(AppStrings.ui_cross_network_management).performScrollTo().performClick()
            val roomRoute = assertIs<AppRoute.Payload>(navigator.currentRoute)
            assertTrue(AppRoutePayloadStore.resolve(roomRoute)?.requiresSoftwareConsent == true)
            navigator.pop()
        } else {
            onNodeWithText(AppStrings.ui_cross_network_management).assertDoesNotExist()
        }
        onNodeWithText(AppStrings.ui_filter_type).performScrollTo().performClick()
        val filterRoute = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertIs<FileFilterScreen>(AppRoutePayloadStore.resolve(filterRoute))

        navigator.pop()
        onNodeWithText(AppStrings.ui_share_management).performScrollTo().performClick()
        val shareRoute = assertIs<AppRoute.Payload>(navigator.currentRoute)
        assertIs<FileShareManageScreen>(AppRoutePayloadStore.resolve(shareRoute))
        navigator.pop()
    }
}
