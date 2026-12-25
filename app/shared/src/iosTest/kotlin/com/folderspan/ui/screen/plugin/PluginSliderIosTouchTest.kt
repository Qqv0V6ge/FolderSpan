package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginSliderIosTouchTest {
    private fun observedIosTest(name: String, block: suspend ComposeUiTest.() -> Unit) {
        var entered = false
        var completed = false
        println("IOS_UI_OUTER_BEGIN:$name")
        runComposeUiTest {
            entered = true
            println("IOS_UI_INNER_BEGIN:$name")
            block()
            completed = true
            println("IOS_UI_INNER_COMPLETE:$name")
        }
        assertTrue(entered && completed, "The Native Compose test must complete before returning")
        println("IOS_UI_OUTER_COMPLETE:$name")
    }

    private fun frame(value: Float, maximum: Float, steps: Int, finish: String, acknowledged: Long = 0) =
        validatePluginUiTree(buildJsonObject {
            put("type", "VerticalSlider"); put("key", "slider"); put("value", value)
            putJsonArray("valueRange") { add(0); add(maximum) }
            put("steps", steps); put("onValueChange", "change"); put("onValueChangeFinished", finish)
            putJsonArray("modifier") {
                add(buildJsonObject {
                    put("op", "semantics")
                    putJsonObject("value") { put("testTag", "slider") }
                })
            }
        }, emptySet()).copy(generation = 1, eventSequence = acknowledged, resetViewState = false)

    @Test
    fun sameKeyRangeAndStepsDriveIosTouchValues() = observedIosTest("slider-range") {
        var node by mutableStateOf(frame(5f, 10f, 0, "old-finish"))
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.requiredSize(120.dp, 320.dp)) {
            PluginUiRenderer(node, emptyMap(), { event ->
                events += event
                if (event.eventName == "onValueChange")
                    node = frame(event.value.jsonPrimitive.float, 100f, 9, "new-finish", event.sequence)
            })
        } } }
        assertEquals(ProgressBarRangeInfo(5f, 0f..10f, 0),
            onNodeWithTag("slider").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo])
        runOnIdle { node = frame(50f, 100f, 9, "new-finish") }
        assertEquals(ProgressBarRangeInfo(50f, 0f..100f, 9),
            onNodeWithTag("slider").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo])
        assertTrue(events.isEmpty())
        onNodeWithTag("slider").performTouchInput { swipeDown(durationMillis = 240) }
        runOnIdle {
            val changes = events.filter { it.eventName == "onValueChange" }
            assertTrue(changes.isNotEmpty())
            assertTrue(changes.last().value.jsonPrimitive.float > 50f,
                "Material3's default vertical direction increases from top to bottom")
            assertEquals(listOf("new-finish"),
                events.filter { it.eventName == "onValueChangeFinished" }.map { it.handlerId })
            println("IOS_UI_ASSERTIONS:slider-range:changes=${changes.size}:last=${changes.last().value}:range=0..100:steps=9:finish=new-finish")
        }
    }

    @Test
    fun sameKeyReplacementFinishHandlerReceivesIosTouchCompletion() = observedIosTest("slider-finish") {
        var node by mutableStateOf(frame(5f, 10f, 0, "old-finish"))
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.requiredSize(120.dp, 320.dp)) {
            PluginUiRenderer(node, emptyMap(), { event ->
                events += event
                if (event.eventName == "onValueChange")
                    node = frame(event.value.jsonPrimitive.float, 10f, 0, "new-finish", event.sequence)
            })
        } } }
        onNodeWithTag("slider").assertExists()
        runOnIdle { node = frame(5f, 10f, 0, "new-finish") }
        onNodeWithTag("slider").performTouchInput { swipeDown(durationMillis = 240) }
        runOnIdle {
            assertTrue(events.last { it.eventName == "onValueChange" }.value.jsonPrimitive.float > 5f)
            assertEquals(listOf("new-finish"),
                events.filter { it.eventName == "onValueChangeFinished" }.map { it.handlerId })
            println("IOS_UI_ASSERTIONS:slider-finish:last=${events.last { it.eventName == "onValueChange" }.value}:finish=new-finish")
        }
    }
}
