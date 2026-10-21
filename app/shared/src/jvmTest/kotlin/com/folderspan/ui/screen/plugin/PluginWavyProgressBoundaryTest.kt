package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
class PluginWavyProgressBoundaryTest {
    private fun frame(type: String, determinate: Boolean, wavelength: Int?, size: Int = 64) =
        validatePluginUiTree(buildJsonObject {
            put("type", type); put("key", "wavy")
            if (determinate) put("progress", 0.5)
            wavelength?.let { put("wavelength", it) }
            put("amplitude", 1); put("waveSpeed", 0)
            put("color", "#ff0000"); put("trackColor", "#0000ff")
            putJsonArray("modifier") {
                add(buildJsonObject { put("op", "requiredSize"); put("width", size); put("height", size) })
                add(buildJsonObject {
                    put("op", "semantics")
                    putJsonObject("value") { put("testTag", "wavy") }
                })
            }
        }, emptySet()).copy(generation = 1)

    @Test
    fun everyWavyModeDrawsWithDefaultMinimumAndMaximumWavelength() = runDesktopComposeUiTest {
        val current = mutableStateOf(frame("LinearWavyProgressIndicator", false, null), referentialEqualityPolicy())
        setContent { MaterialTheme { Box(Modifier.requiredSize(240.dp)) {
            PluginUiRenderer(current.value, emptyMap(), {})
        } } }
        for (type in listOf("LinearWavyProgressIndicator", "CircularWavyProgressIndicator"))
            for (determinate in listOf(false, true)) for (wavelength in listOf(null, 1, 16384)) {
                runOnIdle { current.value = frame(type, determinate, wavelength) }
                val pixels = onNodeWithTag("wavy").captureToImage().toPixelMap()
                assertTrue((0 until pixels.height).any { y -> (0 until pixels.width).any { x ->
                    val color = pixels[x, y]
                    color.green < 0.4f && (color.red > 0.6f || color.blue > 0.6f)
                } }, "$type / $determinate / $wavelength must draw its indicator or track")
            }
    }

    @Test
    fun zeroSizedWavyModesComposeWithoutInventingAnInvalidWavelength() = runDesktopComposeUiTest {
        val current = mutableStateOf(frame("LinearWavyProgressIndicator", false, 1, 0), referentialEqualityPolicy())
        setContent { MaterialTheme { Box(Modifier.requiredSize(240.dp)) {
            PluginUiRenderer(current.value, emptyMap(), {})
            nativeZeroSizedWavy(current.value.type, "progress" in current.value.properties)
        } } }
        for (type in listOf("LinearWavyProgressIndicator", "CircularWavyProgressIndicator"))
            for (determinate in listOf(false, true)) {
                runOnIdle { current.value = frame(type, determinate, 1, 0) }
                // Material3 can enlarge accessibility bounds while preserving a zero visual size.
                val native = onNodeWithTag("native-wavy").getUnclippedBoundsInRoot()
                val actual = onNodeWithTag("wavy").getUnclippedBoundsInRoot()
                assertEquals(native.right - native.left, actual.right - actual.left, "$type / $determinate width")
                assertEquals(native.bottom - native.top, actual.bottom - actual.top, "$type / $determinate height")
            }
    }

    @Composable
    private fun nativeZeroSizedWavy(type: String, determinate: Boolean) {
        val modifier = Modifier.requiredSize(0.dp).testTag("native-wavy")
        if (type == "CircularWavyProgressIndicator") {
            if (determinate) CircularWavyProgressIndicator(
                progress = { 0.5f }, modifier = modifier, amplitude = { 1f }, wavelength = 1.dp, waveSpeed = 0.dp,
            ) else CircularWavyProgressIndicator(
                modifier = modifier, amplitude = 1f, wavelength = 1.dp, waveSpeed = 0.dp,
            )
        } else {
            if (determinate) LinearWavyProgressIndicator(
                progress = { 0.5f }, modifier = modifier, amplitude = { 1f }, wavelength = 1.dp, waveSpeed = 0.dp,
            ) else LinearWavyProgressIndicator(
                modifier = modifier, amplitude = 1f, wavelength = 1.dp, waveSpeed = 0.dp,
            )
        }
    }
}
