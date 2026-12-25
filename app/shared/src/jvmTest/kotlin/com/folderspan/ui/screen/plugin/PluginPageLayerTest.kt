package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlin.test.*
import kotlinx.serialization.json.*
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class PluginPageLayerTest {
    private fun text(value: String) = """{"type":"Text","props":{"text":"$value"}}"""

    private val body = text("浮层内容")
    private val confirm =
        """{"type":"TextButton","props":{"onClick":"confirm"},"slots":{"content":${text("确定")}}}"""

    private fun controller(kind: String, initial: String) =
        """"controller":{"kind":"$kind","initial":$initial,"commands":[]},"onStateChange":"state""""

    private fun descriptor(type: String): String =
        when (type) {
            "AlertDialog" ->
                """{"type":"AlertDialog","props":{"onDismissRequest":"dismiss"},"slots":{"text":$body,"confirmButton":$confirm}}"""
            "BasicAlertDialog" ->
                """{"type":"BasicAlertDialog","props":{"onDismissRequest":"dismiss"},"slots":{"content":{"type":"Text","text":"浮层内容","modifier":[{"op":"fillMaxWidth","fraction":1}]}}}"""
            "DatePickerDialog" ->
                """{"type":"DatePickerDialog","props":{"onDismissRequest":"dismiss"},"slots":{"content":$body,"confirmButton":$confirm}}"""
            "TimePickerDialog" ->
                """{"type":"TimePickerDialog","props":{"onDismissRequest":"dismiss"},"slots":{"title":${text("时间")},"content":$body,"confirmButton":$confirm}}"""
            "ModalBottomSheet",
            "ModalSideSheet" ->
                """{"type":"$type","props":{${controller("sheet", """{"value":"expanded"}""")},"onDismissRequest":"dismiss"},"slots":{"content":$body}}"""
            "ModalWideNavigationRail" ->
                """{"type":"$type","props":{"expanded":true,"onDismissRequest":"dismiss"},"children":[{"type":"WideNavigationRailItem","selected":false,"onClick":"item","slots":{"icon":${text("图标")},"label":$body}}]}"""
            "TooltipBox" ->
                """{"type":"TooltipBox","props":{${controller("tooltip", """{"visible":true}""")},"isPersistent":true},"slots":{"content":${text("锚点")},"tooltip":{"type":"RichTooltip","slots":{"content":$body,"action":$confirm}}}}"""
            "DropdownMenu" ->
                """{"type":"DropdownMenu","props":{"expanded":true,"onDismissRequest":"dismiss","offset":{"x":9999,"y":9999}},"slots":{"anchor":${text("锚点")}},"children":[{"type":"DropdownMenuItem","props":{"onClick":"item"},"slots":{"text":$body}}]}"""
            "ExposedDropdownMenuBox" ->
                """{"type":"$type","props":{"expanded":true,"onExpandedChange":"expanded","anchorType":"primaryNotEditable"},"slots":{"anchor":{"type":"OutlinedTextField","props":{"value":"锚点","readOnly":true}}},"children":[{"type":"DropdownMenuItem","props":{"onClick":"item"},"slots":{"text":$body}}]}"""
            else ->
                """{"type":"$type","props":{${controller("search", """{"expanded":true}""")},"query":"","onQueryChange":"query","onSearch":"search"},"slots":{"content":$body}}"""
        }

    private fun flat(value: JsonElement): JsonElement =
        when (value) {
            is JsonArray -> JsonArray(value.map(::flat))
            is JsonObject ->
                JsonObject(
                    (value - "props" + (value["props"] as? JsonObject).orEmpty()).mapValues {
                        flat(it.value)
                    }
                )
            else -> value
        }

    @Test
    fun everyModalAndPopupStaysInPageAndLeavesHostControlsUsableAfterResize() {
        for (type in
            listOf(
                "AlertDialog",
                "BasicAlertDialog",
                "DatePickerDialog",
                "TimePickerDialog",
                "ModalBottomSheet",
                "ModalSideSheet",
                "ModalWideNavigationRail",
                "TooltipBox",
                "DropdownMenu",
                "ExposedDropdownMenuBox",
                "SearchBar",
                "DockedSearchBar",
                "TopSearchBar",
                "ExpandedFullScreenSearchBar",
                "ExpandedFullScreenContainedSearchBar",
                "ExpandedDockedSearchBar",
                "ExpandedDockedSearchBarWithGap",
            )) {
            runDesktopComposeUiTest(width = 800, height = 700) {
                val node =
                    validatePluginUiTree(
                            if (type == "SearchBar" || type == "DockedSearchBar")
                                buildJsonObject {
                                    put("type", "LazyColumn")
                                    put(
                                        "children",
                                        JsonArray(
                                            listOf(flat(Json.parseToJsonElement(descriptor(type))))
                                        ),
                                    )
                                }
                            else flat(Json.parseToJsonElement(descriptor(type))),
                            emptySet(),
                        )
                        .copy(generation = 1)
                var width by mutableStateOf(340)
                var height by mutableStateOf(420)
                var hostClicks = 0
                val overlays = PluginOverlayHost()
                setContent {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize()) {
                            Button(
                                { hostClicks++ },
                                Modifier.align(Alignment.TopStart).testTag("host"),
                            ) {
                                Text("宿主操作")
                            }
                            Box(
                                Modifier.offset(120.dp, 100.dp)
                                    .size(width.dp, height.dp)
                                    .testTag("page")
                            ) {
                                PluginUiRenderer(node, emptyMap(), {}, overlays = overlays)
                            }
                        }
                    }
                }
                fun verify() {
                    waitForIdle()
                    assertEquals(
                        1,
                        onAllNodes(isRoot()).fetchSemanticsNodes().size,
                        "$type must not create a separate window",
                    )
                    val page = onNodeWithTag("page").getUnclippedBoundsInRoot()
                    val content = onNodeWithText("浮层内容")
                    if (type == "BasicAlertDialog") {
                        val field = content.getUnclippedBoundsInRoot()
                        assertEquals(page.left + 16.dp, field.left)
                        assertEquals(page.right - 16.dp, field.right)
                    }
                    val bounds = content.getBoundsInRoot()
                    assertTrue(
                        bounds.left >= page.left &&
                            bounds.top >= page.top &&
                            bounds.right <= page.right &&
                            bounds.bottom <= page.bottom,
                        "$type: $bounds outside $page",
                    )
                    onNodeWithTag("host").performClick()
                }
                verify()
                runOnIdle {
                    width = 240
                    height = 300
                }
                verify()
                runOnIdle { assertEquals(2, hostClicks) }
            }
        }
    }

    @Test
    fun searchUsesOneVisibleInputAndKeepsItsQueryAcrossDismissal() {
        for (type in listOf(
            "SearchBar",
            "DockedSearchBar",
            "TopSearchBar",
            "ExpandedFullScreenSearchBar",
            "ExpandedFullScreenContainedSearchBar",
            "ExpandedDockedSearchBar",
            "ExpandedDockedSearchBarWithGap",
        )) {
            runDesktopComposeUiTest(width = 500, height = 560) {
                val source = descriptor(type).replace("\"expanded\":true", "\"expanded\":false")
                val search = flat(Json.parseToJsonElement(source))
                val node = validatePluginUiTree(
                    buildJsonObject {
                        put("type", "LazyColumn")
                        put("children", JsonArray(listOf(flat(Json.parseToJsonElement(text("组件标题"))), search)))
                    },
                    emptySet(),
                ).copy(generation = 1)
                val events = mutableListOf<PluginNodeEvent>()
                val overlays = PluginOverlayHost()
                setContent {
                    MaterialTheme {
                        Box(Modifier.padding(24.dp).fillMaxSize()) {
                            PluginUiRenderer(node, emptyMap(), events::add, overlays = overlays)
                        }
                    }
                }
                val field = onNode(hasSetTextAction())
                val collapsedBounds = field.getBoundsInRoot()
                field.performMouseInput { click() }
                try {
                    waitUntilAtLeastOneExists(hasText("浮层内容"), timeoutMillis = 2000)
                } catch (failure: ComposeTimeoutException) {
                    throw AssertionError("$type: events=$events, layers=${overlays.layers.size}, entries=${overlays.entries.size}\n${onRoot().printToString()}", failure)
                }
                onNodeWithText("浮层内容").assertIsDisplayed()
                field.assertIsFocused()
                assertEquals(1, onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size, type)
                if (type.contains("Docked")) {
                    val expandedBounds = field.getBoundsInRoot()
                    assertEquals(collapsedBounds.left, expandedBounds.left, type)
                    assertEquals(collapsedBounds.top, expandedBounds.top, type)
                    assertEquals(collapsedBounds.right, expandedBounds.right, type)
                }
                field.performTextInput("report")
                field.performImeAction()
                runOnIdle {
                    assertEquals(listOf(JsonPrimitive("report")), events.filter { it.handlerId == "query" }.map { it.value }, type)
                    assertEquals(JsonPrimitive("report"), events.last { it.handlerId == "search" }.value, type)
                }
                onNodeWithContentDescription(AppStrings.ui_cancel_search).performClick()
                try {
                    waitUntilDoesNotExist(hasContentDescription(AppStrings.ui_cancel_search), timeoutMillis = 2000)
                } catch (failure: ComposeTimeoutException) {
                    throw AssertionError("$type did not close: events=$events, layers=${overlays.layers.size}, entries=${overlays.entries.size}", failure)
                }
                onNodeWithText("浮层内容").assertDoesNotExist()
                field.assertTextContains("report")
                if (type == "TopSearchBar") {
                    field.performSemanticsAction(SemanticsActions.RequestFocus)
                    field.performKeyInput { pressKey(Key.DirectionDown) }
                } else {
                    field.performSemanticsAction(SemanticsActions.OnClick)
                }
                waitUntilAtLeastOneExists(hasText("浮层内容"), timeoutMillis = 2000)
                field.assertIsFocused().assertTextContains("report").performKeyInput { pressKey(Key.Escape) }
                waitUntilDoesNotExist(hasContentDescription(AppStrings.ui_cancel_search), timeoutMillis = 2000)
                onNodeWithText("浮层内容").assertDoesNotExist()
                field.assertTextContains("report")
            }
        }
    }

    @Test
    fun buttonGroupOverflowListsOnlyHiddenItemsInsideThePage() =
        runDesktopComposeUiTest(width = 800, height = 600) {
            val entries =
                listOf("一", "二", "三", "四", "五", "六").joinToString(",") {
                    """{"type":"ButtonGroupItem","label":"$it","onClick":"$it"}"""
                }
            val node =
                validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"ButtonGroup","children":[$entries],"slots":{"overflowIndicator":{"type":"Text","text":"更多"}}}"""
                    ),
                    emptySet(),
                )
            val events = mutableListOf<PluginNodeEvent>()
            setContent {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.offset(120.dp, 100.dp).size(180.dp, 320.dp).testTag("page")) {
                            PluginUiRenderer(node, emptyMap(), events::add)
                        }
                    }
                }
            }
            onNodeWithText("一").assertIsDisplayed()
            onNodeWithText("更多").performClick()
            val lastItem =
                onNode(
                    hasText("六") and
                        SemanticsMatcher("已放置") {
                            it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0
                        }
                )
            lastItem.assertIsDisplayed()
            assertEquals(1, onAllNodes(isRoot()).fetchSemanticsNodes().size)
            onNodeWithText("一").assertDoesNotExist()
            assertEquals(
                1,
                onAllNodesWithText("一", useUnmergedTree = true).fetchSemanticsNodes().size,
                "The visible first button must not be repeated in the menu",
            )
            val page = onNodeWithTag("page").getUnclippedBoundsInRoot()
            val menu = lastItem.getBoundsInRoot()
            assertTrue(
                menu.left >= page.left &&
                    menu.top >= page.top &&
                    menu.right <= page.right &&
                    menu.bottom <= page.bottom
            )
            lastItem.performClick()
            runOnIdle { assertEquals("六", events.last().handlerId) }
        }

    @Test
    fun nestedLayersDismissInOrderAndDisposeWithTheirPage() = runDesktopComposeUiTest {
        val host = PluginOverlayHost()
        var present by mutableStateOf(true)
        val node =
            validatePluginUiTree(
                flat(
                    Json.parseToJsonElement(
                        """{"type":"BasicAlertDialog","props":{"key":"outer","onDismissRequest":"outer"},"slots":{"content":{"type":"BasicAlertDialog","props":{"key":"inner","onDismissRequest":"inner"},"slots":{"content":$body}}}}"""
                    )
                ),
                emptySet(),
            )
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                if (present) PluginUiRenderer(node, emptyMap(), events::add, overlays = host)
            }
        }
        runOnIdle {
            assertEquals(2, host.layers.size)
            assertTrue(host.dismissTop())
            assertEquals("inner", events.last().handlerId)
            present = false
        }
        runOnIdle {
            assertTrue(host.layers.isEmpty())
            assertFalse(host.dismissTop())
        }
    }

    @Test
    fun modalMenuKeepsForwardAndBackwardTabInsideItsLayer() = runDesktopComposeUiTest {
        val host = PluginOverlayHost()
        setContent { MaterialTheme {
            Box(Modifier.size(400.dp).focusRequester(host.pageFocus).focusGroup().onGloballyPositioned { host.coordinates = it }) {
                Button({}, Modifier.testTag("background")) { Text("background") }
                PluginPageAnchoredLayer(host, remember { mutableStateOf(Rect(40f, 40f, 60f, 60f)) }, {}) {
                    Column {
                        Button({}, Modifier.testTag("first")) { Text("first") }
                        Button({}, Modifier.testTag("last")) { Text("last") }
                    }
                }
                PluginPageLayers(host)
            }
        } }
        onNodeWithTag("last").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("last").performKeyInput { pressKey(Key.Tab) }
        onNodeWithTag("last").assertIsFocused()
        onNodeWithTag("first").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag("first").performKeyInput {
            keyDown(Key.ShiftLeft); pressKey(Key.Tab); keyUp(Key.ShiftLeft)
        }
        onNodeWithTag("background").assertIsNotFocused()
        runOnIdle { assertEquals(1, host.layers.size) }
    }

    @Test
    fun nonModalLayerLeavesPageActionsAccessible() = runDesktopComposeUiTest {
        val host = PluginOverlayHost()
        setContent {
            Box {
                PluginPageLayers(host) {
                    Text("页面")
                    PluginPageLayer(host, modal = false) { Text("提示") }
                }
            }
        }
        onNodeWithText("提示").assertIsDisplayed()
        onNodeWithText("页面").assertIsDisplayed()
    }

    @Test
    fun pickerHidesPageActionsFromAccessibilityUntilDismissed() = runDesktopComposeUiTest {
        val page = text("页面上的小时")
        fun tree(children: String) = validatePluginUiTree(
            flat(Json.parseToJsonElement("""{"type":"Column","children":[$children]}""")),
            emptySet(),
        )
        val closed = tree(page)
        val opened = tree("$page,${descriptor("TimePickerDialog")}")
        var current by mutableStateOf(closed)
        setContent { MaterialTheme { PluginUiRenderer(current, emptyMap(), { current = closed }) } }
        onNodeWithText("页面上的小时").assertIsDisplayed()
        runOnIdle { current = opened }
        onNodeWithText("浮层内容").assertIsDisplayed()
        onNodeWithText("页面上的小时").assertDoesNotExist()
        onNodeWithText("确定").performClick()
        onNodeWithText("页面上的小时").assertIsDisplayed()
        runOnIdle { current = tree("$page,${descriptor("DatePickerDialog")}") }
        onNodeWithText("浮层内容").performKeyInput { pressKey(Key.Back) }
        onNodeWithText("页面上的小时").assertIsDisplayed()
    }

    @Test
    fun closingALowerModalBeforeTheTopStillRestoresPageFocus() = runDesktopComposeUiTest {
        val host = PluginOverlayHost()
        var lower by mutableStateOf(false)
        var upper by mutableStateOf(false)
        setContent { MaterialTheme {
            Box(Modifier.size(400.dp).focusRequester(host.pageFocus).focusGroup().onGloballyPositioned { host.coordinates = it }) {
                Button({}, Modifier.testTag("background")) { Text("background") }
                if (lower) PluginPageModal(host, {}) { Button({}, Modifier.testTag("lower")) { Text("lower") } }
                if (upper) PluginPageModal(host, {}) { Button({}, Modifier.testTag("upper")) { Text("upper") } }
                PluginPageLayers(host)
            }
        } }
        onNodeWithTag("background").performSemanticsAction(SemanticsActions.RequestFocus)
        runOnIdle { lower = true }; waitForIdle()
        onNodeWithTag("lower").performSemanticsAction(SemanticsActions.RequestFocus)
        runOnIdle { upper = true }; waitForIdle()
        onNodeWithTag("lower").assertDoesNotExist()
        onNodeWithTag("upper").assertIsDisplayed()
        runOnIdle { upper = false }; waitForIdle()
        onNodeWithTag("lower").assertIsFocused()
        runOnIdle { upper = true }; waitForIdle()
        runOnIdle { assertEquals(2, host.focusStack.size); lower = false }; waitForIdle()
        runOnIdle { assertEquals(1, host.focusStack.size); upper = false }; waitForIdle()
        onNodeWithTag("background").assertIsFocused()
        runOnIdle {
            assertTrue(host.focusStack.isEmpty())
            assertTrue(host.layers.isEmpty())
            assertNull(host.focusRestoreTarget)
        }
    }

    @Test
    fun alertDialogAndPageLayersProvideBoundedConstraintsToScrollableChildren() {
        val hScroll = """[{"op":"fillMaxWidth","fraction":1},{"op":"horizontalScroll"}]"""
        val vScroll = """[{"op":"fillMaxWidth","fraction":1},{"op":"height","value":120},{"op":"verticalScroll"}]"""
        for (dialogJson in listOf(
            """{
              "type":"AlertDialog",
              "props":{"key":"workspace-dialog","onDismissRequest":"dismiss"},
              "slots":{
                "title":${text("管理工作目录")},
                "text":{
                  "type":"Column",
                  "children":[
                    {
                      "type":"Row",
                      "props":{"key":"dialog-tools","modifier":$hScroll},
                      "children":[${text("添加文件夹")},${text("清空选择")}]
                    },
                    {
                      "type":"LazyRow",
                      "props":{"key":"dialog-lazy-row"},
                      "children":[${text("懒加载行项")}]
                    },
                    {
                      "type":"Column",
                      "props":{"key":"dialog-vscroll","modifier":$vScroll},
                      "children":[${text("垂直滚动区")}]
                    }
                  ]
                },
                "confirmButton":$confirm
              }
            }""",
            """{
              "type":"TimePickerDialog",
              "props":{"key":"time-dialog","onDismissRequest":"dismiss"},
              "slots":{
                "title":${text("选择时间")},
                "content":{
                  "type":"Column",
                  "children":[
                    {
                      "type":"Row",
                      "props":{"key":"time-tools","modifier":$hScroll},
                      "children":[${text("添加文件夹")}]
                    },
                    {
                      "type":"LazyColumn",
                      "props":{"key":"time-list"},
                      "children":[${text("懒加载行项")}]
                    }
                  ]
                },
                "confirmButton":$confirm
              }
            }""",
        )) {
            runDesktopComposeUiTest(width = 960, height = 680) {
                val node = validatePluginUiTree(flat(Json.parseToJsonElement(dialogJson)), emptySet()).copy(generation = 1)
                setContent {
                    MaterialTheme {
                        PluginUiRenderer(node, emptyMap(), {})
                    }
                }
                waitForIdle()
                onNodeWithText("添加文件夹").assertIsDisplayed()
                onNodeWithText("懒加载行项").assertIsDisplayed()
            }
        }
    }

    @Test
    fun alertDialogUpdatesContentAndActionHandlersWhileOpen() = runDesktopComposeUiTest(width = 960, height = 680) {
        fun buildDialog(generation: Long, statusText: String, enabled: Boolean, handler: String) =
            validatePluginUiTree(
                flat(
                    Json.parseToJsonElement(
                        """{
                          "type":"AlertDialog",
                          "props":{"key":"workspace-dialog","onDismissRequest":"dismiss"},
                          "slots":{
                            "title":${text("工作区目录")},
                            "text":{
                              "type":"Column",
                              "children":[
                                ${text(statusText)},
                                {
                                  "type":"TextButton",
                                  "props":{"key":"add-btn","enabled":$enabled,"onClick":"$handler"},
                                  "slots":{"content":${text("添加目录")}}
                                }
                              ]
                            },
                            "confirmButton":$confirm
                          }
                        }"""
                    )
                ),
                emptySet(),
            ).copy(generation = generation)

        val clicked = mutableListOf<Pair<Long, String>>()
        var current by mutableStateOf(buildDialog(1, "尚未授权目录", false, "noop"))
        setContent {
            MaterialTheme {
                PluginUiRenderer(current, emptyMap(), { event -> clicked += event.generation to event.handlerId })
            }
        }
        waitForIdle()
        onNodeWithText("尚未授权目录").assertIsDisplayed()
        onNodeWithText("添加目录").assertIsNotEnabled()

        runOnIdle {
            current = buildDialog(2, "目录授权已通过，请再点一次选择具体文件夹。", true, "pick-second")
        }
        waitForIdle()
        onNodeWithText("目录授权已通过，请再点一次选择具体文件夹。").assertIsDisplayed()
        onNodeWithText("添加目录").assertIsEnabled().performClick()
        runOnIdle {
            assertEquals(listOf(2L to "pick-second"), clicked)
        }
    }
}
