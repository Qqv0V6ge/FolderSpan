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
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.ui.components.pagestate.*
import com.folderspan.utils.WindowSizeClass
import kotlinx.serialization.json.*
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginUiTest {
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
    fun contextTracksWindowThemeAndInputScrollSurviveNavigationAndGenerationUntilHotRestart() = runComposeUiTest {
        fun tree(generation: Long, reset: Boolean = false) = validatePluginUiTree(buildJsonObject {
            put("type", "column"); put("key", "root")
            putJsonArray("children") {
                add(buildJsonObject { put("type", "textField"); put("key", "input"); put("label", "Input"); put("value", ""); put("onChange", "change") })
                add(buildJsonObject { put("type", "expanded"); put("key", "expand"); putJsonArray("children") {
                    add(buildJsonObject { put("type", "list"); put("key", "list"); putJsonArray("children") {
                        repeat(100) { index -> add(buildJsonObject { put("type", "text"); put("key", "row-$index"); put("text", "Row $index") }) }
                    } })
                } })
            }
        }, emptySet()).copy(generation = generation, resetViewState = reset)
        var current by mutableStateOf(tree(1))
        var dark by mutableStateOf(false)
        var width by mutableStateOf(480.dp)
        var height by mutableStateOf(700.dp)
        val viewState = PluginViewState()
        val detailViewState = PluginViewState()
        var details by mutableStateOf(false)
        val contexts = mutableListOf<JsonObject>()
        setContent { MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
            Box(Modifier.size(width, height)) { PluginPageContent("Widget", PageViewState.Content, current, emptyMap(), remember { SnackbarHostState() },
                {}, {}, {}, viewState = if (details) detailViewState else viewState, onContext = contexts::add) }
        } }
        onNodeWithText("Input").performTextInput("typing")
        onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        val selection = viewState.inputs.getValue("input").value.selection
        runOnIdle { details = true }
        onNodeWithText("typing").assertDoesNotExist()
        onNodeWithText("Input").performTextInput("detail input")
        onNode(hasScrollToIndexAction()).performScrollToIndex(10)
        runOnIdle { details = false }
        onNodeWithText("typing").assertIsDisplayed()
        runOnIdle {
            assertEquals(selection, viewState.inputs.getValue("input").value.selection)
            assertEquals(10, detailViewState.lists.getValue("list").firstVisibleItemIndex)
        }
        runOnIdle { assertEquals(30, viewState.lists.getValue("list").firstVisibleItemIndex); dark = true; width = 800.dp; height = 500.dp; current = tree(2) }
        onNodeWithText("typing").assertIsDisplayed()
        runOnIdle {
            assertEquals(30, viewState.lists.getValue("list").firstVisibleItemIndex)
            assertEquals(800f, contexts.last().getValue("width").jsonPrimitive.float)
            assertTrue(contexts.last().getValue("height").jsonPrimitive.float in 1f..499f)
            assertTrue(contexts.last().getValue("dark").jsonPrimitive.boolean)
            current = tree(3, reset = true)
        }
        onNodeWithText("typing").assertDoesNotExist()
        runOnIdle { assertEquals(0, viewState.lists.getValue("list").firstVisibleItemIndex) }
    }

    @Test
    fun expandedListHasFiniteHeightAndInputKeepsSelectionAcrossRenders() = runComposeUiTest {
        fun tree(value: String, render: Long, acknowledged: Long) = validatePluginUiTree(Json.parseToJsonElement("""{"type":"column","key":"root","children":[
            {"type":"text","key":"title","text":"Fixed title"},
            {"type":"textField","key":"input","label":"Name","value":"$value","onChange":"change"},
            {"type":"expanded","key":"expanded","children":[{"type":"list","key":"list","children":[
                {"type":"text","key":"item","text":"Scrollable item"}
            ]}]}
        ]}"""), emptySet()).copy(generation = 1, renderSequence = render, eventSequence = acknowledged)
        var current by mutableStateOf(tree("", 1, 0))
        val viewState = PluginViewState()
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 700.dp)) { PluginUiRenderer(current, emptyMap(), events::add, viewState = viewState) } } }
        onNodeWithText("Fixed title").assertIsDisplayed()
        onNodeWithText("Scrollable item").assertIsDisplayed()
        onNodeWithText("Name").performTextInput("Ada")
        val selection = viewState.inputs.getValue("input").value.selection
        runOnIdle { current = tree("", 2, 0) }
        onNodeWithText("Ada").assertIsDisplayed()
        assertEquals(selection, viewState.inputs.getValue("input").value.selection)
        runOnIdle { current = tree("Ad", 3, 0) }
        onNodeWithText("Ada").assertIsDisplayed()
        runOnIdle { current = tree("Ada", 4, events.last().sequence) }
        onNodeWithText("Ada").assertIsDisplayed()
        assertEquals(selection, viewState.inputs.getValue("input").value.selection)
        assertEquals("input", events.last().nodeKey)
    }

    @Test
    fun widgetControlsEmitStableEventsAndAcceptAcknowledgedInput() = runComposeUiTest {
        fun tree(value: String, acknowledged: Long = 0) = validatePluginUiTree(Json.parseToJsonElement("""{"type":"column","key":"root","children":[
            {"type":"text","key":"title","text":"Hello"},
            {"type":"textField","key":"input","label":"Name","value":"$value","onChange":"change"},
            {"type":"button","key":"button","text":"Click","onClick":"click"},
            {"type":"switch","key":"switch","label":"Toggle","checked":false,"onToggle":"toggle"}
        ]}"""), emptySet()).copy(generation = 1, eventSequence = acknowledged)
        var current by mutableStateOf(tree(""))
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 700.dp)) { PluginUiRenderer(current, emptyMap(), events::add) } } }
        onNodeWithText("Hello").assertIsDisplayed()
        onNodeWithText("Click").performClick()
        assertEquals("click", events.last().handlerId)
        onNodeWithText("Name").performTextInput("Ada")
        onNodeWithText("Ada").assertIsDisplayed()
        assertEquals("change", events.last().handlerId)
        assertEquals(JsonPrimitive("Ada"), events.last().value)
        runOnIdle { current = tree("Server", events.last().sequence) }
        onNodeWithText("Server").assertIsDisplayed()
        runOnIdle { assertFails { validatePluginUiTree(Json.parseToJsonElement("""{"type":"webview"}"""), emptySet()) } }
        onNodeWithText("Hello").assertIsDisplayed()
    }

    @Test
    fun toggleLabelsAreInteractiveAndDisabledControlsDoNotEmit() = runComposeUiTest {
        val tree = validatePluginUiTree(Json.parseToJsonElement("""{"type":"column","children":[
            {"type":"switch","key":"switch","label":"Toggle label","checked":false,"onToggle":"switch"},
            {"type":"checkbox","key":"checkbox","label":"Checkbox label","checked":false,"onToggle":"checkbox"},
            {"type":"checkbox","key":"disabled","label":"Disabled label","checked":false,"enabled":false,"onToggle":"disabled"}
        ]}"""), emptySet()).copy(generation = 1)
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 500.dp)) { PluginUiRenderer(tree, emptyMap(), events::add) } } }
        onNodeWithText("Toggle label").performClick()
        onNodeWithText("Checkbox label").performClick()
        onNodeWithText("Disabled label").assertIsNotEnabled().performClick()
        assertEquals(listOf("switch", "checkbox"), events.map { it.handlerId })
        assertTrue(events.all { it.value == JsonPrimitive(true) })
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
}
