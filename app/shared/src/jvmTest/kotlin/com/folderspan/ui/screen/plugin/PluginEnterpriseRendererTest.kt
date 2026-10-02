package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import java.nio.file.Files
import java.nio.file.Path
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.*
import kotlin.test.*
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class PluginEnterpriseRendererTest {
    @Test fun tableSlotsSortSelectionAndPaginationEmitStructuredEvents() = runComposeUiTest {
        val tree = validatePluginUiTree(Json.parseToJsonElement("""{"type":"table","key":"table","height":400,"columns":[{"key":"name","title":"Name","sortable":true},{"key":"action","title":"Action","fixed":"right","width":100}],"state":{"page":1,"pageSize":10,"selectedKeys":[],"filters":{}},"total":20,"selectable":true,"onChange":"change","children":[{"type":"tableRow","key":"row","rowKey":"a","children":[{"type":"tableCell","key":"cell","children":[{"type":"text","text":"Alice"}]},{"type":"tableCell","key":"action","children":[{"type":"button","key":"edit","text":"Edit","onClick":"edit"}]}]}]}"""), emptySet()).copy(generation = 1)
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(700.dp, 500.dp)) { PluginUiRenderer(tree, emptyMap(), events::add) } } }
        onNodeWithText("Alice").assertIsDisplayed()
        onNodeWithText("Edit").performClick(); assertEquals("edit", events.last().handlerId)
        onNodeWithText("Name").performClick(); assertEquals("asc", events.last().value.jsonObject["sort"]!!.jsonObject["direction"]!!.jsonPrimitive.content)
        onAllNodes(isToggleable())[1].performClick(); assertEquals("a", events.last().value.jsonObject["selectedKeys"]!!.jsonArray.single().jsonPrimitive.content)
        onNodeWithContentDescription(AppStrings.ui_next_page).performClick(); assertEquals(2, events.last().value.jsonObject["page"]!!.jsonPrimitive.int)
        assertTrue(events.zipWithNext().all { (a, b) -> a.sequence < b.sequence })
    }
    @Test fun responsiveStyleAndModalCloseUseTheSameRenderer() = runComposeUiTest {
        var width by mutableStateOf(480.dp)
        var open by mutableStateOf(true)
        fun tree() = validatePluginUiTree(buildJsonObject {
            put("type", "column"); put("key", "root")
            putJsonArray("children") {
                add(Json.parseToJsonElement("""{"type":"text","key":"styled","text":"Styled","sx":{"width":"100%","backgroundColor":"#ff0000","padding":8,"md":{"backgroundColor":"#00ff00","padding":24}}}"""))
                add(buildJsonObject { put("type", "modal"); put("key", "modal"); put("title", "Editor"); put("open", open); put("onClose", "close"); putJsonArray("children") { add(Json.parseToJsonElement("""{"type":"text","text":"Modal content"}""")) } })
            }
        }, emptySet())
        setContent { MaterialTheme { Box(Modifier.size(width, 500.dp)) { PluginUiRenderer(tree(), emptyMap(), { if (it.eventName == "onClose") open = false }) } } }
        onNodeWithText("Modal content").assertIsDisplayed(); onNodeWithText(AppStrings.ui_close).performClick(); onNodeWithText("Modal content").assertDoesNotExist()
        var pixels = onNodeWithText("Styled").captureToImage().toPixelMap(); assertEquals(Color.Red, pixels[0, 0])
        runOnIdle { width = 900.dp }
        pixels = onNodeWithText("Styled").captureToImage().toPixelMap(); assertEquals(Color.Green, pixels[0, 0])
    }

    @Test fun dropdownFieldsKeepLabelsAndControlledValuesWithDisabledOptions() = runComposeUiTest {
        var role by mutableStateOf("read")
        var tags by mutableStateOf(emptyList<String>())
        val events = mutableListOf<PluginNodeEvent>()
        fun tree() = validatePluginUiTree(Json.parseToJsonElement("""{"type":"column","gap":12,"children":[
            {"type":"select","label":"Access","value":"$role","options":[{"value":"read","label":"Read"},{"value":"write","label":"Write"},{"value":"locked","label":"Locked","disabled":true}],"onChange":"access"},
            {"type":"multiSelect","label":"Tags","value":${JsonArray(tags.map(::JsonPrimitive))},"options":[{"value":"red","label":"Red"},{"value":"blue","label":"Blue"}],"onChange":"tags"},
            {"type":"select","label":"Disabled","enabled":false,"options":[{"value":"unused","label":"Unused"}],"onChange":"disabled"}
        ]}"""), emptySet()).copy(generation = 1)
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 600.dp)) { PluginUiRenderer(tree(), emptyMap(), { event ->
            events += event
            if (event.handlerId == "access") role = event.value.jsonPrimitive.content
            if (event.handlerId == "tags") tags = event.value.jsonArray.map { it.jsonPrimitive.content }
        }) } } }
        onNodeWithText("Access").assertTextContains("Read").performClick()
        onNodeWithText("Locked").assertIsNotEnabled()
        onNodeWithText("Write").performClick()
        onNodeWithText("Access").assertTextContains("Write")
        onNodeWithText("Access").performTouchInput { click() }
        onNodeWithText("Read").performTouchInput { click() }
        onNodeWithText("Access").assertTextContains("Read")
        waitUntil(timeoutMillis = 5000) { onAllNodes(isPopup()).fetchSemanticsNodes().isEmpty() }
        onNodeWithText("Access").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithText("Access").assertIsFocused()
        onNodeWithText("Access").performKeyInput { pressKey(Key.Spacebar) }
        onNodeWithText("Write").performClick()
        onNodeWithText("Access").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("Read").performClick()
        onNodeWithText("Access").assertTextContains("Read")
        onNodeWithText("Tags").performClick()
        onNodeWithText("Red").performClick()
        onNodeWithText("Blue").performClick()
        assertEquals(listOf("red", "blue"), events.last().value.jsonArray.map { it.jsonPrimitive.content })
        onNodeWithText("Tags").performKeyInput { pressKey(Key.Escape) }
        onNodeWithText("Tags").assertTextContains("Red, Blue")
        onNodeWithText("Disabled").assertIsNotEnabled().performClick()
        onNodeWithText("Unused").assertDoesNotExist()
        assertTrue(events.none { it.handlerId == "disabled" })
    }

    @Test fun treeAndInputNumberKeepStateAndProduceScreenshotsAcrossSizesAndThemes() = runComposeUiTest {
        var width by mutableStateOf(900.dp)
        var dark by mutableStateOf(false)
        var quantity by mutableStateOf(3)
        var acknowledged by mutableStateOf(0L)
        var state by mutableStateOf(Json.parseToJsonElement("""{"selectedKeys":[],"expandedKeys":[],"checkedKeys":[]}""").jsonObject)
        val events = mutableListOf<PluginNodeEvent>()
        val views = PluginViewState()
        fun tree() = validatePluginUiTree(buildJsonObject {
            put("type", "column"); put("key", "root"); put("padding", 16); put("gap", 12)
            putJsonObject("sx") { put("width", "100%"); put("backgroundColor", "surface") }
            putJsonArray("children") {
                add(Json.parseToJsonElement("""{"type":"text","text":"Enterprise widgets","typography":"headline"}"""))
                add(Json.parseToJsonElement("""{"type":"inputNumber","key":"number","label":"Quantity","value":$quantity,"min":1,"max":100,"onChange":"number"}"""))
                add(buildJsonObject {
                    put("type", "tree"); put("key", "tree"); put("state", state); put("checkable", true); put("height", 160); put("onChange", "tree"); put("onLoadChildren", "load")
                    putJsonArray("children") { add(Json.parseToJsonElement("""{"type":"treeItem","key":"root-item","itemKey":"r","label":"Projects","depth":0,"hasChildren":true,"needsLoad":true}""")) }
                })
                add(Json.parseToJsonElement("""{"type":"alert","text":"Ready to review","severity":"success"}"""))
                add(Json.parseToJsonElement("""{"type":"descriptions","items":[{"label":"Version","value":"1.0.0"},{"label":"Platform","value":"Compose"}]}"""))
            }
        }, emptySet()).copy(generation = 1, eventSequence = acknowledged)
        setContent { MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
            Box(Modifier.size(width, 650.dp).testTag("gallery")) { PluginUiRenderer(tree(), emptyMap(), { event -> events += event; if (event.handlerId == "tree") state = event.value.jsonObject }, viewState = views) }
        } }
        onNodeWithText("Quantity").performClick()
        onNodeWithText("Quantity").performTextReplacement("42")
        assertEquals(42.0, events.last().value.jsonPrimitive.double)
        val inputSequence = events.last().sequence
        onNodeWithText("Quantity").performTextReplacement("4-")
        runOnIdle { quantity = 42; acknowledged = inputSequence }
        onNodeWithText("4-").assertIsDisplayed()
        onNodeWithText("Quantity").performKeyInput { pressKey(Key.Tab) }
        onNodeWithContentDescription("Projects").performClick()
        assertEquals("r", events.last { it.handlerId == "load" }.value.jsonPrimitive.content)
        onAllNodes(isToggleable()).assertCountEquals(1)[0].performClick()
        assertEquals(listOf("r"), state["checkedKeys"]!!.jsonArray.map { it.jsonPrimitive.content })
        runOnIdle { assertEquals("42", views.inputs.getValue("number").value.text) }
        val folder = Path.of("build", "reports", "enterprise-widgets"); Files.createDirectories(folder)
        for ((name, size, night) in listOf(Triple("desktop-light", 900.dp, false), Triple("mobile-light", 360.dp, false), Triple("desktop-dark", 900.dp, true))) {
            runOnIdle { width = size; dark = night }
            onNodeWithText("42").assertIsDisplayed()
            if (night) {
                val text = onNodeWithText("Enterprise widgets").captureToImage().toPixelMap()
                assertTrue((0 until text.width).any { x -> (0 until text.height).any { y -> text[x, y].red + text[x, y].green + text[x, y].blue > 2f } }, "Dark theme text must remain readable")
            }
            Files.write(folder.resolve("$name.png"), encodeImage(onNodeWithTag("gallery").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        }
    }

    @Test fun datePickerOpensBeyondTheMaterialDefaultYearRange() = runComposeUiTest {
        val tree = validatePluginUiTree(Json.parseToJsonElement("""{"type":"datePicker","label":"Launch","value":"2101-01-01","onChange":"date"}"""), emptySet())
        setContent { MaterialTheme { Box(Modifier.size(600.dp, 700.dp)) { PluginUiRenderer(tree, emptyMap(), {}) } } }
        onNodeWithText("Launch").performClick()
        onNodeWithText(AppStrings.ui_confirm).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_cancel).performClick()
        onNodeWithText(AppStrings.ui_confirm).assertDoesNotExist()
    }

    @Test fun legacyRootAlignmentIsPreservedAndStyledRootsCanUsePercentages() = runComposeUiTest {
        var styled by mutableStateOf(false)
        fun tree() = validatePluginUiTree(buildJsonObject {
            put("type", "column"); put("align", "center")
            if (styled) putJsonObject("sx") { put("width", "50%") }
            putJsonArray("children") { add(Json.parseToJsonElement("""{"type":"text","text":"Centered"}""")) }
        }, emptySet())
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 500.dp)) { PluginUiRenderer(tree(), emptyMap(), {}) } } }
        assertEquals(240f, onNodeWithText("Centered").fetchSemanticsNode().boundsInRoot.center.x, 1f)
        runOnIdle { styled = true }
        assertEquals(120f, onNodeWithText("Centered").fetchSemanticsNode().boundsInRoot.center.x, 1f)
    }

}
