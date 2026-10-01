package com.folderspan.ui.screen.main

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.ui.screen.file.filter.FileFilterScreen
import com.folderspan.ui.screen.file.share.FileShareManageScreen
import strings.AppStrings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import com.folderspan.plugin.*
import com.folderspan.pluginToolboxEntries
import com.folderspan.ui.screen.plugin.PluginPageScreen
import com.folderspan.ui.screen.plugin.openPluginPage
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ToolboxScreenTest {
    @Test
    fun pluginPagesDisappearWhenDisabledOrUnavailableAndNavigationDoesNotDuplicate() = runComposeUiTest {
        val navigator = MutableAppNavigator(AppRoute.Home)
        val manifest = PluginManifest(1, "org.example.ui", JsonPrimitive("UI"), "1.0.0", 1, "main.js",
            contributes = PluginContributions(toolboxPages = listOf(
                PluginPage("main", JsonPrimitive("Example page")),
                PluginPage("details", JsonPrimitive("Hidden details"), showInToolbox = false),
            )))
        var installed by mutableStateOf(listOf(InstalledPlugin(manifest)))
        var available by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalAppNavigator provides navigator) {
                MaterialTheme { ToolboxContent(pluginToolboxEntries(installed, available)) }
            }
        }
        onNodeWithText(AppStrings.plugin_title).performScrollTo().assertIsDisplayed()
        onNodeWithText("Hidden details").assertDoesNotExist()
        onNodeWithText("Example page").performScrollTo().performClick()
        assertIs<PluginPageScreen>(AppRoutePayloadStore.resolve(assertIs<AppRoute.Payload>(navigator.currentRoute)))
        val count = navigator.routes.size
        runOnIdle { navigator.openPluginPage(manifest.id, "main") }
        assertEquals(count, navigator.routes.size)
        runOnIdle { available = false }
        onNodeWithText("Example page").assertDoesNotExist()
        runOnIdle { available = true; installed = listOf(InstalledPlugin(manifest, enabled = false)) }
        onNodeWithText("Example page").assertDoesNotExist()
    }
    @Test
    fun toolboxOpensFileFiltersAndShares() = runComposeUiTest {
        val navigator = MutableAppNavigator(AppRoute.Home)
        setContent {
            CompositionLocalProvider(LocalAppNavigator provides navigator) {
                MaterialTheme { ToolboxContent() }
            }
        }

        onNodeWithText(AppStrings.ui_device_management).assertIsDisplayed()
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
