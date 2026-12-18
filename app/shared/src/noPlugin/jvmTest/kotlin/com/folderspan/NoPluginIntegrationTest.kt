package com.folderspan

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.main.Local
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.ui.screen.file.filter.FileFilterScreen
import com.folderspan.ui.screen.main.ToolboxContent
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NoPluginIntegrationTest {
    @Test
    fun localToolsWorkWithoutPluginBindingsOrEntries() = runComposeUiTest {
        val navigator = MutableAppNavigator(AppRoute.Home)
        assertTrue(pluginModules().isEmpty())
        setContent {
            CompositionLocalProvider(LocalAppNavigator provides navigator) {
                MaterialTheme {
                    val scope = rememberCoroutineScope()
                    PluginContentHosts()
                    PluginRuntimeEffect()
                    PluginFileFeedbackEffect(SnackbarHostState())
                    assertTrue(pluginFileMenuActionsProvider(scope) { error(it) }(emptyList(), Local(), "/").isEmpty())
                    assertTrue(handlePluginNotificationClick(mapOf("pluginId" to "old.plugin"), scope) {
                        error("关闭插件时不应获取插件依赖")
                    })
                    ToolboxContent(pluginToolboxEntries())
                }
            }
        }
        onNodeWithText(AppStrings.plugin_title).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_device_management).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_filter_type).performScrollTo().performClick()
        assertIs<FileFilterScreen>(AppRoutePayloadStore.resolve(assertIs<AppRoute.Payload>(navigator.currentRoute)))
    }
}
