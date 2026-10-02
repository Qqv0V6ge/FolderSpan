package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginLayoutStyleTest {
    @Test
    fun responsivePercentWidthHonorsMaxWidthAndPaintsBackground() = runDesktopComposeUiTest(width = 1280, height = 240) {
        var width by mutableStateOf(340.dp)
        val tree = parse("""{
            "type":"column","key":"root","sx":{"width":"100%","height":160},"children":[{
                "type":"text","key":"responsive","text":"Responsive background",
                "sx":{"width":"100%","height":48,"backgroundColor":"#dbeafe","lg":{"maxWidth":960}}
            }]
        }""")
        setContent {
            MaterialTheme {
                Box(Modifier.size(width, 200.dp)) { PluginUiRenderer(tree, emptyMap(), {}) }
            }
        }
        fun verify(expectedWidth: Int) {
            val label = onNodeWithText("Responsive background")
            label.assertIsDisplayed().assertWidthIsEqualTo(expectedWidth.dp).assertHeightIsEqualTo(48.dp)
            val image = label.captureToImage()
            assertTrue(image.countColor(Color(0xffdbeafe)) >= image.width * 24,
                "The background must cover the text's resolved width")
            onAllNodesWithText("UI ", substring = true).assertCountEquals(0)
        }
        verify(340)
        runOnIdle { width = 1280.dp }
        verify(960)
    }

    @Test
    fun numericSizesAreClampedToMinAndMaxConstraints() = runDesktopComposeUiTest(width = 1280, height = 240) {
        val tree = parse("""{
            "type":"column","key":"root","sx":{"width":"100%","height":160},"children":[{
                "type":"text","key":"clamped","text":"Clamped dimensions",
                "sx":{"width":2000,"maxWidth":600,"height":4,"minHeight":36,"backgroundColor":"#dbeafe"}
            }]
        }""")
        setContent {
            MaterialTheme {
                Box(Modifier.size(1280.dp, 200.dp)) { PluginUiRenderer(tree, emptyMap(), {}) }
            }
        }
        val label = onNodeWithText("Clamped dimensions")
        label.assertIsDisplayed().assertWidthIsEqualTo(600.dp).assertHeightIsEqualTo(36.dp)
        val image = label.captureToImage()
        assertTrue(image.countColor(Color(0xffdbeafe)) >= image.width * 16,
            "The clamped dimensions must retain their background")
        onAllNodesWithText("UI ", substring = true).assertCountEquals(0)
    }

    @Test
    fun stackOverlayKeepsIntrinsicHeightAndPackagedImageVisible() = runDesktopComposeUiTest(width = 320, height = 240) {
        val source = ImageBitmap(16, 16)
        Canvas(source).drawRect(0f, 0f, 16f, 16f, Paint().apply { color = Color.Red })
        val path = "assets/red.png"
        val bytes = encodeImage(source, ImageFormat.Png).getOrThrow().bytes
        val tree = parse("""{
            "type":"stack","key":"root","sx":{"width":120,"height":120},"children":[
                {"type":"image","key":"image","src":"$path","contentDescription":"Red image",
                 "sx":{"width":120,"height":120}},
                {"type":"text","key":"overlay","text":"Overlay",
                 "sx":{"width":"100%","backgroundColor":"#0000ff","color":"#ffffff"}}
            ]
        }""", setOf(path))
        setContent {
            MaterialTheme {
                Box(Modifier.size(120.dp).testTag("stack")) { PluginUiRenderer(tree, mapOf(path to bytes), {}) }
            }
        }
        val overlay = onNodeWithText("Overlay")
        overlay.assertIsDisplayed().assertWidthIsEqualTo(120.dp)
        val bounds = overlay.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.height > 0f && bounds.height < 120f,
            "An overlay must keep its intrinsic height instead of covering the whole stack")
        val image = onNodeWithTag("stack").captureToImage()
        assertTrue(image.countColor(Color.Red) > image.width * image.height / 2,
            "Most of the packaged image must remain visible beneath the overlay")
        assertTrue(image.countColor(Color.Blue) > image.width * 8,
            "The text overlay must paint its own blue background")
        onAllNodesWithText("UI ", substring = true).assertCountEquals(0)
    }

    private fun parse(source: String, paths: Set<String> = emptySet()): PluginUiNode =
        validatePluginUiTree(Json.parseToJsonElement(source), paths).copy(generation = 1)

    private fun ImageBitmap.countColor(color: Color): Int {
        val pixels = toPixelMap()
        return (0 until height).sumOf { y ->
            (0 until width).count { x ->
                val pixel = pixels[x, y]
                abs(pixel.red - color.red) < .01f && abs(pixel.green - color.green) < .01f &&
                    abs(pixel.blue - color.blue) < .01f && pixel.alpha > .99f
            }
        }
    }
}
