package com.folderspan.ui.screen.plugin

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.AndroidComposeUiTestEnvironment
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.TestResult
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Injects Android pointer events through the plugin renderer, without SetProgress shortcuts. */
@OptIn(ExperimentalTestApi::class)
class PluginSliderDeviceTouchTest {
    private fun touchTest(block: suspend AndroidComposeUiTest<ComponentActivity>.() -> Unit): TestResult {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(ComponentActivity::class.java.name, null, false)
        var activity: ComponentActivity? = null
        try {
            // Shell launch also works on devices which deny background app-UID Activity starts.
            val component = "${instrumentation.targetContext.packageName}/${ComponentActivity::class.java.name}"
            val launch = instrumentation.uiAutomation.executeShellCommand("am start -W -n $component")
            val result = ParcelFileDescriptor.AutoCloseInputStream(launch).bufferedReader().use { it.readText() }
            activity = monitor.waitForActivityWithTimeout(45_000) as? ComponentActivity
            checkNotNull(activity) { "Test Activity did not launch: $result" }
            return AndroidComposeUiTestEnvironment { activity }.runTest(block)
        } finally {
            activity?.let { host -> instrumentation.runOnMainSync { host.finish() } }
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun frame(
        type: String = "VerticalSlider",
        value: Float = 50f,
        maximum: Float = 100f,
        steps: Int = 0,
        handler: String = "current",
        enabled: Boolean = true,
        reverse: Boolean = false,
    ) = validatePluginUiTree(buildJsonObject {
        put("type", type)
        put("key", "slider")
        put("value", value)
        putJsonArray("valueRange") { add(0); add(maximum) }
        put("steps", steps)
        put("enabled", enabled)
        if (type == "VerticalSlider") put("reverseDirection", reverse)
        put("onValueChange", "$handler-change")
        put("onValueChangeFinished", "$handler-finish")
        putJsonArray("modifier") {
            add(buildJsonObject {
                put("op", "semantics")
                putJsonObject("value") { put("testTag", "device-slider") }
            })
        }
    }, emptySet()).copy(generation = 1, resetViewState = false)

    private fun assertGesture(events: List<PluginNodeEvent>, handler: String): Float {
        val changes = events.filter { it.eventName == "onValueChange" }
        assertTrue(changes.isNotEmpty(), "A real drag must emit value changes: $events")
        assertTrue(changes.all { it.handlerId == "$handler-change" }, "Stale change handler: $events")
        assertEquals(listOf("$handler-finish"),
            events.filter { it.eventName == "onValueChangeFinished" }.map { it.handlerId })
        assertEquals("onValueChangeFinished", events.last().eventName)
        Log.i("PluginSliderDeviceTouch", "$handler events=${events.map { it.handlerId to it.value }}")
        return changes.last().value.jsonPrimitive.float
    }

    @Test
    fun sameKeyConfigurationAndBothHandlersUpdateBeforeRealVerticalDrag() = touchTest {
        var node by mutableStateOf(frame(value = 5f, maximum = 10f, handler = "old"))
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(120.dp, 320.dp)) {
            PluginUiRenderer(node, emptyMap(), { events += it })
        } } }
        onNodeWithTag("device-slider").assertExists()
        runOnIdle { node = frame(steps = 9, handler = "updated") }
        assertEquals(ProgressBarRangeInfo(50f, 0f..100f, 9),
            onNodeWithTag("device-slider").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo])
        runOnIdle { assertTrue(events.isEmpty(), "Prop updates are not user input") }
        onNodeWithTag("device-slider").performTouchInput {
            swipe(Offset(center.x, height * .5f), Offset(center.x, height * .8f))
        }
        runOnIdle {
            val last = assertGesture(events, "updated")
            assertTrue(last in 80f..100f, "Updated range must reach beyond the old maximum: $last")
            assertTrue(events.filter { it.eventName == "onValueChange" }.all {
                val value = it.value.jsonPrimitive.float
                value in 0f..100f && abs(value / 10f - kotlin.math.round(value / 10f)) < .0001f
            }, "Updated discrete steps must apply to every emitted value")
        }
    }

    @Test
    fun reverseDirectionUpdateReversesTheSamePhysicalVerticalDrag() = touchTest {
        var node by mutableStateOf(frame(handler = "normal"))
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.size(120.dp, 320.dp)) {
            PluginUiRenderer(node, emptyMap(), { events += it })
        } } }
        onNodeWithTag("device-slider").performTouchInput {
            swipe(Offset(center.x, height * .5f), Offset(center.x, height * .2f))
        }
        runOnIdle {
            // Native VerticalSlider defaults to increasing from top to bottom.
            assertTrue(assertGesture(events, "normal") < 25f)
            events.clear()
            node = frame(handler = "reverse", reverse = true)
        }
        onNodeWithTag("device-slider").performTouchInput {
            swipe(Offset(center.x, height * .5f), Offset(center.x, height * .2f))
        }
        runOnIdle { assertTrue(assertGesture(events, "reverse") > 75f) }
    }

    @Test
    fun rtlHorizontalDragUsesNativeDirectionAndDisabledSliderEmitsNothing() = touchTest {
        var node by mutableStateOf(frame(type = "Slider", handler = "rtl"))
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme { Box(Modifier.size(320.dp, 120.dp)) {
                    PluginUiRenderer(node, emptyMap(), { events += it })
                } }
            }
        }
        onNodeWithTag("device-slider").performTouchInput {
            swipe(Offset(width * .5f, center.y), Offset(width * .8f, center.y))
        }
        runOnIdle {
            assertTrue(assertGesture(events, "rtl") < 25f)
            events.clear()
            node = frame(type = "Slider", handler = "disabled", enabled = false)
        }
        onNodeWithTag("device-slider").assertIsNotEnabled().performTouchInput {
            swipe(Offset(width * .2f, center.y), Offset(width * .8f, center.y))
        }
        runOnIdle {
            assertTrue(events.isEmpty(), "Disabled slider must not emit change or finish: $events")
            Log.i("PluginSliderDeviceTouch", "disabled events=0")
        }
    }
}
