@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.VerticalSlider
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalTestApi::class)
class PluginMaterialInputDirectionTest : PlatformUiTest() {
    @Test
    fun sliderKeyboardAndAccessibilityValuesMatchNativeInBothLayoutDirections() =
        runMaterialCases(listOf("Slider", "RangeSlider", "VerticalSlider")) { component ->
            runMaterialCases(listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) { direction ->
                runComposeUiTest {
                    val plugin = mutableStateOf(true)
                    val values = mutableListOf<Float>()
                    val nativeValues = mutableListOf<Float>()
                    val nativeValue = mutableStateOf(0.2f)
                    val nativeRange = mutableStateOf(0.2f..0.8f)
                    val tree =
                        validatePluginUiTree(
                                Json.parseToJsonElement(
                                    """{
                    "type":"$component","key":"slider","value":${if (component == "RangeSlider") "[0.2,0.8]" else "0.2"},
                    "onValueChange":"change","valueRange":[0,1],"steps":3
                }"""
                                ),
                                emptySet(),
                            )
                            .copy(generation = 1)
                    setContent {
                        CompositionLocalProvider(LocalLayoutDirection provides direction) {
                            MaterialExpressiveTheme {
                                Box(Modifier.size(400.dp).testTag("slider-area")) {
                                    if (plugin.value)
                                        PluginUiRenderer(
                                            tree,
                                            emptyMap(),
                                            { event ->
                                                if (event.eventName == "onValueChange") {
                                                    values +=
                                                        (if (event.value is JsonArray)
                                                                event.value[0]
                                                            else event.value)
                                                            .jsonPrimitive
                                                            .float
                                                }
                                            },
                                        )
                                    else
                                        when (component) {
                                            "Slider" ->
                                                Slider(
                                                    nativeValue.value,
                                                    {
                                                        nativeValue.value = it
                                                        nativeValues += it
                                                    },
                                                    steps = 3,
                                                )
                                            "RangeSlider" ->
                                                RangeSlider(
                                                    nativeRange.value,
                                                    {
                                                        nativeRange.value = it
                                                        nativeValues += it.start
                                                    },
                                                    steps = 3,
                                                )
                                            else -> {
                                                val state = rememberSliderState(0.2f, steps = 3)
                                                state.onValueChange = {
                                                    state.value = it
                                                    nativeValues += it
                                                }
                                                VerticalSlider(state)
                                            }
                                        }
                                }
                            }
                        }
                    }
                    val progress =
                        SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
                    fun edit(events: List<Float>) {
                        val control = onAllNodes(progress)[0]
                        control.performSemanticsAction(SemanticsActions.SetProgress) {
                            assertTrue(it(0.5f))
                        }
                        control.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                        control.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
                        waitForIdle()
                        val beforeDrag = events.size
                        // RangeSlider 的进度语义只覆盖滑块。沿整条轨道拖到各个刻度并等待状态回写。
                        val area = onNodeWithTag("slider-area")
                        val thumb = control.fetchSemanticsNode().boundsInRoot.center -
                            area.fetchSemanticsNode().boundsInRoot.topLeft
                        listOf(0.1f, 0.25f, 0.5f, 0.75f).forEachIndexed { index, fraction ->
                            area.performTouchInput {
                                val point = if (component == "VerticalSlider") {
                                    Offset(thumb.x, height * (1f - fraction))
                                } else {
                                    val x = if (direction == LayoutDirection.Rtl) 1f - fraction else fraction
                                    Offset(width * x, thumb.y)
                                }
                                if (index == 0) down(point) else moveTo(point)
                            }
                            waitForIdle()
                        }
                        area.performTouchInput { up() }
                        waitForIdle()
                        assertTrue(events.size > beforeDrag, "$component/$direction drag")
                    }
                    edit(values)
                    runOnIdle { plugin.value = false }
                    edit(nativeValues)
                    assertEquals(
                        nativeValues,
                        values,
                        "$component/$direction keyboard, SetProgress and drag",
                    )
                }
            }
        }

    @Test
    fun allFourTextFieldsAcceptNativeInputAndPreserveTheirPasswordSemantics() =
        runMaterialCases(
            listOf("TextField", "OutlinedTextField", "SecureTextField", "OutlinedSecureTextField")
        ) { component ->
            runComposeUiTest {
                val view = PluginViewState()
                val events = mutableListOf<PluginNodeEvent>()
                val tree =
                    validatePluginUiTree(
                            Json.parseToJsonElement(
                                """{
                "type":"$component","key":"input","value":"","onValueChange":"edit",
                "slots":{"label":{"type":"Text","text":"Input"}}
            }"""
                            ),
                            emptySet(),
                        )
                        .copy(generation = 1)
                setContent {
                    MaterialTheme {
                        Box(Modifier.size(500.dp, 400.dp)) {
                            PluginUiRenderer(tree, emptyMap(), events::add, viewState = view)
                        }
                    }
                }
                onNodeWithText("Input").performTextInput("Native input")
                waitForIdle()
                assertEquals(JsonPrimitive("Native input"), events.last().value, component)
                if (component.contains("Secure")) {
                    assertEquals(
                        "Native input",
                        view.secureInputs.getValue("input").text.toString(),
                    )
                    assertTrue(
                        onNodeWithText("Input")
                            .fetchSemanticsNode()
                            .config
                            .contains(SemanticsProperties.Password)
                    )
                } else {
                    assertEquals("Native input", view.inputs.getValue("input").value.text)
                }
            }
        }
}
