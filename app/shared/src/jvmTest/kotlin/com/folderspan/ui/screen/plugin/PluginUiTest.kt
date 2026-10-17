package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.plugin.PluginDevelopmentProject
import com.folderspan.plugin.PluginDevelopmentStatus
import com.folderspan.plugin.InstalledPlugin
import com.folderspan.plugin.PluginLogEntry
import com.folderspan.plugin.PluginManifest
import com.folderspan.ui.components.pagestate.*
import com.folderspan.utils.WindowSizeClass
import io.github.skeptick.libres.LibresSettings
import kotlinx.serialization.json.*
import strings.AppStrings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginUiTest {
    @Test
    fun developmentFormIsVisibleBeforePreparationAndProjectsRemainAccessible() {
        for ((width, height) in listOf(360 to 640, 640 to 360)) runComposeUiTest {
            var ready by mutableStateOf(false)
            var link by mutableStateOf("")
            var pairedLink: String? = null
            val project = PluginDevelopmentProject("paired-project", "http://127.0.0.1:39871")
            setContent { MaterialTheme { Box(Modifier.size(width.dp, height.dp)) {
                PluginDevelopmentContent(ready, listOf(project), emptyMap(), link, false, remember { SnackbarHostState() },
                    onBack = {}, onLink = { link = it }, onPair = { pairedLink = link },
                    onOpen = {}, onReload = {}, onRestart = {}, onReset = {}, onRevoke = {})
            } } }
            onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertCountEquals(0)
            onNodeWithText(AppStrings.plugin_dev_link).assertIsDisplayed().performTextInput("folderspan://plugin-development?code=example")
            onNodeWithText(AppStrings.plugin_dev_pair).assertIsNotEnabled()
            runOnIdle { ready = true }
            onNodeWithText(AppStrings.plugin_dev_pair).assertIsEnabled().performClick()
            runOnIdle { assertEquals(link, pairedLink) }
            onNode(hasScrollToIndexAction()).performScrollToNode(hasText(project.projectId))
            onNodeWithText(project.projectId).assertIsDisplayed()
        }
    }

    @Test
    fun developmentStorageFailureKeepsFormVisibleAndPreventsPairing() = runComposeUiTest {
        var pairCalls = 0
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 640.dp).testTag("development-page")) {
            PluginDevelopmentContent(true, emptyList(), emptyMap(), "folderspan://plugin-development", false,
                remember { SnackbarHostState() }, onBack = {}, onLink = {}, onPair = { pairCalls++ },
                onOpen = {}, onReload = {}, onRestart = {}, onReset = {}, onRevoke = {},
                unavailable = "Development storage unavailable")
        } } }
        onNode(hasText("Development storage unavailable") and hasAnyAncestor(hasTestTag("plugin-development-snackbar"))).assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_dev_link).assertIsDisplayed().assertIsNotEnabled()
        onNodeWithText(AppStrings.plugin_dev_pair).assertIsNotEnabled().performClick()
        assertEquals(0, pairCalls)
        val output = Path.of("build/reports/plugin-development")
        Files.createDirectories(output)
        Files.write(output.resolve("storage-unavailable.png"), encodeImage(onNodeWithTag("development-page").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
    }

    @Test
    fun developmentProjectFailuresUseSnackbar() = runComposeUiTest {
        val project = PluginDevelopmentProject("paired-project", "http://127.0.0.1:39871",
            status = PluginDevelopmentStatus(phase = "error", error = "Reload failed"))
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 640.dp)) {
            PluginDevelopmentContent(true, listOf(project), emptyMap(), "", false, remember { SnackbarHostState() },
                {}, {}, {}, {}, {}, {}, {}, {})
        } } }
        onNode(hasText("Reload failed") and hasAnyAncestor(hasTestTag("plugin-development-snackbar"))).assertIsDisplayed()
        onAllNodesWithText("Reload failed").assertCountEquals(1)
    }

    @Test
    fun developmentPairingFormRendersInLightAndDarkThemes() {
        val previousLanguage = LibresSettings.languageCode
        try {
            LibresSettings.languageCode = "zhHans"
            for (dark in listOf(false, true)) runComposeUiTest {
                setContent { MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Box(Modifier.size(360.dp, 640.dp).testTag("development-page")) {
                        PluginDevelopmentContent(true, emptyList(), emptyMap(), "", false, remember { SnackbarHostState() },
                            {}, {}, {}, {}, {}, {}, {}, {})
                    }
                } }
                onNodeWithText(AppStrings.plugin_dev_link).assertIsDisplayed()
                onNodeWithText(AppStrings.plugin_dev_pair).assertIsNotEnabled()
                val output = Path.of("build/reports/plugin-development")
                Files.createDirectories(output)
                Files.write(output.resolve("pairing-${if (dark) "dark" else "light"}.png"),
                    encodeImage(onNodeWithTag("development-page").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            }
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }

    @Test
    fun boundedNestedLazyListsAndOrderedScrollModifiersRender() = runComposeUiTest {
        val tree = validatePluginUiTree(Json.parseToJsonElement("""{
            "type":"Column","modifier":[{"op":"verticalScroll"},{"op":"height","value":300}],
            "children":[{"type":"LazyColumn","key":"outer","children":[{
                "type":"LazyColumn","key":"inner","modifier":[{"op":"height","value":100}],
                "children":[{"type":"Text","text":"Nested item"}]
            }]}]
        }"""), emptySet())
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 500.dp)) {
            PluginUiRenderer(tree, emptyMap(), {})
        } } }
        onNodeWithText("Nested item").assertIsDisplayed()
    }

    @Test
    fun customIconsKeepTheirColorsAndCorruptImagesUseTheFallback() = runComposeUiTest {
        val image = ImageBitmap(8, 8)
        Canvas(image).drawRect(0f, 0f, 8f, 8f, Paint().apply { color = Color.Red })
        val bytes = encodeImage(image, ImageFormat.Png).getOrThrow().bytes
        assertNotNull(decodePluginIcon(bytes))
        assertNull(decodePluginIcon(byteArrayOf(1, 2, 3)))
        assertNull(decodePluginIcon(null))
        var current by mutableStateOf(bytes)
        setContent { MaterialTheme {
            PluginIcon("assets/icon.png", current, Modifier.size(24.dp).testTag("custom-icon"), "Custom icon", Color.Blue)
        } }
        onNodeWithContentDescription("Custom icon").assertIsDisplayed()
        val pixels = onNodeWithTag("custom-icon").captureToImage().toPixelMap()
        assertEquals(Color.Red, pixels[pixels.width / 2, pixels.height / 2])
        Canvas(image).drawRect(0f, 0f, 8f, 8f, Paint().apply { color = Color.Green })
        runOnIdle { current = encodeImage(image, ImageFormat.Png).getOrThrow().bytes }
        val updated = onNodeWithTag("custom-icon").captureToImage().toPixelMap()
        assertEquals(Color.Green, updated[updated.width / 2, updated.height / 2])
        runOnIdle { current = byteArrayOf(1, 2, 3) }
        onNodeWithContentDescription("Custom icon").assertIsDisplayed()
    }

    @Test
    fun controlledInputPreservesSelectionUntilAnAcknowledgedValueArrives() = runComposeUiTest {
        fun tree(value: String, acknowledged: Long = 0) = validatePluginUiTree(buildJsonObject {
            put("type", "Column"); put("key", "root")
            putJsonArray("children") {
                add(buildJsonObject { put("type", "TextField"); put("key", "input"); put("value", value); put("onValueChange", "change"); putJsonObject("slots") { putJsonObject("label") { put("type", "Text"); put("key", "label"); put("text", "Name") } } })
                add(buildJsonObject { put("type", "Button"); put("key", "button"); put("onClick", "click"); putJsonObject("slots") { putJsonObject("content") { put("type", "Text"); put("key", "button-text"); put("text", "Click") } } })
            }
        }, emptySet()).copy(generation = 1, eventSequence = acknowledged)
        var current by mutableStateOf(tree(""))
        val view = PluginViewState()
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 600.dp)) { PluginUiRenderer(current, emptyMap(), events::add, viewState = view) } } }
        onNodeWithText("Click").performClick()
        assertEquals("click", events.last().handlerId)
        onNodeWithText("Name").performTextInput("Ada")
        val selection = view.inputs.getValue("input").value.selection
        runOnIdle { current = tree("Ad", 0) }
        onNodeWithText("Ada").assertIsDisplayed()
        runOnIdle { assertEquals(selection, view.inputs.getValue("input").value.selection); current = tree("Server", events.last().sequence) }
        onNodeWithText("Server").assertIsDisplayed()
        assertEquals(JsonPrimitive("Ada"), events.last().value)
    }

    @Test
    fun nativeControlsProvideDisabledSemanticsAndBooleanEvents() = runComposeUiTest {
        val tree = validatePluginUiTree(Json.parseToJsonElement("""{"type":"Column","key":"root","children":[
            {"type":"Switch","key":"switch","checked":false,"onCheckedChange":"switch","modifier":[{"op":"semantics","value":{"testTag":"switch"}}]},
            {"type":"Checkbox","key":"checkbox","checked":false,"onCheckedChange":"checkbox","modifier":[{"op":"semantics","value":{"testTag":"checkbox"}}]},
            {"type":"Checkbox","key":"disabled","checked":false,"enabled":false,"onCheckedChange":"disabled","modifier":[{"op":"semantics","value":{"testTag":"disabled"}}]}
        ]}"""), emptySet()).copy(generation = 1)
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 500.dp)) { PluginUiRenderer(tree, emptyMap(), events::add) } } }
        onNodeWithTag("switch").performClick()
        onNodeWithTag("checkbox").performClick()
        onNodeWithTag("disabled").assertIsNotEnabled().performClick()
        assertEquals(listOf("switch", "checkbox"), events.map { it.handlerId })
        assertTrue(events.all { it.value == JsonPrimitive(true) })
    }

    @Test
    fun nativeLazyListRetainsScrollAcrossRendersAndResetsAtHotRestart() = runComposeUiTest {
        val source = buildJsonObject { put("type", "LazyColumn"); put("key", "list"); putJsonArray("children") { repeat(100) { add(buildJsonObject { put("type", "Text"); put("key", "row-$it"); put("text", "Row $it") }) } } }
        fun tree(generation: Long, reset: Boolean = false) = validatePluginUiTree(source, emptySet()).copy(generation = generation, resetViewState = reset)
        var current by mutableStateOf(tree(1))
        val view = PluginViewState()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 500.dp)) { PluginUiRenderer(current, emptyMap(), {}, viewState = view) } } }
        onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        runOnIdle { assertEquals(30, view.lists.getValue("list").firstVisibleItemIndex); current = tree(2) }
        onNodeWithText("Row 30").assertIsDisplayed()
        runOnIdle { current = tree(3, true) }
        onNodeWithText("Row 0").assertIsDisplayed()
        runOnIdle { assertEquals(0, view.lists.getValue("list").firstVisibleItemIndex) }
    }

    @Test
    fun pageStatesExposeCrashRetryAndDisabledHint() = runComposeUiTest {
        var state: PageViewState by mutableStateOf(PageViewState.Loading)
        var retries = 0
        setContent { MaterialTheme { PluginPageContent("Plugin", state, null, emptyMap(), remember { SnackbarHostState() }, {}, { retries++ }, {}) } }
        onNodeWithTag(PageStateTestTags.Loading).assertIsDisplayed()
        runOnIdle { state = PageViewState.Error(PageErrorState(PageErrorType.General, "Execution timed out")) }
        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_reload).performClick()
        assertEquals(1, retries)
        runOnIdle { state = PageViewState.Empty(AppStrings.plugin_disabled) }
        onNodeWithText(AppStrings.plugin_disabled).assertIsDisplayed()
    }

    @Test
    fun managementUsesCompactNavigationAndTwoPanesAtAllWiderSizes() {
        WindowSizeClass.entries.forEach { assertEquals(it != WindowSizeClass.Compact, pluginUsesTwoPanes(it)) }
    }

    @Test
    fun managementShowsLogsWithIdenticalTimestampsAndFiltersTheirLevels() = runComposeUiTest {
        val plugin = InstalledPlugin(PluginManifest(1, "org.test.logs", "Logs", "1.0.0", 1, "main.js"))
        val logs = listOf(
            PluginLogEntry(42, "error", "First failure", sequence = 1),
            PluginLogEntry(42, "error", "Second failure", sequence = 2),
            PluginLogEntry(42, "info", "Recovered", sequence = 3),
        )
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 640.dp)) {
            PluginManageContent(listOf(plugin), plugin.manifest.id, logs, null, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
        } } }
        for (message in listOf("First failure", "Second failure", "Recovered")) {
            onNode(hasScrollToIndexAction()).performScrollToNode(hasText(message))
            onNodeWithText(message).assertIsDisplayed()
        }
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("error"))
        onNodeWithText("error").performClick()
        onNodeWithText("Recovered").assertDoesNotExist()
        for (message in listOf("First failure", "Second failure")) {
            onNode(hasScrollToIndexAction()).performScrollToNode(hasText(message))
            onNodeWithText(message).assertIsDisplayed()
        }
    }
    @Test
    fun managementStorageWarningsUseSnackbarWhileKeepingThePluginVisible() = runComposeUiTest {
        val plugin = InstalledPlugin(PluginManifest(1, "org.test.storage", "Storage", "1.0.0", 1, "main.js"))
        val reason = "Plugin storage unavailable"
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 640.dp)) {
            PluginManageContent(listOf(plugin), plugin.manifest.id, emptyList(), null, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {},
                storageFailures = mapOf(plugin.manifest.id to reason))
        } } }
        onNode(hasText(reason, substring = true) and hasAnyAncestor(hasTestTag("plugin-manage-snackbar"))).assertIsDisplayed()
        onNodeWithTag(PageStateTestTags.RefreshError).assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_install).assertIsEnabled()
    }

    @Test
    fun managementShowsStorageFailureAndDisablesInstallation() = runComposeUiTest {
        val reason = "插件密钥不可用：会话密钥库已锁定"
        setContent { MaterialTheme { Box(Modifier.size(640.dp, 360.dp)) {
            PluginManageContent(emptyList(), null, emptyList(), reason, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
        } } }
        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onAllNodesWithText(reason, substring = true).onFirst().assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_install).assertIsNotEnabled()
        System.getenv("FOLDERSPAN_STORAGE_SCREENSHOT")?.let { destination ->
            Files.write(Path.of(destination), encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        }
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithText(AppStrings.plugin_dev_title).assertIsDisplayed()
    }

    @Test
    fun normalV1ManagementHasNoMigrationNoticeAndAllowsInstallation() = runComposeUiTest {
        setContent { MaterialTheme { Box(Modifier.size(640.dp, 360.dp)) {
            PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
        } } }
        onNodeWithText(AppStrings.plugin_empty).assertIsDisplayed()
        listOf("旧插件", "归档", "迁移", "重新安装").forEach { text ->
            onAllNodesWithText(text, substring = true).assertCountEquals(0)
        }
        onNodeWithText(AppStrings.plugin_install).assertIsEnabled()
        System.getenv("FOLDERSPAN_STORAGE_SCREENSHOT")?.let { destination ->
            Files.write(Path.of(destination.removeSuffix(".png") + "-v1.png"),
                encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        }
    }

}
