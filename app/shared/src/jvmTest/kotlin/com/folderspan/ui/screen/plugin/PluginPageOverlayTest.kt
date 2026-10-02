package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.ui.components.pagestate.PageViewState
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class PluginPageOverlayTest {
    @Test
    fun controlledOverlaysOnlyCoverThePluginPageAndReleaseTheirLayers() {
        verifyOverlays(listOf("modal", "drawer", "popover", "popconfirm"))
    }

    @Test
    fun pickersMenusAndTooltipsStayWithinThePageAndReleaseTheirLayers() {
        verifyOverlays(listOf("datePicker", "timePicker", "dateRangePicker", "select", "dropdown", "tooltip"))
    }

    @Test
    fun pageBackDismissesTheOverlayBeforeLeavingThePluginPage() = runDesktopComposeUiTest(width = 1000, height = 700) {
        var open by mutableStateOf(true)
        var backCalls = 0
        val events = mutableListOf<PluginNodeEvent>()
        val overlays = PluginOverlayHost()
        fun tree() = parse(buildJsonObject {
            put("type", "modal"); put("key", "back-modal"); put("title", "返回测试")
            put("open", open); put("onClose", "close")
            putJsonArray("children") { add(text("返回测试内容")) }
        })
        setContent {
            MaterialTheme {
                Box(Modifier.size(1000.dp, 700.dp)) {
                    PluginPageContent(
                        title = "插件页面", state = PageViewState.Content, tree = tree(), images = emptyMap(),
                        snackbar = remember { SnackbarHostState() }, onBack = { backCalls++ }, onReload = {},
                        onEvent = { event -> events += event; if (event.eventName == "onClose") open = false },
                        overlays = overlays,
                    )
                }
            }
        }
        onNodeWithText("返回测试内容").assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.plugin_back).performTouchInput { click() }
        waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-layer").fetchSemanticsNodes().isEmpty() }
        onNodeWithText("返回测试内容").assertDoesNotExist()
        runOnIdle {
            assertEquals(false, open)
            assertEquals(0, backCalls, "The first page back must only dismiss its overlay")
            assertEquals("close", events.single().handlerId)
            assertEquals("onClose", events.single().eventName)
        }
        onNodeWithContentDescription(AppStrings.plugin_back).performTouchInput { click() }
        runOnIdle {
            assertEquals(1, backCalls, "The next page back must navigate after the overlay has closed")
            assertEquals(1, events.size)
        }
    }

    @Test
    fun nestedMenuRestoresItsParentFocusForConsecutiveEscapeKeys() = runDesktopComposeUiTest(width = 1000, height = 700) {
        var open by mutableStateOf(true)
        val events = mutableListOf<PluginNodeEvent>()
        fun tree() = parse(Json.parseToJsonElement("""{
            "type":"column","key":"page","children":[
                {"type":"button","key":"underlay","text":"页面底层按钮","onClick":"underlay"},
                {"type":"modal","key":"modal","title":"嵌套弹层","open":$open,"onClose":"close","children":[
                    {"type":"select","key":"select","label":"嵌套选择器","value":"first","onChange":"selection",
                     "options":[{"value":"first","label":"选项一"},{"value":"second","label":"选项二"}]}
                ]}
            ]
        }""").jsonObject)
        setContent {
            MaterialTheme {
                Box(Modifier.size(1000.dp, 700.dp).testTag("nested-host")) {
                    PluginUiRenderer(tree(), emptyMap(), { event ->
                        events += event
                        if (event.eventName == "onClose") open = false
                    })
                }
            }
        }
        onNodeWithText("嵌套选择器").performClick()
        onAllNodesWithTag("plugin-overlay-layer").assertCountEquals(2)
        onNodeWithText("选项二").assertIsDisplayed()
        onNodeWithTag("nested-host").performKeyInput { pressKey(Key.Escape) }
        waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-layer").fetchSemanticsNodes().size == 1 }
        onNodeWithText("选项二").assertDoesNotExist()
        onNodeWithText("嵌套选择器").assertIsDisplayed()
        runOnIdle { assertTrue(events.none { it.handlerId == "close" }) }
        onNodeWithTag("nested-host").performKeyInput { pressKey(Key.Escape) }
        waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-layer").fetchSemanticsNodes().isEmpty() }
        onNodeWithText("嵌套选择器").assertDoesNotExist()
        runOnIdle { assertEquals("close", events.single().handlerId) }
        onNodeWithText("页面底层按钮").assertIsFocused()
        onNodeWithTag("nested-host").performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals("underlay", events.last().handlerId) }
    }

    @Test
    fun modalMaskBlocksUnderlyingKeyboardActionsAndLeavesHostControlsUsable() = runDesktopComposeUiTest(width = 1000, height = 700) {
        var open by mutableStateOf(true)
        var hostClicks = 0
        val events = mutableListOf<PluginNodeEvent>()
        fun tree() = parse(Json.parseToJsonElement("""{
            "type":"column","key":"page","children":[
                {"type":"button","key":"underlay","text":"底层危险动作","onClick":"underlay"},
                {"type":"modal","key":"modal","title":"键盘隔离","open":$open,"onClose":"close","children":[
                    {"type":"button","key":"action","text":"弹层动作","onClick":"overlay"}
                ]}
            ]
        }""").jsonObject)
        setContent {
            MaterialTheme {
                Box(Modifier.size(1000.dp, 700.dp).testTag("keyboard-host")) {
                    Button({ hostClicks++ }) { Text("宿主操作") }
                    Box(Modifier.offset(220.dp, 60.dp).size(780.dp, 640.dp)) {
                        PluginUiRenderer(tree(), emptyMap(), events::add)
                    }
                }
            }
        }
        onNodeWithText("弹层动作").assertIsDisplayed()
        repeat(16) {
            onNodeWithTag("keyboard-host").performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("底层危险动作").assertIsNotFocused()
            onNodeWithTag("keyboard-host").performKeyInput { pressKey(Key.Enter) }
        }
        runOnIdle { assertTrue(events.none { it.handlerId == "underlay" }, "The page mask must also block underlying keyboard actions") }
        onNodeWithText("宿主操作").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithText("宿主操作").assertIsFocused()
        val count = hostClicks
        onNodeWithTag("keyboard-host").performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(count + 1, hostClicks) }
        runOnIdle { open = false }
        waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-layer").fetchSemanticsNodes().isEmpty() }
        onNodeWithText("底层危险动作").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("keyboard-host").performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals("underlay", events.last().handlerId) }
    }

    @Test
    fun anchoredMenusUseArrowKeysToCycleEnabledOptionsAndRestoreTheirAnchor() = runDesktopComposeUiTest(width = 1000, height = 700) {
        val tree = parse(Json.parseToJsonElement("""{
            "type":"select","key":"select","label":"键盘选择器","value":"first","onChange":"selection",
            "options":[{"value":"first","label":"选项一"},{"value":"locked","label":"禁用选项","disabled":true},{"value":"second","label":"选项二"}]
        }""").jsonObject)
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(1000.dp, 700.dp).testTag("menu-host")) { PluginUiRenderer(tree, emptyMap(), events::add) }
            }
        }
        onNodeWithText("键盘选择器").performClick()
        fun press(key: Key) { onNodeWithTag("menu-host").performKeyInput { pressKey(key) } }
        fun option(label: String) = onNode(hasText(label, substring = false) and hasText("键盘选择器").not())
        press(Key.DirectionUp)
        option("选项二").assertIsFocused()
        press(Key.DirectionDown)
        option("选项一").assertIsFocused()
        press(Key.DirectionDown)
        option("选项二").assertIsFocused()
        press(Key.DirectionDown)
        option("选项一").assertIsFocused()
        press(Key.DirectionUp)
        option("选项二").assertIsFocused()
        press(Key.DirectionUp)
        option("选项一").assertIsFocused()
        press(Key.DirectionDown)
        option("选项二").assertIsFocused()
        press(Key.Enter)
        waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-layer").fetchSemanticsNodes().isEmpty() }
        runOnIdle { assertEquals(JsonPrimitive("second"), events.single().value) }
        onNodeWithText("键盘选择器").assertIsFocused()
        press(Key.Spacebar)
        onNodeWithText("选项二", substring = false).assertIsDisplayed()
        press(Key.Escape)
        onAllNodesWithTag("plugin-overlay-layer").assertCountEquals(0)
    }

    @Test
    fun rtlAnchorsUsePhysicalCoordinatesAndDrawersRemainAtThePageEnd() = runDesktopComposeUiTest(width = 1000, height = 700) {
        var kind by mutableStateOf("popover")
        fun tree() = parse(buildJsonObject {
            put("type", "stack"); put("key", "page")
            putJsonObject("sx") { put("width", "100%"); put("height", "100%") }
            putJsonArray("children") { add(overlay(kind, true)) }
        })
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(1000.dp, 700.dp), contentAlignment = AbsoluteAlignment.TopLeft) {
                        Box(Modifier.absoluteOffset(220.dp, 60.dp).size(780.dp, 640.dp).testTag("rtl-page")) {
                            PluginUiRenderer(tree(), emptyMap(), {})
                        }
                    }
                }
            }
        }
        val page = onNodeWithTag("rtl-page").getUnclippedBoundsInRoot()
        assertEquals(220.dp, page.left)
        assertEquals(60.dp, page.top)
        assertEquals(1000.dp, page.right)
        assertEquals(700.dp, page.bottom)
        val anchored = onNodeWithTag("plugin-overlay-surface").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(anchored.left >= page.left && anchored.right <= page.right)
        assertTrue(anchored.left.value + anchored.right.value > page.left.value + page.right.value,
            "The physical right-side anchor must remain on the right in RTL")
        runOnIdle { kind = "drawer" }
        val drawer = onNodeWithTag("plugin-overlay-surface").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(page.left, drawer.left, "The drawer must open from the RTL page end")
        assertEquals(page.top, drawer.top)
        assertEquals(page.bottom, drawer.bottom)
    }

    private fun verifyOverlays(kinds: List<String>) = runDesktopComposeUiTest(width = 1000, height = 700) {
        var kind by mutableStateOf(kinds.first())
        var present by mutableStateOf(false)
        var open by mutableStateOf(true)
        var sidebarClicks = 0
        var topBarClicks = 0
        val events = mutableListOf<PluginNodeEvent>()
        val output = Path.of("build/reports/plugin-page-overlays")
        Files.createDirectories(output)
        fun tree(): PluginUiNode = parse(buildJsonObject {
            put("type", "stack")
            put("key", "page")
            putJsonObject("sx") { put("width", "100%"); put("height", "100%"); put("backgroundColor", "#ffffff") }
            putJsonArray("children") {
                add(Json.parseToJsonElement("""{"type":"button","key":"underlay","text":"页面底层按钮","onClick":"underlay","sx":{"margin":16,"width":180,"height":48}}"""))
                if (present) add(overlay(kind, open))
            }
        })
        setContent {
            MaterialTheme {
                Box(Modifier.size(1000.dp, 700.dp).background(Color.White).testTag("host")) {
                    Box(Modifier.size(220.dp, 700.dp).background(Color(0xFFE6F4EA)).testTag("host-sidebar")
                        .clickable(remember { MutableInteractionSource() }, indication = null) { sidebarClicks++ }) {
                        Text("宿主侧栏")
                    }
                    Box(Modifier.offset(220.dp, 0.dp).size(780.dp, 60.dp).background(Color(0xFFEAF0FF)).testTag("host-topbar")
                        .clickable(remember { MutableInteractionSource() }, indication = null) { topBarClicks++ }) {
                        Text("宿主顶部栏")
                    }
                    Box(Modifier.offset(220.dp, 60.dp).size(780.dp, 640.dp).testTag("plugin-region")) {
                        PluginUiRenderer(tree(), emptyMap(), { event ->
                            events += event
                            if (event.eventName == "onClose" || event.eventName == "onConfirm") open = false
                        })
                    }
                }
            }
        }
        val baseline = onNodeWithTag("host").captureToImage()
        fun show() {
            if (kind in controlledKinds) {
                runOnIdle { open = true }
            } else if (kind == "tooltip") {
                onNodeWithTag("host").performMouseInput { moveTo(Offset(110f, 350f)) }
                onNodeWithText("提示锚点").performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(1000)
            } else {
                onNodeWithText("打开 $kind", substring = false).performClick()
            }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-surface").fetchSemanticsNodes().isNotEmpty() }
        }
        fun assertClosed() {
            waitUntil(timeoutMillis = 5000) { onAllNodesWithTag("plugin-overlay-layer").fetchSemanticsNodes().isEmpty() }
            onAllNodesWithTag("plugin-overlay-surface").assertCountEquals(0)
        }
        fun screenshot(suffix: String): ImageBitmap {
            val bitmap = onNodeWithTag("host").captureToImage()
            Files.write(output.resolve("$kind-$suffix.png"), encodeImage(bitmap, ImageFormat.Png).getOrThrow().bytes)
            return bitmap
        }
        fun assertInsidePage() {
            onAllNodesWithTag("plugin-overlay-layer").assertCountEquals(1)
            onAllNodesWithTag("plugin-overlay-surface").assertCountEquals(1)
            onAllNodes(isDialog()).assertCountEquals(0)
            onAllNodes(isPopup()).assertCountEquals(0)
            val page = onNodeWithTag("plugin-region").getUnclippedBoundsInRoot()
            val layer = onNodeWithTag("plugin-overlay-layer").getUnclippedBoundsInRoot()
            assertEquals(page, layer, "$kind layer must cover exactly the plugin page")
            val surface = onNodeWithTag("plugin-overlay-surface").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(surface.left >= page.left && surface.top >= page.top && surface.right <= page.right && surface.bottom <= page.bottom,
                "$kind surface must be fully inside the plugin page: $surface within $page")
            assertTrue(surface.right > surface.left && surface.bottom > surface.top, "$kind must render a nonempty surface")
            assertHostPixelsUnchanged(baseline, screenshot("open"))
            val clicks = sidebarClicks
            onNodeWithTag("host-sidebar").performTouchInput { click(Offset(110f, 350f)) }
            runOnIdle { assertEquals(clicks + 1, sidebarClicks, "$kind must leave the sidebar interactive") }
            val barClicks = topBarClicks
            onNodeWithTag("host-topbar").performTouchInput { click(Offset(390f, 30f)) }
            runOnIdle { assertEquals(barClicks + 1, topBarClicks, "$kind must leave the top bar interactive") }
        }
        kinds.forEach { next ->
            runOnIdle { kind = next; present = true; open = true }
            show()
            assertInsidePage()
            if (kind == "tooltip") {
                val count = events.count { it.handlerId == "underlay" }
                val underlay = onNodeWithText("页面底层按钮").fetchSemanticsNode().boundsInRoot.center
                onNodeWithTag("host").performTouchInput { click(underlay) }
                runOnIdle { assertEquals(count + 1, events.count { it.handlerId == "underlay" }, "Tooltip must leave the page interactive") }
            }
            if (kind != "tooltip") {
                val underlay = onNodeWithText("页面底层按钮").fetchSemanticsNode().boundsInRoot.center
                val oldCount = events.count { it.handlerId == "underlay" }
                onNodeWithTag("host").performTouchInput { click(underlay) }
                runOnIdle { assertEquals(oldCount, events.count { it.handlerId == "underlay" }, "$kind backdrop must intercept page clicks") }
                // Backdrop dismissal and keyboard dismissal exercise separate openings.
                if (kind !in setOf("modal", "drawer")) assertClosed()
                show()
                onNodeWithTag("plugin-overlay-layer").performSemanticsAction(SemanticsActions.RequestFocus)
            } else {
                onNodeWithText("提示锚点").performSemanticsAction(SemanticsActions.RequestFocus)
            }
            onNodeWithTag("host").performKeyInput { pressKey(Key.Escape) }
            assertClosed()
            show()
            when {
                kind == "modal" -> onNodeWithText(AppStrings.ui_close, substring = false).performClick()
                kind == "drawer" -> onNodeWithContentDescription(AppStrings.ui_close).performClick()
                kind == "popconfirm" || kind in pickerKinds -> onNodeWithText(AppStrings.ui_cancel, substring = false).performClick()
                kind == "tooltip" -> onNodeWithTag("host").performMouseInput { moveTo(Offset(110f, 350f)) }
                else -> onNodeWithTag("host").performTouchInput { click(Offset(250f, 350f)) }
            }
            assertClosed()
            show()
            runOnIdle { present = false }
            assertClosed()
            assertHostPixelsUnchanged(baseline, screenshot("removed"))
            val oldCount = events.count { it.handlerId == "underlay" }
            onNodeWithText("页面底层按钮").performTouchInput { click() }
            runOnIdle { assertEquals(oldCount + 1, events.count { it.handlerId == "underlay" }, "$kind removal must release page input") }
        }
    }

    private fun overlay(kind: String, open: Boolean): JsonObject = buildJsonObject {
        put("type", kind)
        put("key", "overlay-$kind")
        if (kind in controlledKinds) { put("open", open); put("onClose", "close") }
        if (kind in setOf("modal", "drawer")) {
            put("title", "页面内 $kind")
            put("dismissOnBackdrop", false)
            putJsonArray("children") { add(text("$kind 内容")) }
        } else {
            putJsonObject("sx") { put("marginLeft", 600); put("marginTop", 548); put("width", 164) }
            when (kind) {
                "popover" -> putJsonArray("children") { add(anchor("打开浮层")); add(text("浮层内容")) }
                "popconfirm" -> {
                    put("text", "确认页面内操作")
                    put("onConfirm", "confirm")
                    putJsonArray("children") { add(anchor("确认锚点")) }
                }
                "tooltip" -> {
                    put("text", "插件提示")
                    putJsonArray("children") { add(anchor("提示锚点")) }
                }
                "select", "dropdown" -> {
                    put(if (kind == "select") "label" else "text", "打开 $kind")
                    put("value", "first")
                    put("onChange", "selection")
                    putJsonArray("options") {
                        add(buildJsonObject { put("value", "first"); put("label", "选项一") })
                        add(buildJsonObject { put("value", "second"); put("label", "选项二") })
                    }
                }
                else -> {
                    put("label", "打开 $kind")
                    put("onChange", "date")
                    if (kind == "dateRangePicker") putJsonObject("value") { put("start", "2026-10-01"); put("end", "2026-10-05") }
                    else put("value", if (kind == "timePicker") "13:45" else "2026-10-02")
                }
            }
        }
    }

    private fun text(value: String): JsonObject = buildJsonObject { put("type", "text"); put("text", value) }

    private fun anchor(value: String): JsonObject = buildJsonObject {
        put("type", "button"); put("text", value)
        putJsonObject("sx") { put("width", 164); put("height", 48) }
    }

    private fun parse(value: JsonObject): PluginUiNode = validatePluginUiTree(value, emptySet()).copy(generation = 1)

    private fun assertHostPixelsUnchanged(before: ImageBitmap, after: ImageBitmap) {
        assertEquals(1000, after.width)
        assertEquals(700, after.height)
        val initial = before.toPixelMap()
        val rendered = after.toPixelMap()
        var changed = 0
        for (y in 0 until rendered.height) for (x in 0 until rendered.width) {
            if ((x < 220 || y < 60) && rendered[x, y] != initial[x, y]) changed++
        }
        assertEquals(0, changed, "Plugin overlays must not draw on the host sidebar or top bar")
    }

    private companion object {
        val controlledKinds = setOf("modal", "drawer", "popover", "popconfirm")
        val pickerKinds = setOf("datePicker", "timePicker", "dateRangePicker")
    }
}
