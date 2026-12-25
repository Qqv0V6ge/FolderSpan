package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginSliderConfigurationTest {
    @Test
    fun slowStorageKeepsLastDragValueBeforeFinishAndOneBack() = runBlocking {
        val queue = PluginUiEventQueue()
        val storage = CompletableDeferred<Unit>()
        val delivered = mutableListOf<Long>()
        fun submit(sequence: Long, key: String = "slider", change: Boolean = true) =
            launch(start = CoroutineStart.UNDISPATCHED) {
                val name = if (change) "onValueChange" else "onValueChangeFinished"
                queue.dispatch(PluginNodeEvent("handler", key, name, JsonPrimitive(sequence), 1, sequence, change)) {
                    storage.await()
                    delivered += it.sequence
                }
            }

        for (sequence in 1L..40L) submit(sequence)
        submit(41, "second")
        submit(42, "second", change = false)
        submit(43, "second")
        val back = launch(start = CoroutineStart.UNDISPATCHED) { queue.back { delivered += 44L } }
        storage.complete(Unit)
        back.join()
        assertEquals(listOf(1L, 40L, 41L, 42L, 43L, 44L), delivered)
    }

    private fun frame(value: Float, maximum: Float, steps: Int, finish: String = "finish") =
        validatePluginUiTree(buildJsonObject {
            put("type", "VerticalSlider")
            put("key", "slider")
            put("value", value)
            putJsonArray("valueRange") { add(0); add(maximum) }
            put("steps", steps)
            put("onValueChange", "change")
            put("onValueChangeFinished", finish)
            putJsonArray("modifier") {
                add(buildJsonObject {
                    put("op", "semantics")
                    putJsonObject("value") { put("testTag", "slider") }
                })
            }
        }, emptySet()).copy(generation = 1, resetViewState = false)

    @Test
    fun sameKeyRangeAndStepsUpdatesReachTheRenderedSlider() = runComposeUiTest {
        var node by mutableStateOf(frame(5f, 10f, 0))
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(120.dp, 320.dp)) {
            PluginUiRenderer(node, emptyMap(), { events += it })
        } } }
        assertEquals(ProgressBarRangeInfo(5f, 0f..10f, 0),
            onNodeWithTag("slider").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo])
        runOnIdle { node = frame(50f, 100f, 9) }
        assertEquals(ProgressBarRangeInfo(50f, 0f..100f, 9),
            onNodeWithTag("slider").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo])
        assertTrue(events.isEmpty(), "Updating controlled slider props must not emit input events")
        onNodeWithTag("slider").performSemanticsAction(SemanticsActions.SetProgress) { it(60f) }
        runOnIdle {
            assertEquals(listOf("change", "finish"), events.map { it.handlerId })
            assertEquals(60f, events.first().value.jsonPrimitive.float, 0.0001f)
        }
    }

    @Test
    fun sameKeyFinishHandlerUpdatesDoNotCallThePreviousRender() = runComposeUiTest {
        var node by mutableStateOf(frame(5f, 10f, 0, "old-finish"))
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(120.dp, 320.dp)) {
            PluginUiRenderer(node, emptyMap(), { events += it })
        } } }
        onNodeWithTag("slider").assertExists()
        runOnIdle { node = frame(5f, 10f, 0, "new-finish") }
        onNodeWithTag("slider").performSemanticsAction(SemanticsActions.SetProgress) { it(6f) }
        runOnIdle {
            assertEquals(listOf("change", "new-finish"), events.map { it.handlerId })
            assertEquals(JsonPrimitive(6f), events.first().value)
        }
    }
}
