package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.plugin.*
import kotlinx.coroutines.awaitCancellation
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginFileViewPanelTest {
    private val file = FileSimpleInfo.nullFileSimpleInfo().copy(name = "a.txt", path = "/docs/a.txt")
    private fun plugin(name: String) = InstalledPlugin(PluginManifest(1, "org.example.$name", name, "1.0.0", 1, "main.js",
        permissions = setOf("files.read"), licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0",
        contributes = PluginContributions(
            targets = listOf(PluginTarget("sample", "file.preview", "Inspect", provider = "view")),
            providers = listOf(PluginProvider("view", "PreviewProvider", "1.0.0")))),
        directoryGrants = listOf(PluginDirectoryRule("local", "/docs/**")))

    @Test
    fun switchingProvidersCancelsPendingViewAndRevokingDropsVisibleContent() = runComposeUiTest {
        val plugins = listOf(plugin("first"), plugin("second")).associateBy { it.manifest.id }
        val choices = pluginFileViews(plugins.values, file)
        assertEquals(2, choices.size)
        var shown by mutableStateOf(choices)
        var cancelled = false
        var calls = 0
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Column {
                    PluginFileViewPanel(shown, plugins, "en") { selected ->
                        calls++
                        if (selected == choices.first()) try { awaitCancellation() } finally { cancelled = true }
                        PluginFileView.Preview("Preview", "current file")
                    }
                }
            }
        }
        runOnIdle { assertEquals(0, calls) }
        onNodeWithText("first · Inspect").performClick()
        waitForIdle()
        onNodeWithText("second · Inspect").performClick()
        waitForIdle()
        onNodeWithText("current file").assertExists()
        runOnIdle {
            assertTrue(cancelled)
            assertEquals(2, calls)
            shown = choices.take(1)
        }
        onNodeWithText("current file").assertDoesNotExist()
        onNodeWithText("first · Inspect").assertExists()
    }

    @Test
    fun timeoutKeepsPickerUsableAndRetryCanReturnAnEmptyResult() = runComposeUiTest {
        val sample = plugin("sample")
        val choices = pluginFileViews(listOf(sample), file)
        var calls = 0
        setContent { MaterialTheme { Column {
            PluginFileViewPanel(choices, mapOf(sample.manifest.id to sample), "en") {
                if (calls++ == 0) throw PluginApiException("timeout", "technical")
                PluginFileView.Details(emptyList())
            }
        } } }
        onNodeWithText("sample · Inspect").performClick()
        waitForIdle()
        onNodeWithText(AppStrings.plugin_file_view_timeout).assertExists()
        onNodeWithText("sample · Inspect").performClick()
        waitForIdle()
        onNodeWithText(AppStrings.plugin_file_no_fields).assertExists()
        onNodeWithText(AppStrings.plugin_file_view_timeout).assertDoesNotExist()
        onNodeWithText("org.example.sample").assertExists()
        onNodeWithText(AppStrings.ui_close).performClick()
        onNodeWithText("sample · Inspect").assertIsFocused()
        onNodeWithText("org.example.sample").assertDoesNotExist()
    }
}
