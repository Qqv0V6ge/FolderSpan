package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginSliderRendererTest {
    private fun tree(value: Int = 3, acknowledged: Long = 0, generation: Long = 1, reset: Boolean = false, enabled: Boolean = true) =
        validatePluginUiTree(Json.parseToJsonElement("""{"type":"column","key":"root","children":[
            {"type":"slider","key":"quantity","label":"Quantity","value":$value,"min":1,"max":100,"step":1,"enabled":$enabled,"onChange":"quantity"}
        ]}"""), emptySet()).copy(generation = generation, eventSequence = acknowledged, resetViewState = reset)

    private fun SemanticsNodeInteraction.assertCurrent(value: Float) = apply {
        assertEquals(value, fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
    }

    @Test
    fun sliderUpdatesImmediatelyAndOnlyAcceptsFramesAcknowledgingTheLatestEdit() = runComposeUiTest {
        var current by mutableStateOf(tree())
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 300.dp)) { PluginUiRenderer(current, emptyMap(), events::add) } } }
        val slider = onNodeWithContentDescription("Quantity")
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(42f) }
        slider.assertCurrent(42f)
        onNodeWithText("42").assertIsDisplayed()
        val first = events.last()
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(77f) }
        slider.assertCurrent(77f)
        val second = events.last()
        assertTrue(second.sequence > first.sequence)
        assertEquals(JsonPrimitive(77f), second.value)
        assertEquals("quantity", second.nodeKey)

        runOnIdle { current = tree(42, first.sequence) }
        slider.assertCurrent(77f)
        onNodeWithText("77").assertIsDisplayed()
        runOnIdle { current = tree(55, second.sequence) }
        slider.assertCurrent(55f)
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(90f) }
        slider.assertCurrent(90f)
        runOnIdle { current = tree(55, events.last().sequence) }
        slider.assertCurrent(55f)
    }

    @Test
    fun pointerDragKeepsMovingWhileTheHostHasNotReturnedANewFrame() = runComposeUiTest {
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 300.dp)) { PluginUiRenderer(tree(25), emptyMap(), events::add) } } }
        val slider = onNodeWithContentDescription("Quantity")
        slider.performTouchInput {
            down(Offset(width * .25f, centerY))
            for (fraction in listOf(.35f, .5f, .65f, .8f)) moveTo(Offset(width * fraction, centerY))
        }
        waitForIdle()
        assertTrue(events.isNotEmpty(), "A drag must emit before the pointer is released")
        assertTrue(events.last().value.jsonPrimitive.float > 70f)
        slider.assertCurrent(events.last().value.jsonPrimitive.float)
        val eventCount = events.size
        slider.performTouchInput {
            for (fraction in listOf(.7f, .6f, .5f, .4f)) moveTo(Offset(width * fraction, centerY))
            up()
        }
        waitForIdle()
        assertTrue(events.size > eventCount)
        assertTrue(events.last().value.jsonPrimitive.float in 30f..50f)
        slider.assertCurrent(events.last().value.jsonPrimitive.float)
    }

    @Test
    fun hotRestartResetsSliderStateAndDisabledSlidersDoNotEmit() = runComposeUiTest {
        var current by mutableStateOf(tree())
        val views = PluginViewState()
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 300.dp)) { PluginUiRenderer(current, emptyMap(), events::add, viewState = views) } } }
        val slider = onNodeWithContentDescription("Quantity")
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(42f) }
        runOnIdle { current = tree(generation = 2) }
        slider.assertCurrent(42f)
        runOnIdle { current = tree(generation = 3, reset = true) }
        slider.assertCurrent(3f)
        runOnIdle { current = validatePluginUiTree(Json.parseToJsonElement("""{"type":"column","key":"root","children":[]}"""), emptySet()).copy(generation = 3) }
        runOnIdle { assertTrue(views.sliders.isEmpty()); current = tree(generation = 3, enabled = false) }
        val eventCount = events.size
        slider.assertIsNotEnabled().performTouchInput { click(Offset(width * .8f, centerY)) }
        slider.assertCurrent(3f)
        assertEquals(eventCount, events.size)
    }
}
