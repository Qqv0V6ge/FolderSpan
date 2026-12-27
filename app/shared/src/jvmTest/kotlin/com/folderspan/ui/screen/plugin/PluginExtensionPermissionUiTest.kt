package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.plugin.PLUGIN_PERMISSIONS
import com.folderspan.plugin.PluginCommand
import com.folderspan.plugin.PluginContributions
import com.folderspan.plugin.PluginDependency
import com.folderspan.plugin.PluginLicensing
import com.folderspan.plugin.PluginManifest
import com.folderspan.plugin.PluginSubscription
import com.folderspan.plugin.PluginTarget
import com.folderspan.plugin.PluginTargetEdit
import com.folderspan.plugin.PluginProvider
import com.folderspan.plugin.PluginSelectionPreview
import com.folderspan.plugin.InstalledPlugin
import com.folderspan.PluginWindowTarget
import com.folderspan.ui.components.file.FileMenuAction
import com.folderspan.ui.screen.main.PluginSelectionToolbar
import io.github.skeptick.libres.LibresSettings
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginExtensionPermissionUiTest {
    @Test
    fun blockedPageCannotReopenAfterRevocationUpgradeOrHidingTheSource() {
        val source = PluginTarget("prefs", "settings.pages", "Plugin preferences", page = "options")
        val plugin = InstalledPlugin(PluginManifest(1, "org.example.retry", "Retry", "1.0.0", 1, "main.js",
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0",
            contributes = PluginContributions(
                toolboxPages = listOf(com.folderspan.plugin.PluginPage("options", "Options", showInToolbox = false)),
                targets = listOf(source),
            )))
        val page = PluginWindowTarget(plugin.manifest.id, "options")
        val retry = BlockedPage(page, plugin, source)
        assertTrue(retry.canRetry(plugin))
        assertFalse(retry.canRetry(plugin.copy(hiddenTargets = setOf(source.id))))
        assertFalse(retry.canRetry(plugin.copy(enabled = false)))
        assertFalse(retry.canRetry(plugin.copy(packageDigest = "changed")))
        assertFalse(retry.canRetry(plugin.copy(accessRevision = 1)))
        assertFalse(retry.canRetry(plugin.copy(installationId = "reinstalled")))
        assertFalse(retry.canRetry(null))
        assertFalse(BlockedPage(page, plugin, null).canRetry(plugin))
    }

    @Test
    fun fileWindowReusesOnlyTheSameTargetAndStaleDismissCannotCloseTheNextSession() {
        val window = PluginFileWindow()
        val page = PluginWindowTarget("org.example.viewer", "hidden")
        assertTrue(window.open(page))
        val first = requireNotNull(window.session.value)
        assertTrue(window.open(page))
        assertTrue(first === window.session.value)
        assertFalse(window.open(page.copy(projectId = "development")))
        window.close(first)
        assertTrue(window.open(page))
        window.close(first)
        assertEquals(page, window.session.value?.target)
        window.closeIf { it.pluginId == page.pluginId }
        assertEquals(null, window.session.value)
    }

    @Test
    fun applicationTargetControlsIdentifySourceAndRequireShortcutOptIn() = runComposeUiTest {
        val shortcut = PluginTarget("key", "shortcuts", "Inspect", command = "check", shortcut = "Ctrl+Shift+4")
        val settings = PluginTarget("prefs", "settings.pages", "Plugin preferences", page = "options")
        val plugin = InstalledPlugin(PluginManifest(1, "org.example.keys", "Bindings", "1.0.0", 1, "main.js",
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0",
            contributes = PluginContributions(targets = listOf(shortcut, settings))))
        val edits = mutableListOf<Pair<PluginTarget, PluginTargetEdit>>()
        setContent { MaterialTheme { Column {
            PluginExtensionPreferences(plugin, true, { _, _, _ -> }, { _, _ -> },
                onTargetEdit = { _, target, edit -> edits += target to edit })
        } } }
        onNodeWithText("Inspect · Ctrl+Shift+4").assertIsOff().performClick()
        onNodeWithText("Plugin preferences").assertIsOn().performClick()
        runOnIdle { assertEquals(listOf(shortcut to PluginTargetEdit.Show, settings to PluginTargetEdit.Hide), edits) }
    }

    @Test
    fun fileTargetVisibilityAndMoveButtonsAreBoundToTheDisplayedItems() = runComposeUiTest {
        val first = PluginTarget("one", "file.toolbar", "Inspect", command = "inspect")
        val second = first.copy(id = "two", title = "Archive")
        val plugin = InstalledPlugin(PluginManifest(1, "org.example.targets", "Targets", "1.0.0", 1, "main.js",
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0",
            contributes = PluginContributions(targets = listOf(first, second))))
        val edits = mutableListOf<Pair<PluginTarget, PluginTargetEdit>>()
        setContent {
            MaterialTheme {
                Column {
                    PluginExtensionPreferences(plugin, true, { _, _, _ -> }, { _, _ -> },
                        onTargetEdit = { _, target, edit -> edits += target to edit })
                }
            }
        }
        onNodeWithText("Inspect").assertIsOn().performClick()
        onNodeWithContentDescription(AppStrings.plugin_target_move_up.format(arg0 = "Inspect")).assertIsNotEnabled()
        onNodeWithContentDescription(AppStrings.plugin_target_move_up.format(arg0 = "Archive")).performClick()
        runOnIdle { assertEquals(listOf(first to PluginTargetEdit.Hide, second to PluginTargetEdit.MoveUp), edits) }
    }

    @Test
    fun reopeningAnExistingDesktopPageFocusesTheSameInstance() {
        val controller = DesktopPluginWindowController()
        val target = PluginWindowTarget("org.example.window", "main")
        assertTrue(controller.open(target))
        val first = controller.windows.value.single()
        assertTrue(controller.open(target))
        val focused = controller.windows.value.single()
        assertEquals(first.instanceId, focused.instanceId)
        assertEquals(first.focusRequests + 1, focused.focusRequests)
        controller.close(focused)
        assertTrue(controller.windows.value.isEmpty())
    }

    @Test
    fun toolbarShowsPluginNameAndDispatchesOnlyTheChosenAction() = runComposeUiTest {
        val clicked = mutableListOf<String>()
        val actions = listOf("first", "second").map { id ->
            FileMenuAction(id, id, id, "Inspect", {}, {}) { clicked += id }
        }
        setContent { MaterialTheme { PluginSelectionToolbar(actions) } }
        onNodeWithContentDescription(AppStrings.plugin_extensions).performClick()
        onNodeWithText("Inspect · first").assertExists()
        onNodeWithText("Inspect · second").performClick()
        runOnIdle { assertTrue(clicked == listOf("second")) }
    }

    @Test
    fun subscriptionAndProviderRowsPassOnlyTheSelectedBinding() = runComposeUiTest {
        val subscription = PluginSubscription("watch", "app.resumed", "report")
        val provider = PluginProvider("details", "MetadataProvider", "1.0.0")
        val plugin = InstalledPlugin(PluginManifest(1, "org.example.controls", "Controls", "1.0.0", 1, "main.js",
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0", permissions = setOf("events", "background"),
            contributes = PluginContributions(subscriptions = listOf(subscription), providers = listOf(provider))))
        val clicks = mutableListOf<String>()
        var busy by mutableStateOf(false)
        setContent {
            MaterialTheme {
                Column {
                    PluginExtensionPreferences(plugin, !busy,
                        { _, entry, enabled -> clicks += "${entry.id}/$enabled" },
                        { choice, enabled -> clicks += "${choice.provider.id}/$enabled" })
                }
            }
        }
        onNodeWithText("app.resumed", substring = true).assertIsOn().performClick()
        onNodeWithText("MetadataProvider", substring = true).assertIsOff().performClick()
        runOnIdle {
            assertTrue(clicks == listOf("watch/false", "details/true"))
            busy = true
        }
        onNodeWithText("MetadataProvider", substring = true).assertIsNotEnabled()
    }

    @Test
    fun oneDecisionShowsEveryInputAndFullDestination() = runComposeUiTest {
        val plugin = InstalledPlugin(PluginManifest(1, "org.example.convert", "Convert", "1.0.0", 1, "main.js",
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0"))
        val target = PluginTarget("convert", "file.contextMenu", "Compress", command = "compress",
            selection = "create", outputExtension = "webp")
        val files = (1..3).map { PluginSelectionPreview("/photos/$it.jpg", "/photos/$it.result.webp") }
        val decisions = mutableListOf<Boolean>()
        setContent {
            MaterialTheme { PluginSelectionDialog(plugin, target, files, "en", decisions::add) }
        }
        files.forEach {
            onNodeWithText(it.input).assertExists()
            onNodeWithText(requireNotNull(it.output)).assertExists()
        }
        onNodeWithText(AppStrings.plugin_selection_no_overwrite).assertExists()
        onNodeWithText(AppStrings.plugin_selection_once).performClick()
        runOnIdle { assertTrue(decisions == listOf(true)) }
    }

    @Test
    fun denyingNetworkKeepsLocalReadChecked() = runComposeUiTest {
        setContent {
            MaterialTheme {
                var selected by remember { mutableStateOf(setOf("files.read", "network")) }
                Column {
                    for (permission in listOf("files.read", "network")) {
                        PluginPermissionRowContent(permission, permission in selected, true, {
                            selected = if (it) selected + permission else selected - permission
                        })
                    }
                }
            }
        }
        onNodeWithText(pluginPermissionLabel("network")).assertIsOn().performClick().assertIsOff()
        onNodeWithText(pluginPermissionLabel("files.read")).assertIsOn()
    }

    @Test
    fun everyDeclaredPermissionHasTranslatedConsentAndFilterLabels() {
        val previous = LibresSettings.languageCode
        try {
            for (permission in PLUGIN_PERMISSIONS) {
                LibresSettings.languageCode = "en"
                val labels = listOf(pluginPermissionLabel(permission), pluginFilterPermissionChipLabel(permission))
                LibresSettings.languageCode = "zhHans"
                val translated = listOf(pluginPermissionLabel(permission), pluginFilterPermissionChipLabel(permission))
                for ((english, chinese) in labels.zip(translated)) {
                    assertTrue(english.isNotBlank() && chinese.isNotBlank())
                    assertNotEquals(permission, english)
                    assertNotEquals(permission, chinese)
                    assertNotEquals(english, chinese)
                }
            }
        } finally {
            LibresSettings.languageCode = previous
        }
    }

    @Test
    fun temporarySelectionAndRecipientDetailsDoNotImplyDirectoryAccess() = runComposeUiTest {
        val manifest = PluginManifest(
            1, "org.example.events", "Actions", "1.0.0", 1, "main.js",
            permissions = setOf("files.selection", "files.watch", "background", "events", "services.call"),
            licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0",
            contributes = PluginContributions(
                commands = listOf(PluginCommand("review", "Review", listOf("workflow"), background = true)),
                subscriptions = listOf(PluginSubscription("watch", "file.created", "review")),
                dependencies = listOf(PluginDependency("ocr", "org.example.extract", "extract", "^1.0.0")),
            ),
        )
        assertFalse(manifest.requestsDirectoryAccess)
        assertTrue(manifest.copy(permissions = setOf("files.read")).requestsDirectoryAccess)
        setContent {
            MaterialTheme {
                Column {
                    PluginScopeDetails(manifest, onEditDirectories = {})
                    PluginExtensionDisclosure(manifest)
                }
            }
        }
        onNodeWithText(AppStrings.plugin_scope_selection).assertExists()
        onNodeWithText(AppStrings.plugin_scope_background).assertExists()
        onNodeWithText("org.example.extract", substring = true).assertExists()
        onNodeWithText("file.created", substring = true).assertExists()
        onNodeWithText(AppStrings.plugin_edit_directory_grants).assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_endpoints).assertDoesNotExist()
    }
}
