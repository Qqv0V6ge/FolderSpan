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

// QuickJS display callbacks inherit the last slice's wall-clock deadline. Keep
// it stable across page transitions, even while the previous page is drawing.
internal const val SHOWCASE_SLICE_MILLIS = 1_000

internal class ShowcaseTestEngine(private val engine: PluginEngine) : PluginEngine by engine {
    override suspend fun runSlice(inbound: List<JsonObject>, budgetMillis: Int): PluginSliceResult {
        val timeout = if (budgetMillis == PluginLimits.SLICE_MILLIS) SHOWCASE_SLICE_MILLIS else budgetMillis
        return engine.runSlice(inbound, timeout)
    }
}
