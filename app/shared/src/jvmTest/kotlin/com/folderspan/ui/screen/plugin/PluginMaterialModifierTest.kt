package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.zIndex
import com.folderspan.plugin.validatePluginUiTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

@OptIn(ExperimentalTestApi::class)
class PluginMaterialModifierTest {
    private data class Case(val name: String, val operations: String, val expected: @Composable () -> Modifier)

    @Test
    fun expandedOperationsMatchComposePixelsIncludingConstraintOverflowAndFractionalZIndex() = runComposeUiTest {
        val cases = listOf(
            Case("sizeIn", """{"op":"sizeIn","minWidth":60,"minHeight":50,"maxWidth":90,"maxHeight":80}""") { Modifier.sizeIn(60.dp, 50.dp, 90.dp, 80.dp) },
            Case("requiredWidth", """{"op":"requiredWidth","value":180}""") { Modifier.requiredWidth(180.dp) },
            Case("requiredHeight", """{"op":"requiredHeight","value":180}""") { Modifier.requiredHeight(180.dp) },
            Case("requiredSize", """{"op":"requiredSize","width":180,"height":170}""") { Modifier.requiredSize(180.dp, 170.dp) },
            Case("requiredWidthIn", """{"op":"requiredWidthIn","min":70,"max":90}""") { Modifier.requiredWidthIn(70.dp, 90.dp) },
            Case("requiredHeightIn", """{"op":"requiredHeightIn","min":60,"max":80}""") { Modifier.requiredHeightIn(60.dp, 80.dp) },
            Case("requiredSizeIn", """{"op":"requiredSizeIn","minWidth":60,"minHeight":70,"maxWidth":90,"maxHeight":100}""") { Modifier.requiredSizeIn(60.dp, 70.dp, 90.dp, 100.dp) },
            Case("wrapContentWidth", """{"op":"fillMaxWidth","fraction":1},{"op":"wrapContentWidth","align":"end","unbounded":true}""") { Modifier.fillMaxWidth().wrapContentWidth(Alignment.End, true) },
            Case("wrapContentHeight", """{"op":"fillMaxHeight","fraction":1},{"op":"wrapContentHeight","align":"start","unbounded":true}""") { Modifier.fillMaxHeight().wrapContentHeight(Alignment.Top, true) },
            Case("wrapContentSize", """{"op":"fillMaxSize","fraction":1},{"op":"wrapContentSize","align":"bottomEnd","unbounded":true}""") { Modifier.fillMaxSize().wrapContentSize(Alignment.BottomEnd, true) },
            Case("defaultMinSize", """{"op":"defaultMinSize","minWidth":80,"minHeight":70}""") { Modifier.defaultMinSize(80.dp, 70.dp) },
            Case("shadow", """{"op":"shadow","elevation":8,"shape":"medium","clip":true}""") { Modifier.shadow(8.dp, MaterialTheme.shapes.medium, true) },
            Case("zIndex", """{"op":"zIndex","value":0.2},{"op":"zIndex","value":0.2}""") { Modifier.zIndex(.2f).zIndex(.2f) },
            Case("rotate", """{"op":"rotate","degrees":30}""") { Modifier.rotate(30f) },
            Case("scale", """{"op":"scale","scaleX":1.5,"scaleY":-0.5}""") { Modifier.scale(1.5f, -.5f) },
            Case("graphicsLayer defaults", """{"op":"graphicsLayer","value":{}}""") { Modifier.graphicsLayer() },
            Case("graphicsLayer sparse", """{"op":"graphicsLayer","value":{"rotationZ":30,"clip":true,"transformOriginX":0}}""") {
                Modifier.graphicsLayer(rotationZ = 30f, clip = true, transformOrigin = TransformOrigin(0f, .5f))
            },
            Case("graphicsLayer all", """{"op":"graphicsLayer","value":{"scaleX":1.2,"scaleY":0.8,"alpha":0.6,"translationX":14,"translationY":18,"rotationZ":25,"shadowElevation":6,"shape":"medium","clip":true,"transformOriginX":0.2,"transformOriginY":0.8}}""") {
                val shape = MaterialTheme.shapes.medium
                Modifier.graphicsLayer {
                    scaleX = 1.2f; scaleY = .8f; alpha = .6f
                    translationX = 14.dp.toPx(); translationY = 18.dp.toPx()
                    rotationZ = 25f; shadowElevation = 6.dp.toPx(); this.shape = shape; clip = true
                    transformOrigin = TransformOrigin(.2f, .8f)
                }
            },
            Case("ordered backgrounds", """{"op":"background","color":"#00ff00","shape":"none"},{"op":"padding","value":8},{"op":"rotate","degrees":30}""") { Modifier.background(Color.Green).padding(8.dp).rotate(30f) },
        ) + listOf(
            "topStart" to Alignment.TopStart, "topCenter" to Alignment.TopCenter, "topEnd" to Alignment.TopEnd,
            "centerStart" to Alignment.CenterStart, "center" to Alignment.Center, "centerEnd" to Alignment.CenterEnd,
            "bottomStart" to Alignment.BottomStart, "bottomCenter" to Alignment.BottomCenter, "bottomEnd" to Alignment.BottomEnd,
        ).map { (name, alignment) ->
            Case("wrapContentSize $name", """{"op":"fillMaxSize","fraction":1},{"op":"wrapContentSize","align":"$name","unbounded":false}""") {
                Modifier.fillMaxSize().wrapContentSize(alignment)
            }
        }
        var current by mutableStateOf(cases.first())
        var plugin by mutableStateOf(true)
        fun tree() = validatePluginUiTree(Json.parseToJsonElement("""{
            "type":"Box","modifier":[{"op":"size","value":140},{"op":"background","color":"#ffffff","shape":"none"},{"op":"semantics","value":{"testTag":"capture"}}],
            "children":[
                {"type":"Box","modifier":[${current.operations},{"op":"size","value":40},{"op":"background","color":"#ff0000","shape":"none"}],"children":[]},
                {"type":"Box","modifier":[{"op":"zIndex","value":0.3},{"op":"size","value":20},{"op":"background","color":"#0000ff","shape":"none"}],"children":[]}
            ]}
        """), emptySet()).copy(generation = 1)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                MaterialTheme {
                    Box(Modifier.size(160.dp).clipToBounds()) {
                        if (plugin) PluginUiRenderer(tree(), emptyMap(), {})
                        else Box(Modifier.size(140.dp).background(Color.White).testTag("capture")) {
                            Box(current.expected().size(40.dp).background(Color.Red))
                            Box(Modifier.zIndex(.3f).size(20.dp).background(Color.Blue))
                        }
                    }
                }
            }
        }
        for (case in cases) {
            runOnIdle { current = case; plugin = true }
            val actual = onNodeWithTag("capture").captureToImage().toPixelMap()
            runOnIdle { plugin = false }
            val expected = onNodeWithTag("capture").captureToImage().toPixelMap()
            assertEquals(expected.width, actual.width, "${case.name} width")
            assertEquals(expected.height, actual.height, "${case.name} height")
            var differences = 0
            for (y in 0 until actual.height) for (x in 0 until actual.width)
                if (actual[x, y] != expected[x, y]) differences++
            assertTrue(differences <= 2, "${case.name}: $differences differing pixels")
        }
    }
}
