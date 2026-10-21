package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginLazyWindowReuseTest {
    private class ModifierReads(private val values: List<JsonElement>) : AbstractList<JsonElement>() {
        var reads = 0
        override val size: Int get() = values.size
        override fun get(index: Int): JsonElement = values[index].also { reads++ }
    }

    @Test
    fun overlappingWindowItemsSkipModifierDerivationAndChangedItemUsesLatestContentAndHandler() {
        for (grid in listOf(false, true)) runComposeUiTest {
            val modifiers = List(96) { index -> ModifierReads(listOf(
                buildJsonObject { put("op", "height"); put("value", 48) },
                buildJsonObject {
                    put("op", "semantics")
                    putJsonObject("value") { put("testTag", "cell-$index") }
                },
            )) }
            val items = List(96) { index -> validatePluginUiTree(buildJsonObject {
                put("type", "ListItem"); put("key", "row-$index"); put("onClick", "click-$index")
                put("modifier", JsonArray(modifiers[index]))
                putJsonObject("slots") {
                    putJsonObject("headlineContent") {
                        put("type", "Text"); put("key", "headline-$index"); put("text", "Row $index")
                    }
                }
            }, emptySet()) }
            val base = validatePluginUiTree(buildJsonObject {
                put("type", if (grid) "LazyVerticalGrid" else "LazyColumn")
                put("key", "window"); put("itemCount", 5000); put("firstItemIndex", 0)
                put("estimatedItemSize", 48); put("onRangeChange", "range")
                if (grid) put("columns", 2)
                put("children", JsonArray(listOf(buildJsonObject { put("type", "Spacer") })))
            }, emptySet())
            fun frame(first: Int, changed: PluginUiNode? = null): PluginUiNode {
                val children = (first until first + 64).map { index ->
                    changed?.takeIf { it.text("key") == "row-$index" } ?: items[index]
                }
                return base.copy(
                    properties = JsonObject(base.properties + ("firstItemIndex" to JsonPrimitive(first))),
                    children = children,
                    stateKeys = children.flatMapTo(mutableSetOf("window")) { requireNotNull(it.stateKeys) },
                    generation = 1,
                )
            }
            val current = mutableStateOf(frame(0), referentialEqualityPolicy())
            val view = PluginViewState().apply {
                if (grid) grids["window"] = LazyGridState(32) else lists["window"] = LazyListState(32)
            }
            val clicks = mutableListOf<String>()
            modifiers.forEach { it.reads = 0 }
            setContent { MaterialTheme { Box(Modifier.requiredSize(320.dp, 144.dp)) {
                PluginUiRenderer(current.value, emptyMap(), onEvent = {
                    if (it.eventName == "onClick") clicks += it.handlerId
                }, viewState = view)
            } } }
            waitForIdle()
            val visible = runOnIdle {
                val indices = if (grid) view.grids.getValue("window").layoutInfo.visibleItemsInfo.map { it.index }
                    else view.lists.getValue("window").layoutInfo.visibleItemsInfo.map { it.index }
                assertTrue(indices.isNotEmpty() && indices.all { it in 32 until 64 })
                assertTrue(indices.all { modifiers[it].reads > 0 }, "The counters must observe initial modifier derivation")
                modifiers.forEach { it.reads = 0 }
                current.value = frame(16)
                indices
            }
            waitForIdle()
            runOnIdle {
                assertTrue(visible.all { modifiers[it].reads == 0 }, "Canonical overlap must skip modifier derivation")
                println("PLUGIN_LAZY_REUSE:grid=$grid:overlap=${visible.size}:modifierReads=0")
            }
            val changedIndex = visible.first()
            onNodeWithTag("cell-$changedIndex").assertIsDisplayed().performClick()
            runOnIdle {
                val original = items[changedIndex]
                val headline = original.slots.getValue("headlineContent")
                val changed = original.copy(
                    properties = JsonObject(original.properties + ("onClick" to JsonPrimitive("latest-click"))),
                    slots = original.slots + ("headlineContent" to headline.copy(
                        properties = JsonObject(headline.properties + ("text" to JsonPrimitive("Updated row"))),
                    )),
                )
                modifiers.forEach { it.reads = 0 }
                current.value = frame(16, changed)
            }
            onNodeWithText("Updated row").assertIsDisplayed()
            onNodeWithTag("cell-$changedIndex").performClick()
            runOnIdle {
                assertTrue(modifiers[changedIndex].reads > 0)
                assertTrue(visible.filter { it != changedIndex }.all { modifiers[it].reads == 0 })
                assertEquals(listOf("click-$changedIndex", "latest-click"), clicks)
                println("PLUGIN_LAZY_REUSE:grid=$grid:changed=$changedIndex:modifierReads=${modifiers[changedIndex].reads}:latestHandler=${clicks.last()}")
            }
        }
    }
}
