package com.folderspan.ui.screen.plugin

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.plugin.PluginEngine
import com.folderspan.plugin.PluginLimits
import com.folderspan.plugin.PluginSliceResult
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration.Companion.minutes

// Compose Desktop 1.13 wraps the test in another runTest with a default one-minute
// deadline. Use the underlying Skiko runner so one deadline covers the full scene.
@OptIn(ExperimentalTestApi::class)
internal fun runShowcaseUiTest(width: Int, height: Int, block: suspend SkikoComposeUiTest.() -> Unit) =
    runSkikoComposeUiTest(
        size = Size(width.toFloat(), height.toFloat()),
        testTimeout = 3.minutes,
        block = block,
    )

// The virtual Compose clock cannot pause the native QuickJS wall clock. Allow the
// bundled stress fixtures extra time, but always honor explicit non-default limits.
private const val SHOWCASE_SLICE_MILLIS = 1_000

internal class ShowcaseTestEngine(
    private val engine: PluginEngine,
    private val isStressScene: () -> Boolean = { true },
) : PluginEngine by engine {
    override suspend fun runSlice(inbound: List<JsonObject>, budgetMillis: Int): PluginSliceResult {
        val stress = budgetMillis == PluginLimits.SLICE_MILLIS && isStressScene()
        return engine.runSlice(inbound, if (stress) SHOWCASE_SLICE_MILLIS else budgetMillis)
    }
}
