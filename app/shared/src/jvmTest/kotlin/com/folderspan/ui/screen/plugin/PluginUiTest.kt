package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.localization.AppLanguageController
import com.folderspan.localization.AppLanguageMode
import com.folderspan.localization.AppLanguagePlatform
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.plugin.PluginDevelopmentProject
import com.folderspan.plugin.PluginDevelopmentStatus
import com.folderspan.plugin.InstalledPlugin
import com.folderspan.plugin.PluginContributions
import com.folderspan.plugin.PluginDirectoryRule
import com.folderspan.plugin.PluginFileAction
import com.folderspan.plugin.PluginFileScope
import com.folderspan.plugin.PluginLogEntry
import com.folderspan.plugin.PluginManifest
import com.folderspan.plugin.PluginLicensing
import com.folderspan.plugin.PluginPage
import com.folderspan.plugin.PluginStorageUsage
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.theme.FolderSpanTheme
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.utils.SettingsUtils.KEY_APPEARANCE_LANGUAGE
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
            var reloadedProjectId: String? = null
            val project = PluginDevelopmentProject("paired-project", "http://127.0.0.1:39871")
            setContent { MaterialTheme { Box(Modifier.size(width.dp, height.dp)) {
                PluginDevelopmentContent(ready, listOf(project), emptyMap(), link, false, remember { SnackbarHostState() },
                    onBack = {}, onLink = { link = it }, onPair = { pairedLink = link },
                    onOpen = {}, onReload = { reloadedProjectId = it }, onRestart = {}, onReset = {}, onRevoke = {})
            } } }
            onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertCountEquals(0)
            onNodeWithText(AppStrings.plugin_dev_link).assertIsDisplayed().performTextInput("folderspan://plugin-development?code=example")
            onNodeWithText(AppStrings.plugin_dev_pair).assertIsNotEnabled()
            runOnIdle { ready = true }
            onNodeWithText(AppStrings.plugin_dev_pair).assertIsEnabled().performClick()
            runOnIdle { assertEquals(link, pairedLink) }
            val inspector = hasTestTag("plugin-dev-inspector-list")
            val heading = hasText(project.projectId) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
            onNode(inspector).performScrollToNode(heading)
            onNode(heading and hasAnyAncestor(inspector)).assertIsDisplayed()
            val reload = hasText(AppStrings.plugin_reload) and hasClickAction()
            onNode(inspector).performScrollToNode(reload)
            onNode(reload and hasAnyAncestor(inspector)).assertIsDisplayed().assertIsEnabled().performClick()
            runOnIdle { assertEquals(project.projectId, reloadedProjectId) }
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
    fun pageTextTracksThemeWhileButtonAndExplicitColorsKeepTheirRoles() = runComposeUiTest {
        val tree = validatePluginUiTree(Json.parseToJsonElement("""{
            "type":"Column","spacing":16,"modifier":[{"op":"fillMaxSize","fraction":1},{"op":"padding","value":24}],
            "children":[
                {"type":"Text","text":"新页面","typography":"headlineSmall"},
                {"type":"Text","text":"等待确认"},
                {"type":"Text","text":"指定颜色","color":"#ff0000"},
                {"type":"Button","onClick":"open","slots":{"content":{"type":"Text","text":"打开对话框"}}}
            ]
        }"""), emptySet())
        var dark by mutableStateOf(false)
        setContent {
            val colors = if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                Box(Modifier.size(390.dp, 844.dp).background(colors.surface).testTag("plugin-page")) {
                    PluginUiRenderer(tree, emptyMap(), {})
                }
            }
        }
        fun assertTextColor(text: String, expected: Color) {
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertEquals(expected, layouts.single().layoutInput.style.color, text)
        }
        for (isDark in listOf(false, true, false)) {
            runOnIdle { dark = isDark }
            val colors = if (isDark) darkColorScheme() else lightColorScheme()
            assertTextColor("新页面", colors.onSurface)
            assertTextColor("等待确认", colors.onSurface)
            assertTextColor("指定颜色", Color.Red)
            assertTextColor("打开对话框", colors.onPrimary)
            val output = Path.of("build/reports/plugin-page-theme").also(Files::createDirectories)
            Files.write(output.resolve("${if (isDark) "dark" else "light"}.png"),
                encodeImage(onNodeWithTag("plugin-page").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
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
    fun reusedRenderContextReadsCurrentFrameCallbacksAndValidatedStateKeys() {
        val first = validatePluginUiTree(Json.parseToJsonElement("""{"type":"TextField","key":"input","value":"before","onValueChange":"change"}"""), emptySet()).copy(generation = 1)
        val frame = mutableStateOf(first, referentialEqualityPolicy())
        val images = mutableStateOf<Map<String, ByteArray>>(emptyMap())
        val oldEvents = mutableListOf<PluginNodeEvent>()
        val newEvents = mutableListOf<PluginNodeEvent>()
        val event = mutableStateOf<(PluginNodeEvent) -> Unit>(value = { emitted -> oldEvents.add(emitted) })
        val viewState = PluginViewState()
        val context = PluginRenderContext(frame, images, event, viewState, PluginOverlayHost(), mutableStateOf(null))
        context.emit(first, "onValueChange", JsonPrimitive("before"))
        frame.value = first.copy(generation = 2)
        event.value = { emitted -> newEvents.add(emitted) }
        context.emit(first, "onValueChange", JsonPrimitive("after"))
        assertEquals(1L, oldEvents.single().generation)
        assertEquals(2L, newEvents.single().generation)
        assertEquals(2L, newEvents.single().sequence)
        viewState.inputs["input"] = PluginInputState("kept")
        viewState.inputs["removed"] = PluginInputState("removed")
        viewState.retain(frame.value)
        assertEquals(setOf("input"), viewState.inputs.keys)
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
    fun acknowledgedInputRejectionRestoresOriginalTextWithoutTouchingMatchingImeState() {
        val input = PluginInputState("old")
        input.accept("old", 0)
        val composing = TextFieldValue("draft", TextRange(2, 5), TextRange(1, 4))
        input.value = composing
        input.editedAt = 2
        assertFalse(input.accept("old", 1))
        assertSame(composing, input.value)
        assertTrue(input.accept("draft", 2))
        assertSame(composing, input.value)
        val edited = TextFieldValue("draft more", TextRange(2, 9), TextRange(6, 10))
        input.value = edited
        input.editedAt = 3
        assertFalse(input.accept("draft", 2))
        assertSame(edited, input.value)
        assertTrue(input.accept("draft", 3))
        assertEquals(TextFieldValue("draft", TextRange(2, 5)), input.value)
        assertFalse(input.accept("older server value", 2))
        assertEquals("draft", input.value.text)
    }

    @Test
    fun originalValueAcknowledgementRollsBackTextSecureAndSliderEditsWithReusedNodes() = runComposeUiTest {
        val canonical = validatePluginUiTree(Json.parseToJsonElement("""{
            "type":"Column","key":"root","children":[
              {"type":"TextField","key":"text","value":"base","onValueChange":"change","modifier":[{"op":"semantics","value":{"testTag":"text"}}]},
              {"type":"SecureTextField","key":"secure","value":"base","onValueChange":"change","modifier":[{"op":"semantics","value":{"testTag":"secure"}}]},
              {"type":"Slider","key":"slider","value":0.25,"onValueChange":"change","modifier":[{"op":"semantics","value":{"testTag":"slider"}}]},
              {"type":"RangeSlider","key":"range","value":[0.2,0.8],"onValueChange":"change"}
            ]
        }"""), emptySet()).copy(generation = 1, resetViewState = false)
        var frame by mutableStateOf(canonical)
        val view = PluginViewState()
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 600.dp)) {
            PluginUiRenderer(frame, emptyMap(), { events += it }, viewState = view)
        } } }
        onNodeWithTag("text").performTextReplacement("draft")
        onNodeWithTag("secure").performTextReplacement("secret")
        onNodeWithTag("slider").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.75f) }
        val startThumb = SemanticsMatcher("range start") {
            it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current == .2f
        }
        onNode(startThumb).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.4f) }
        runOnIdle {
            assertEquals(setOf("text", "secure", "slider", "range"), events.map { it.nodeKey }.toSet())
            assertEquals("draft", view.inputs.getValue("text").value.text)
            assertEquals("secret", view.secureInputs.getValue("secure").text.toString())
            frame = canonical.copy(eventSequence = 0)
        }
        runOnIdle {
            assertEquals("draft", view.inputs.getValue("text").value.text)
            assertEquals("secret", view.secureInputs.getValue("secure").text.toString())
        }
        val eventCount = events.size
        runOnIdle { frame = canonical.copy(eventSequence = events.last().sequence) }
        runOnIdle {
            assertEquals("base", view.inputs.getValue("text").value.text)
            assertEquals("base", view.secureInputs.getValue("secure").text.toString())
            assertEquals(eventCount, events.size)
        }
        assertEquals(.25f, onNodeWithTag("slider").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        onNode(startThumb).assertExists()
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
    fun standaloneWidgetUsesSafeViewportAndScaffoldKeepsItsOwnInsets() = runDesktopComposeUiTest(width = 360, height = 640) {
        val text = buildJsonObject { put("type", "Text"); put("text", "Sample") }
        var tree by mutableStateOf(validatePluginUiTree(text, emptySet()))
        var context: JsonObject? = null
        setContent {
            MaterialTheme {
                PluginPageContent(
                    "Plugin", PageViewState.Content, tree, emptyMap(), remember { SnackbarHostState() }, {}, {}, {},
                    contentWindowInsets = WindowInsets(top = 48.dp, bottom = 24.dp),
                    onContext = { context = it },
                )
            }
        }
        onNodeWithText("Sample").assertTopPositionInRootIsEqualTo(48.dp)
        runOnIdle {
            assertEquals(568f, context?.get("height")?.jsonPrimitive?.float)
            tree = validatePluginUiTree(buildJsonObject {
                put("type", "Scaffold")
                putJsonObject("slots") { put("content", text) }
            }, emptySet())
        }
        onNodeWithText("Sample").assertIsDisplayed()
        runOnIdle { assertEquals(640f, context?.get("height")?.jsonPrimitive?.float) }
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
        val plugin = InstalledPlugin(PluginManifest(1, "org.test.logs", "Logs", "1.0.0", 1, "main.js", licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0"))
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
        val plugin = InstalledPlugin(PluginManifest(1, "org.test.storage", "Storage", "1.0.0", 1, "main.js", licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0"))
        val reason = "Plugin storage unavailable"
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 640.dp)) {
            PluginManageContent(listOf(plugin), plugin.manifest.id, emptyList(), null, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {},
                storageFailures = mapOf(plugin.manifest.id to reason))
        } } }
        onNode(hasText(AppStrings.plugin_storage_verification_failed, substring = true) and
            hasAnyAncestor(hasTestTag("plugin-manage-snackbar"))).assertIsDisplayed()
        onNodeWithText(reason).assertDoesNotExist()
        onNodeWithTag(PageStateTestTags.RefreshError).assertDoesNotExist()
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithText(AppStrings.plugin_install).assertIsEnabled()
    }

    @Test
    fun managementKeepsHealthyPluginsAndOffersUninstallForUnreadableRecords() {
        for ((width, height) in listOf(360 to 640, 640 to 360)) runComposeUiTest {
            val healthy = InstalledPlugin(PluginManifest(1, "org.test.healthy", "Healthy", "1.0.0", 1, "main.js", licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0"))
            val broken = "org.test.old"
            var selected by mutableStateOf<String?>(null)
            var uninstalled: String? = null
            setContent { MaterialTheme { Box(Modifier.size(width.dp, height.dp)) {
                PluginManageContent(listOf(healthy), selected, emptyList(), null, false, remember { SnackbarHostState() },
                    { selected = it }, {}, {}, { _, _ -> }, { _, _, _ -> }, { uninstalled = it }, {},
                    storageFailures = mapOf(broken to "Missing licensing"))
            } } }
            onNodeWithText("Healthy").assertIsDisplayed()
            onNodeWithText(broken).assertIsDisplayed()
            onNodeWithText(AppStrings.plugin_storage_verification_failed).assertIsDisplayed()
            onNodeWithText("Missing licensing").assertDoesNotExist()
            System.getenv("FOLDERSPAN_PLUGIN_FAILURE_SCREENSHOT_DIR")?.let { destination ->
                val directory = Files.createDirectories(Path.of(destination))
                Files.write(directory.resolve("plugin-management-$width.png"),
                    encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            }
            onNode(hasText(AppStrings.plugin_uninstall) and hasAnyAncestor(hasTestTag("plugin-failed-$broken"))).performClick()
            runOnIdle { assertEquals(broken, uninstalled) }
            onNodeWithText("Healthy").performClick()
            onNodeWithText(AppStrings.plugin_enabled).assertIsDisplayed()
            onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
            onNodeWithText(AppStrings.plugin_install).assertIsEnabled()
        }
    }

    @Test
    fun managementShowsUnreadableRecordsEvenWhenNoPluginCanBeLoaded() = runComposeUiTest {
        var uninstalled: String? = null
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 640.dp)) {
            PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, { uninstalled = it }, {},
                storageFailures = mapOf("org.test.old" to "Missing licensing"))
        } } }
        onNodeWithText("org.test.old").assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_storage_verification_failed).assertIsDisplayed()
        onNodeWithText("Missing licensing").assertDoesNotExist()
        onNodeWithText(AppStrings.ui_view_details).performClick()
        onNode(hasTestTag("plugin-storage-diagnostic") and hasText("Missing licensing")).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_close).performClick()
        onNodeWithText(AppStrings.plugin_empty_title).assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_empty).assertDoesNotExist()
        onNodeWithText(AppStrings.plugin_uninstall).performClick()
        runOnIdle { assertEquals("org.test.old", uninstalled) }
    }

    @Test
    fun managementStorageSummaryFollowsLanguageWhileCachedDiagnosticStaysAvailable() = runComposeUiTest {
        val previousLanguage = LibresSettings.languageCode
        try {
            val controller = AppLanguageController(
                createInMemorySettings(KEY_APPEARANCE_LANGUAGE to AppLanguageMode.SimplifiedChinese.name),
                object : AppLanguagePlatform {
                    override fun preferredLanguageTags() = listOf("en")
                },
            )
            val cachedReason = AppStrings.plugin_storage_file_missing.format(arg0 = "registry.json")
            val failures = mapOf("org.test.old" to cachedReason)
            setContent {
                val language by controller.resolvedLanguage.collectAsState()
                key(language) {
                    MaterialTheme { Box(Modifier.size(360.dp, 640.dp)) {
                        PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() },
                            {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {},
                            storageFailures = failures, language = language.languageTag)
                    } }
                }
            }
            onNodeWithText("插件私有存储验证失败。").assertIsDisplayed()
            onNodeWithText(cachedReason).assertDoesNotExist()

            runOnIdle { controller.setMode(AppLanguageMode.English) }
            onNodeWithText("Plugin private storage could not be verified.").assertIsDisplayed()
            onNodeWithText("插件私有存储验证失败。").assertDoesNotExist()
            onNodeWithText(cachedReason).assertDoesNotExist()
            onNodeWithText("View details").performClick()
            onNode(hasTestTag("plugin-storage-diagnostic") and hasText(cachedReason)).assertIsDisplayed()
            onNodeWithText("Close").assertIsDisplayed()
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }

    @Test
    fun managementShowsStorageFailureAndDisablesInstallation() = runComposeUiTest {
        val reason = "插件密钥不可用：会话密钥库已锁定"
        setContent { MaterialTheme { Box(Modifier.size(640.dp, 360.dp)) {
            PluginManageContent(emptyList(), null, emptyList(), reason, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
        } } }
        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_unavailable).assertIsDisplayed()
        onNodeWithText(reason).assertDoesNotExist()
        onNodeWithText(AppStrings.ui_view_details).performClick()
        onNode(hasTestTag("plugin-storage-diagnostic") and hasText(reason)).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_close).performClick()
        onNodeWithText(AppStrings.plugin_select).assertDoesNotExist()
        System.getenv("FOLDERSPAN_STORAGE_SCREENSHOT")?.let { destination ->
            Files.write(Path.of(destination), encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        }
        onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
        onNodeWithText(AppStrings.plugin_install).assertIsNotEnabled()
        onNodeWithText(AppStrings.plugin_dev_title).assertIsDisplayed()
    }

    @Test
    fun normalV1ManagementHasNoMigrationNoticeAndAllowsInstallation() = runComposeUiTest {
        setContent { MaterialTheme { Box(Modifier.size(640.dp, 360.dp)) {
            PluginManageContent(emptyList(), null, emptyList(), null, false, remember { SnackbarHostState() },
                {}, {}, {}, { _, _ -> }, { _, _, _ -> }, {}, {})
        } } }
        onNodeWithText(AppStrings.plugin_empty_title).assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_empty_local).assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_select).assertDoesNotExist()
        listOf("旧插件", "归档", "迁移", "重新安装").forEach { text ->
            onAllNodesWithText(text, substring = true).assertCountEquals(0)
        }
        onNodeWithText(AppStrings.plugin_install).assertIsEnabled()
        System.getenv("FOLDERSPAN_STORAGE_SCREENSHOT")?.let { destination ->
            Files.write(Path.of(destination.removeSuffix(".png") + "-v1.png"),
                encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        }
    }

    @Test
    fun marketplaceIsProminentInEmptyAndPopulatedStatesWhileFileInstallAndDevStayInMoreMenu() {
        val previousLanguage = LibresSettings.languageCode
        try {
            LibresSettings.languageCode = "zhHans"
            val outputDir = Path.of("build/reports/plugin-management-redesign").also(Files::createDirectories)
            for ((width, height, label) in listOf(Triple(1280, 800, "desktop"), Triple(390, 844, "mobile"))) {
                for (dark in listOf(true, false)) runDesktopComposeUiTest(width = width, height = height) {
                    var marketplaceOpens = 0
                    var installOpens = 0
                    var devOpens = 0
                    var plugins by mutableStateOf(emptyList<InstalledPlugin>())
                    var selected by mutableStateOf<String?>(null)
                    val scheme = getDefaultColorScheme(dark)
                    setContent {
                        FolderSpanTheme(darkTheme = dark, dynamicColor = false, overrideColorScheme = scheme) {
                            Box(Modifier.size(width.dp, height.dp).background(scheme.surface).testTag("plugin-manage-root")) {
                                PluginManageContent(
                                    plugins = plugins,
                                    selectedId = selected,
                                    logs = listOf(PluginLogEntry(100, "info", "Ready to process files", sequence = 1)),
                                    unavailable = null,
                                    busy = false,
                                    snackbar = remember { SnackbarHostState() },
                                    onSelect = { selected = it },
                                    onBack = {},
                                    onInstall = { installOpens++ },
                                    onEnabled = { _, _ -> },
                                    onPermission = { _, _, _ -> },
                                    onUninstall = {},
                                    onClearLogs = {},
                                    onDevelopment = { devOpens++ },
                                    onMarketplace = { marketplaceOpens++ },
                                    language = "zh-Hans",
                                    autoSelectFirstOnTwoPanes = true,
                                )
                            }
                        }
                    }
                    onNodeWithTag("plugin-open-marketplace").assertIsDisplayed().performClick()
                    runOnIdle { assertEquals(1, marketplaceOpens) }
                    onNodeWithText(AppStrings.plugin_empty_title).assertIsDisplayed()
                    onNodeWithText(AppStrings.plugin_empty).assertIsDisplayed()
                    onNodeWithText(AppStrings.plugin_select).assertDoesNotExist()
                    onNodeWithText(AppStrings.plugin_install).assertDoesNotExist()
                    onNodeWithText(AppStrings.plugin_dev_title).assertDoesNotExist()
                    onNodeWithTag("plugin-empty-marketplace-cta").assertIsDisplayed().performClick()
                    runOnIdle { assertEquals(2, marketplaceOpens) }

                    val themeSuffix = if (dark) "dark" else "light"
                    Files.write(
                        outputDir.resolve("empty-$label-$themeSuffix.png"),
                        encodeImage(onNodeWithTag("plugin-manage-root").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                    )

                    onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
                    onNodeWithText(AppStrings.plugin_install).assertIsDisplayed().performClick()
                    runOnIdle { assertEquals(1, installOpens) }
                    onNodeWithContentDescription(AppStrings.ui_more_actions).performClick()
                    onNodeWithText(AppStrings.plugin_dev_title).assertIsDisplayed().performClick()
                    runOnIdle { assertEquals(1, devOpens) }

                    val sampleA = InstalledPlugin(
                        manifest = PluginManifest(
                            manifestVersion = 1,
                            id = "org.folderspan.archive-helper",
                            name = "归档批处理助手",
                            version = "1.2.0",
                            apiVersion = 1,
                            main = "main.js",
                            description = "批量整理、重命名并校验跨设备目录中的归档文件。",
                            permissions = setOf("storage", "files.read"),
                            licensing = PluginLicensing("standalone"),
                            buildSdkVersion = "0.1.0",
                        ),
                        grants = setOf("storage", "files.read"),
                    )
                    val sampleB = InstalledPlugin(
                        manifest = PluginManifest(
                            manifestVersion = 1,
                            id = "org.folderspan.image-convert",
                            name = "图片格式转换",
                            version = "0.9.4",
                            apiVersion = 1,
                            main = "main.js",
                            licensing = PluginLicensing("standalone"),
                            buildSdkVersion = "0.1.0",
                        ),
                        enabled = false,
                    )
                    runOnIdle { plugins = listOf(sampleA, sampleB) }
                    onNodeWithTag("plugin-open-marketplace").assertIsDisplayed()
                    onNodeWithTag("plugin-filter-button").assertIsDisplayed()
                    if (width >= 600) {
                        runOnIdle { assertEquals(sampleA.manifest.id, selected) }
                        onAllNodesWithText("归档批处理助手").assertCountEquals(2)
                        onNodeWithText(AppStrings.plugin_uninstall).assertIsDisplayed()
                    } else {
                        runOnIdle { assertNull(selected) }
                        onNodeWithText("归档批处理助手").assertIsDisplayed()
                    }
                    Files.write(
                        outputDir.resolve("populated-$label-$themeSuffix.png"),
                        encodeImage(onNodeWithTag("plugin-manage-root").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                    )

                    if (label == "desktop" && dark) {
                        onNodeWithTag("plugin-filter-button").performClick()
                        onNodeWithText(AppStrings.plugin_filter_search_placeholder).assertIsDisplayed()
                        Files.write(
                            outputDir.resolve("filter-sheet-desktop-dark.png"),
                            encodeImage(onNodeWithTag("plugin-filter-sheet").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                        )
                        onNodeWithText(AppStrings.plugin_filter_perm_files_read).performScrollTo().performClick()
                        onNodeWithText(AppStrings.ui_application).assertIsDisplayed().performClick()
                        onAllNodesWithText("归档批处理助手").assertCountEquals(2)
                        onNodeWithText("图片格式转换").assertDoesNotExist()

                        onNodeWithTag("plugin-filter-button").performClick()
                        onNodeWithText(AppStrings.plugin_filter_search_placeholder).performScrollTo().performTextInput("不存在关键字")
                        onNodeWithText(AppStrings.ui_application).assertIsDisplayed().performClick()
                        onNodeWithText(AppStrings.plugin_filter_empty).assertIsDisplayed()
                        onNodeWithText(AppStrings.ui_reset).performClick()
                        onNodeWithText("图片格式转换").assertIsDisplayed()
                    }
                }
            }
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }

    @Test
    fun pluginDetailsRendersStructuredSectionsAndSupportsStorageSpaceInspectionAndClearing() {
        val previousLanguage = LibresSettings.languageCode
        try {
            LibresSettings.languageCode = "zhHans"
            val outputDir = Path.of("build/reports/plugin-details-redesign").also(Files::createDirectories)
            val realSuiteIcon = Path.of("../../../plugins/storage-governance-suite/assets/icon.png")
            val suiteIconBytes = if (Files.isRegularFile(realSuiteIcon)) {
                Files.readAllBytes(realSuiteIcon)
            } else {
                val fallbackBitmap = ImageBitmap(64, 64)
                Canvas(fallbackBitmap).drawRect(0f, 0f, 64f, 64f, Paint().apply { color = Color(0xFF10374A) })
                encodeImage(fallbackBitmap, ImageFormat.Png).getOrThrow().bytes
            }
            val suitePlugin = InstalledPlugin(
                manifest = PluginManifest(
                    manifestVersion = 1,
                    id = "org.folderspan.storage-governance-suite",
                    name = "存储治理与数字资产管家",
                    version = "1.0.0",
                    apiVersion = 1,
                    main = "main.js",
                    description = "扫描空间、比较副本、整理文件并核验完整性的一站式本地工作台。",
                    icon = "assets/icon.png",
                    permissions = setOf("files.read", "files.write", "storage", "notifications", "alarms"),
                    files = PluginFileScope(
                        endpoints = setOf("local"),
                        directories = listOf(PluginDirectoryRule("local", "/home/webb/图片")),
                    ),
                    contributes = PluginContributions(
                        toolboxPages = listOf(
                            PluginPage("workbench", "存储治理工作台"),
                            PluginPage("dedup", "查重对比"),
                            PluginPage("rules", "规则编辑"),
                            PluginPage("dry-run", "预演确认"),
                            PluginPage("tx-detail", "事务详情"),
                        ),
                        fileActions = listOf(
                            PluginFileAction("queue-scan", "排队扫描目录"),
                            PluginFileAction("join-pipeline", "加入整理流水线"),
                        ),
                    ),
                    licensing = PluginLicensing("standalone"),
                    buildSdkVersion = "0.1.0",
                ),
                grants = setOf("files.read", "files.write", "storage", "notifications", "alarms"),
                directoryGrants = listOf(PluginDirectoryRule("local", "/home/webb/图片")),
                images = mapOf("assets/icon.png" to suiteIconBytes),
            )

            for ((width, height, label) in listOf(Triple(1440, 960, "desktop-wide"), Triple(390, 844, "mobile"))) {
                for (dark in listOf(false, true)) runDesktopComposeUiTest(width = width, height = height) {
                    var usage by mutableStateOf(
                        PluginStorageUsage(
                            packageBytes = 1_258_291L, // 1.2 MB
                            dataBytes = 393_216L,      // 384.0 KB
                        ),
                    )
                    var selected by mutableStateOf<String?>(suitePlugin.manifest.id)
                    var clearedPluginId: String? = null
                    var reportedPluginId: String? = null
                    val scheme = getDefaultColorScheme(dark)
                    setContent {
                        FolderSpanTheme(darkTheme = dark, dynamicColor = false, overrideColorScheme = scheme) {
                            Box(Modifier.size(width.dp, height.dp).background(scheme.surface).testTag("plugin-details-root")) {
                                PluginManageContent(
                                    plugins = listOf(suitePlugin),
                                    selectedId = selected,
                                    logs = listOf(
                                        PluginLogEntry(1024, "info", "已完成目录索引快照校验", sequence = 1),
                                        PluginLogEntry(1028, "warn", "跳过 2 个只读符号链接条目", sequence = 2),
                                    ),
                                    unavailable = null,
                                    busy = false,
                                    snackbar = remember { SnackbarHostState() },
                                    onSelect = { selected = it },
                                    onBack = {},
                                    onInstall = {},
                                    onEnabled = { _, _ -> },
                                    onPermission = { _, _, _ -> },
                                    onUninstall = {},
                                    onClearLogs = {},
                                    onMarketplace = {},
                                    language = "zh-Hans",
                                    autoSelectFirstOnTwoPanes = true,
                                    storageUsages = mapOf(suitePlugin.manifest.id to usage),
                                    onClearStorage = { id ->
                                        clearedPluginId = id
                                        usage = usage.copy(dataBytes = 0L)
                                    },
                                    onReport = { plugin -> reportedPluginId = plugin.manifest.id },
                                )
                            }
                        }
                    }

                    onNodeWithTag("plugin-report-button").assertIsDisplayed().performClick()
                    runOnIdle { assertEquals(suitePlugin.manifest.id, reportedPluginId) }
                    onNodeWithTag("plugin-storage-card").assertIsDisplayed()
                    onNodeWithText("1.6 MB").assertIsDisplayed()
                    onNodeWithText("1.2 MB").assertIsDisplayed()
                    onNodeWithText("384.0 KB").assertIsDisplayed()
                    onNodeWithTag("plugin-clear-storage-button").assertIsEnabled()

                    val themeSuffix = if (dark) "dark" else "light"
                    Files.write(
                        outputDir.resolve("details-top-$label-$themeSuffix.png"),
                        encodeImage(onNodeWithTag("plugin-details-root").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                    )

                    onNode(hasTestTag("plugin-details-list")).performScrollToNode(hasText("跳过 2 个只读符号链接条目"))
                    Files.write(
                        outputDir.resolve("details-bottom-$label-$themeSuffix.png"),
                        encodeImage(onNodeWithTag("plugin-details-root").captureToImage(), ImageFormat.Png).getOrThrow().bytes,
                    )

                    onNode(hasTestTag("plugin-details-list")).performScrollToNode(hasTestTag("plugin-clear-storage-button"))
                    onNodeWithTag("plugin-clear-storage-button").performClick()
                    runOnIdle { assertEquals(suitePlugin.manifest.id, clearedPluginId) }
                    onNodeWithText("0 B").assertIsDisplayed()
                    onNodeWithTag("plugin-clear-storage-button").assertIsNotEnabled()
                }
            }
        } finally {
            LibresSettings.languageCode = previousLanguage
        }
    }

    @Test
    fun customPluginIconFillsContainerWithoutBackgroundInListAndDetails() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val bitmap = ImageBitmap(64, 64)
        Canvas(bitmap).drawRect(0f, 0f, 64f, 64f, Paint().apply { color = Color.Blue })
        val iconBytes = encodeImage(bitmap, ImageFormat.Png).getOrThrow().bytes
        val plugin = InstalledPlugin(
            manifest = PluginManifest(
                manifestVersion = 1,
                id = "org.test.fullbleed-icon",
                name = "Full Bleed Icon Plugin",
                version = "1.0.0",
                apiVersion = 1,
                main = "main.js",
                icon = "assets/icon.png",
                licensing = PluginLicensing("standalone"),
                buildSdkVersion = "0.1.0",
            ),
            images = mapOf("assets/icon.png" to iconBytes),
        )
        val scheme = getDefaultColorScheme(false)
        setContent {
            FolderSpanTheme(darkTheme = false, dynamicColor = false, overrideColorScheme = scheme) {
                Box(Modifier.size(1280.dp, 800.dp).background(scheme.surface)) {
                    PluginManageContent(
                        plugins = listOf(plugin),
                        selectedId = plugin.manifest.id,
                        logs = emptyList(),
                        unavailable = null,
                        busy = false,
                        snackbar = remember { SnackbarHostState() },
                        onSelect = {},
                        onBack = {},
                        onInstall = {},
                        onEnabled = { _, _ -> },
                        onPermission = { _, _, _ -> },
                        onUninstall = {},
                        onClearLogs = {},
                    )
                }
            }
        }

        val bodyTop = onNodeWithTag("plugin-details-list").fetchSemanticsNode().boundsInRoot.top
        assertEquals(bodyTop, onNodeWithTag("plugin-detail-header-icon").fetchSemanticsNode().boundsInRoot.top)
        val selectedItem = onNode(
            isSelected() and hasAnyDescendant(hasTestTag("plugin-list-icon-${plugin.manifest.id}")),
            useUnmergedTree = true,
        )
        assertEquals(bodyTop, selectedItem.fetchSemanticsNode().boundsInRoot.top)

        for (tag in listOf("plugin-detail-header-icon", "plugin-list-icon-${plugin.manifest.id}")) {
            val pixels = onNodeWithTag(tag, useUnmergedTree = true).captureToImage().toPixelMap()
            assertEquals(Color.Blue, pixels[pixels.width / 2, pixels.height / 2], "$tag center")
            assertEquals(Color.Blue, pixels[2, pixels.height / 2], "$tag left edge")
            assertEquals(Color.Blue, pixels[pixels.width - 3, pixels.height / 2], "$tag right edge")
            assertEquals(Color.Blue, pixels[pixels.width / 2, 2], "$tag top edge")
            assertEquals(Color.Blue, pixels[pixels.width / 2, pixels.height - 3], "$tag bottom edge")
        }
    }

}
