package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.plugin.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginBrowserCopiesTest {
    private val command = PluginCommand("open", "Preview", listOf("menu"), input = "object", page = "preview")
    private val target = PluginTarget("show", "file.openWith", "Open Markdown", command = command.id)

    private fun installed(entry: PluginTarget = target, binding: PluginCommand = command): InstalledPlugin =
        InstalledPlugin(PluginManifest(
            1, "org.example.documents", "Documents", "1.0.0", 1, "main.js",
            permissions = setOf("files.read"), licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0",
            contributes = PluginContributions(
                commands = listOf(binding), targets = listOf(entry),
                toolboxPages = listOf(PluginPage("preview", "Preview", showInToolbox = false)),
                providers = listOf(PluginProvider("photo", "MetadataProvider", "1.0.0"),
                    PluginProvider("view", "PreviewProvider", "1.0.0")),
            ),
        ))

    @Test
    fun onlyGrantedVisibleLocalActionsAndMatchingViewProvidersOfferCopies() {
        val plugin = installed()
        assertTrue(plugin.canOpenBrowserCopies())
        assertFalse(plugin.copy(enabled = false).canOpenBrowserCopies())
        assertFalse(plugin.copy(grants = emptySet()).canOpenBrowserCopies())
        assertFalse(plugin.copy(hiddenTargets = setOf(target.id)).canOpenBrowserCopies())
        assertFalse(plugin.copy(developmentBuild = PluginDevelopmentBuild("test", 1)).canOpenBrowserCopies())
        assertFalse(plugin.copy(manifest = plugin.manifest.copy(files = PluginFileScope(setOf("device")))).canOpenBrowserCopies())
        assertFalse(installed(target.copy(`when` = PluginActionCondition(endpoints = setOf("device")))).canOpenBrowserCopies())
        assertFalse(installed(target.copy(`when` = PluginActionCondition(targets = setOf("directory")))).canOpenBrowserCopies())
        assertTrue(installed(target.copy(point = "file.contextMenu")).canOpenBrowserCopies())
        assertTrue(installed(PluginTarget("meta", "file.details", "Size", provider = "photo")).canOpenBrowserCopies())
        assertTrue(installed(PluginTarget("inspect", "file.preview", "Preview", provider = "view")).canOpenBrowserCopies())
        assertFalse(installed(PluginTarget("meta", "file.details", "Size", provider = "view")).canOpenBrowserCopies())
    }

    @Test
    fun hiddenToolbarPageLessAndIsolatedEntrypointsCannotInheritCopyAccess() {
        for (binding in listOf(command.copy(page = null), command.copy(external = true), command.copy(background = true),
            command.copy(triggers = listOf("workflow")), command.copy(input = "null"))) {
            assertFalse(installed(binding = binding).canOpenBrowserCopies())
        }
        assertFalse(installed(target.copy(point = "file.toolbar")).canOpenBrowserCopies())
        assertFalse(installed(target.copy(point = "file.contextMenu", selection = "read")).canOpenBrowserCopies())
        assertFalse(installed(target.copy(point = "file.contextMenu", selection = "create")).canOpenBrowserCopies())
    }

    @Test
    fun detailUsesCurrentInstallationAndHidesPickerAfterRevocation() = runComposeUiTest {
        var current by mutableStateOf(installed())
        var requested: InstalledPlugin? = null
        setContent {
            MaterialTheme {
                Box(Modifier.size(360.dp, 640.dp)) {
                    PluginManageContent(
                        listOf(current), current.manifest.id, emptyList(), null, false, remember { SnackbarHostState() },
                        {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {}, onBrowserCopies = { requested = it },
                    )
                }
            }
        }
        onNodeWithTag("plugin-browser-copies").performClick()
        runOnIdle {
            assertSame(current, requested)
            current = current.copy(accessRevision = current.accessRevision + 1, grants = emptySet())
        }
        onNodeWithTag("plugin-browser-copies").assertDoesNotExist()
    }

    @Test
    fun checkedCopiesOnlyControlCommandInputAndResetForEachBatch() = runComposeUiTest {
        fun file(name: String) = FileSimpleInfo.nullFileSimpleInfo().copy(name = name, path = "/batch/$name")
        val originals = listOf(file("a.txt"), file("b.txt"), file("draft-b.txt"))
        var batch by mutableStateOf(originals)
        setContent {
            MaterialTheme {
                Column {
                    BrowserCopySelection(batch) { selected ->
                        Text("input:" + selected.joinToString(",") { it.name })
                    }
                }
            }
        }
        onNodeWithText("input:a.txt,b.txt,draft-b.txt").assertExists()
        onNodeWithText("draft-b.txt").performClick()
        onNodeWithText("input:a.txt,b.txt").assertExists()
        onNodeWithText("a.txt").performClick()
        onNodeWithText("input:b.txt").assertExists()
        onNodeWithText("b.txt").performClick()
        onNodeWithText("input:").assertExists()
        runOnIdle {
            assertEquals(3, batch.size)
            batch = listOf(file("other.md"))
        }
        onNodeWithText("input:other.md").assertExists()
        onNodeWithText("draft-b.txt").assertDoesNotExist()
    }
}
