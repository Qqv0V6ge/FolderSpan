package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PLUGIN_UI_MAX_NODES
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginLazyListTest : PlatformUiTest() {
    @Test
    fun visibleItemsTakePriorityOverWindowOverscan() {
        assertEquals(0 to 336, pluginLazyWindowRange(5000, 0, 319))
        assertEquals(100 to 2099, pluginLazyWindowRange(5000, 100, 2098))
        assertEquals(100 to 2100, pluginLazyWindowRange(5000, 100, 2099))
        assertEquals(100 to 2101, pluginLazyWindowRange(5000, 100, 2100))
        assertEquals(0 to 0, pluginLazyWindowRange(0, 0, 0))
        assertEquals(4960 to 5000, pluginLazyWindowRange(5000, 4976, 4999))
        for (first in listOf(0, 1, 16, 97, 2048)) {
            for (count in listOf(1, 64, 320, PLUGIN_UI_MAX_NODES - 2, PLUGIN_UI_MAX_NODES - 1)) {
                val last = first + count - 1
                val (start, end) = pluginLazyWindowRange(10000, first, last)
                assertTrue(start <= first && end > last)
                assertTrue(end - start <= PLUGIN_UI_MAX_NODES - 1)
            }
        }
    }

    @Test
    fun denseListsAndGridsLoadEveryVisibleItemInBothDirections() {
        println("UI_TEST_OUTER_BEGIN:dense")
        for (grid in listOf(true, false)) for (horizontal in listOf(false, true)) runComposeUiTest {
            println("UI_TEST_INNER_BEGIN:dense:grid=$grid:horizontal=$horizontal")
            val extent = if (grid) 16 else 1
            fun tree(start: Int, end: Int) = validatePluginUiTree(buildJsonObject {
                put("type", when {
                    grid && horizontal -> "LazyHorizontalGrid"
                    grid -> "LazyVerticalGrid"
                    horizontal -> "LazyRow"
                    else -> "LazyColumn"
                })
                put("key", "dense"); put("itemCount", 5000); put("firstItemIndex", start)
                put("estimatedItemSize", extent); put("onRangeChange", "range")
                if (grid) put(if (horizontal) "rows" else "columns", 8)
                putJsonArray("children") {
                    for (index in start until end) add(buildJsonObject {
                        put("type", "Spacer"); put("key", "cell-$index")
                        putJsonArray("modifier") {
                            add(buildJsonObject { put("op", if (horizontal) "width" else "height"); put("value", extent) })
                        }
                    })
                }
            }, emptySet()).copy(generation = 1)
            val current = mutableStateOf(tree(0, 64))
            val requests = mutableListOf<Pair<Int, Int>>()
            val view = PluginViewState()
            setContent { MaterialTheme {
                Box(Modifier.requiredSize(if (horizontal) 640.dp else 480.dp, if (horizontal) 480.dp else 640.dp)) {
                    PluginUiRenderer(current.value, emptyMap(), onEvent = { event ->
                        if (event.eventName == "onRangeChange") {
                            val range = event.value.jsonObject
                            val start = range.getValue("start").jsonPrimitive.int
                            val end = range.getValue("end").jsonPrimitive.int
                            requests += start to end
                            current.value = tree(start, end)
                        }
                    }, viewState = view)
                }
            } }
            waitForIdle()
            runOnIdle {
                val visible = if (grid) view.grids.getValue("dense").layoutInfo.visibleItemsInfo.map { it.index }
                    else view.lists.getValue("dense").layoutInfo.visibleItemsInfo.map { it.index }
                val start = current.value.integer("firstItemIndex")
                // Compose rounds each cell to physical pixels before filling the viewport.
                val expected = with(density) {
                    val cell = extent.dp.roundToPx()
                    (640.dp.roundToPx() + cell - 1) / cell * if (grid) 8 else 1
                }
                assertEquals(expected, visible.size)
                assertTrue(visible.all { it in start until start + current.value.children.size })
                assertEquals(1, requests.size)
                println("UI_TEST_ASSERTIONS:dense:grid=$grid:horizontal=$horizontal:visible=${visible.size}:loaded=${current.value.children.size}:requests=${requests.size}")
            }
            waitForIdle()
            runOnIdle { assertEquals(1, requests.size) }
            println("UI_TEST_INNER_COMPLETE:dense:grid=$grid:horizontal=$horizontal")
        }
        println("UI_TEST_OUTER_COMPLETE:dense")
    }

    @Test
    fun nativeListsScrollAcrossFiveThousandItemsUsingOnlyRequestedWindows() {
        println("UI_TEST_OUTER_BEGIN:window-list")
        for (horizontal in listOf(false, true)) for (reverse in listOf(false, true)) runComposeUiTest {
            println("UI_TEST_INNER_BEGIN:window-list:horizontal=$horizontal:reverse=$reverse")
            fun tree(start: Int, end: Int) = validatePluginUiTree(buildJsonObject {
                put("type", if (horizontal) "LazyRow" else "LazyColumn")
                put("key", "list"); put("itemCount", 5000); put("firstItemIndex", start)
                put("estimatedItemSize", 56); put("onRangeChange", "range"); put("reverseLayout", reverse)
                putJsonArray("modifier") {
                    add(buildJsonObject { put("op", "fillMaxSize"); put("fraction", 1) })
                    add(buildJsonObject { put("op", "semantics"); putJsonObject("value") { put("testTag", "large-list") } })
                }
                putJsonArray("children") {
                    for (index in start until end) add(buildJsonObject {
                        put("type", "ListItem"); put("key", "row-$index"); put("onClick", "click-$index")
                        putJsonArray("modifier") {
                            add(buildJsonObject { put("op", if (horizontal) "width" else "height"); put("value", 56) })
                        }
                        putJsonObject("slots") {
                            putJsonObject("headlineContent") { put("type", "Text"); put("text", "Row $index") }
                        }
                    })
                }
            }, emptySet()).copy(generation = 1)
            val current = mutableStateOf(tree(0, 64))
            val clicks = mutableListOf<String>()
            setContent {
                MaterialTheme {
                    Box(Modifier.size(420.dp, 500.dp)) {
                        PluginUiRenderer(current.value, emptyMap(), { event ->
                            if (event.eventName == "onRangeChange") {
                                val range = event.value.jsonObject
                                current.value = tree(range.getValue("start").jsonPrimitive.int, range.getValue("end").jsonPrimitive.int)
                            } else if (event.eventName == "onClick") clicks += event.handlerId
                        })
                    }
                }
            }
            onNodeWithText("Row 0").assertIsDisplayed()
            onNodeWithTag("large-list").performScrollToIndex(4999)
            onNodeWithText("Row 4999").assertIsDisplayed().performClick()
            runOnIdle {
                assertEquals(listOf("click-4999"), clicks)
                assertTrue(current.value.children.size <= 256)
                assertTrue(current.value.integer("firstItemIndex") > 4900)
                println("UI_TEST_ASSERTIONS:window-list:horizontal=$horizontal:reverse=$reverse:target=4999:first=${current.value.integer("firstItemIndex")}:loaded=${current.value.children.size}:click=${clicks.last()}")
            }
            onNodeWithTag("large-list").performScrollToIndex(0)
            onNodeWithText("Row 0").assertIsDisplayed().performClick()
            runOnIdle { assertEquals(listOf("click-4999", "click-0"), clicks) }
            println("UI_TEST_INNER_COMPLETE:window-list:horizontal=$horizontal:reverse=$reverse:roundTrip=4999->0")
        }
        println("UI_TEST_OUTER_COMPLETE:window-list")
    }
}
