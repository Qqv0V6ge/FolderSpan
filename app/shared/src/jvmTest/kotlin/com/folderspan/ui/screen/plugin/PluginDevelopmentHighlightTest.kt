package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginDevelopmentHighlightTest {
    @Test fun selectedButtonKeepsItsClickAndBoundsWhileStaleTreesLoseTheOutline() = runDesktopComposeUiTest(width = 320, height = 160) {
        val initial = validatePluginUiTree(Json.parseToJsonElement("""{
            "type":"Column","key":"root","children":[{
                "type":"Button","key":"selected","onClick":"click","modifier":[
                    {"op":"width","value":160},{"op":"height","value":48},
                    {"op":"semantics","value":{"testTag":"selected-button"}}
                ],"slots":{"content":{"type":"Text","key":"label","text":"Click"}}
            }]
        }"""), emptySet()).copy(generation = 1, renderSequence = 1)
        var tree by mutableStateOf(initial)
        var selection by mutableStateOf<JsonObject?>(buildJsonObject {
            put("pluginId", "org.example.highlight"); put("pageId", "main"); put("pageInstance", JsonNull)
            put("generation", 1); put("renderSequence", 1); put("nodeKey", "selected"); put("path", "0/0")
        })
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = Color.Gray, tertiary = Color.Blue)) {
            Box(Modifier.size(320.dp, 160.dp)) { PluginUiRenderer(tree, emptyMap(), events::add, highlight = selection) }
        } }
        val selected = onNodeWithTag("selected-button").captureToImage()
        assertTrue(selected.hasBlueOutline())
        onNodeWithTag("selected-button").performClick()
        runOnIdle { assertEquals("click", events.single().handlerId); assertEquals("selected", events.single().nodeKey) }
        runOnIdle { tree = initial.copy(generation = 2) }
        val stale = onNodeWithTag("selected-button").captureToImage()
        assertFalse(stale.hasBlueOutline())
        assertEquals(selected.width, stale.width); assertEquals(selected.height, stale.height)
        runOnIdle { tree = initial; selection = null }
        assertFalse(onNodeWithTag("selected-button").captureToImage().hasBlueOutline())
    }

    private fun ImageBitmap.hasBlueOutline(): Boolean {
        val pixels = toPixelMap()
        return (0 until width).any { pixels[it, 0] == Color.Blue } || (0 until height).any { pixels[0, it] == Color.Blue }
    }
}
