package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginWidgetDefaultsTest {
    @Test
    fun boundedOverlayContentKeepsExpandedChildrenUsable() = runComposeUiTest {
        var overlay by mutableStateOf("modal")
        fun tree() = parse("""{
            "type":"$overlay","key":"overlay","title":"Overlay layout","open":true,"onClose":"close",
            "sx":{"height":240},"children":[{
                "type":"column","key":"body","children":[
                    {"type":"text","text":"Fixed region"},
                    {"type":"expanded","key":"flexible","children":[{"type":"text","text":"Flexible region"}]}
                ]
            }]
        }""")
        setContent {
            MaterialTheme {
                Box(Modifier.size(600.dp, 540.dp)) { PluginUiRenderer(tree(), emptyMap(), {}) }
            }
        }
        onNodeWithText("Fixed region").assertIsDisplayed()
        onNodeWithText("Flexible region").assertIsDisplayed()
        onAllNodesWithText("Expanded requires a bounded main axis", substring = true).assertCountEquals(0)
        runOnIdle { overlay = "drawer" }
        onNodeWithText("Fixed region").assertIsDisplayed()
        onNodeWithText("Flexible region").assertIsDisplayed()
        onAllNodesWithText("Expanded requires a bounded main axis", substring = true).assertCountEquals(0)
    }

    @Test
    fun disabledCollapseItemsNeverEmitChanges() = runComposeUiTest {
        val tree = parse("""{
            "type":"collapse","key":"sections","value":[],"onChange":"change",
            "items":[{"value":"locked","label":"Locked section","disabled":true},{"value":"active","label":"Active section"}],
            "children":[
                {"type":"container","key":"locked","children":[{"type":"text","text":"Locked body"}]},
                {"type":"container","key":"active","children":[{"type":"text","text":"Active body"}]}
            ]
        }""")
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(400.dp, 300.dp)) { PluginUiRenderer(tree, emptyMap(), events::add) }
            }
        }
        onNodeWithText("Locked section").assertIsNotEnabled().performClick()
        onNodeWithText("Locked body").assertDoesNotExist()
        runOnIdle { assertTrue(events.isEmpty()) }
        onNodeWithText("Active section").performClick()
        runOnIdle {
            assertEquals("change", events.single().handlerId)
            assertEquals(listOf("active"), events.single().value.jsonArray.map { it.jsonPrimitive.content })
        }
    }

    @Test
    fun explicitTextColorsSurviveSelectionAndTableSorting() = runComposeUiTest {
        val tree = parse("""{
            "type":"column","key":"root","gap":16,"children":[
                {"type":"menu","key":"menu","value":"selected","sx":{"color":"#0000ff"},
                 "items":[{"value":"selected","label":"Colored selection"}]},
                {"type":"table","key":"table","sx":{"height":220,"color":"#0000ff"},
                 "columns":[{"key":"value","title":"Colored column","sortable":true,"width":240}],
                 "state":{"page":1,"pageSize":10,"selectedKeys":[],"filters":{},"sort":{"key":"value","direction":"asc"}},
                 "total":1,"children":[{"type":"tableRow","key":"row","rowKey":"a","children":[
                    {"type":"tableCell","key":"cell","children":[{"type":"text","text":"Value"}]}
                 ]}]}
            ]
        }""")
        setContent {
            MaterialTheme {
                Box(Modifier.size(600.dp, 540.dp)) { PluginUiRenderer(tree, emptyMap(), {}) }
            }
        }
        assertBlueText(onNodeWithText("Colored selection").captureToImage())
        assertBlueText(onNodeWithText("Colored column").captureToImage())
    }

    private fun parse(source: String): PluginUiNode =
        validatePluginUiTree(Json.parseToJsonElement(source), emptySet()).copy(generation = 1)

    private fun assertBlueText(image: ImageBitmap) {
        val pixels = image.toPixelMap()
        val bluePixels = (0 until pixels.height).sumOf { y ->
            (0 until pixels.width).count { x ->
                val pixel = pixels[x, y]
                pixel.blue > .85f && pixel.red < .25f && pixel.green < .25f
            }
        }
        assertTrue(bluePixels >= 3, "Explicit blue text must remain visible")
    }
}
