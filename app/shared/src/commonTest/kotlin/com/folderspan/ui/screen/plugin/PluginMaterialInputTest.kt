package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalTestApi::class)
class PluginMaterialInputTest : PlatformUiTest() {
    @Test
    fun translatedLabelsPreserveUnacknowledgedInputAndSelection() = runComposeUiTest {
        fun tree(label: String) = validatePluginUiTree(Json.parseToJsonElement(
            """{"type":"OutlinedTextField","key":"input","value":"","onValueChange":"edit","slots":{"label":{"type":"Text","text":"$label"}}}"""), emptySet()).copy(generation = 1)
        val current = mutableStateOf(tree("Name"))
        val view = PluginViewState()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 500.dp)) {
                    PluginUiRenderer(current.value, emptyMap(), {}, viewState = view)
                }
            }
        }
        onNodeWithText("Name").performTextInput("Ada")
        val selection = view.inputs.getValue("input").value.selection
        runOnIdle { current.value = tree("姓名") }
        onNodeWithText("姓名").assertIsDisplayed()
        onNodeWithText("Ada").assertIsDisplayed()
        runOnIdle { assertEquals(selection, view.inputs.getValue("input").value.selection) }
    }

    @Test
    fun textEditsKeepSelectionUntilTheHostAcknowledgesTheEvent() = runComposeUiTest {
        fun tree(value: String, acknowledged: Long = 0) =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"OutlinedTextField","key":"input","value":${JsonPrimitive(value)},"onValueChange":"edit","slots":{"label":{"type":"Text","text":"Name"}}}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1, eventSequence = acknowledged)
        val current = mutableStateOf(tree(""))
        val view = PluginViewState()
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 500.dp)) {
                    PluginUiRenderer(current.value, emptyMap(), events::add, viewState = view)
                }
            }
        }
        onNodeWithText("Name").performTextInput("Ada")
        val selection = view.inputs.getValue("input").value.selection
        runOnIdle { current.value = tree("Ad") }
        onNodeWithText("Ada").assertIsDisplayed()
        runOnIdle {
            assertEquals(selection, view.inputs.getValue("input").value.selection)
            current.value = tree("Server", events.last().sequence)
        }
        onNodeWithText("Server").assertIsDisplayed()
        assertEquals(JsonPrimitive("Ada"), events.last().value)
    }

    @Test
    fun disabledSelectionControlsDoNotEmitInputEvents() = runComposeUiTest {
        val tree =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"Column","key":"root","children":[
            {"type":"Switch","key":"switch","checked":false,"onCheckedChange":"switch","modifier":[{"op":"semantics","value":{"testTag":"switch"}}]},
            {"type":"Checkbox","key":"checkbox","checked":false,"onCheckedChange":"checkbox","modifier":[{"op":"semantics","value":{"testTag":"checkbox"}}]},
            {"type":"Checkbox","key":"disabled","checked":false,"enabled":false,"onCheckedChange":"disabled","modifier":[{"op":"semantics","value":{"testTag":"disabled"}}]}
        ]}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 500.dp)) {
                    PluginUiRenderer(tree, emptyMap(), events::add)
                }
            }
        }
        onNodeWithTag("switch").performClick()
        onNodeWithTag("checkbox").performClick()
        onNodeWithTag("disabled").assertIsNotEnabled().performClick()
        assertEquals(listOf("switch", "checkbox"), events.map { it.handlerId })
        assertTrue(events.all { it.value == JsonPrimitive(true) })
    }

    @Test
    fun changingSliderTypeAtTheSameWidgetKeyInitializesTheNewNativeState() = runComposeUiTest {
        fun tree(type: String, value: String) =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"$type","key":"slider","value":$value,"onValueChange":"change"}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        val current = mutableStateOf(tree("Slider", "0.4"))
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 400.dp)) {
                    PluginUiRenderer(current.value, emptyMap(), {})
                }
            }
        }
        val progress = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        onAllNodes(progress).assertCountEquals(1)
        runOnIdle { current.value = tree("RangeSlider", "[0.2,0.8]") }
        onAllNodes(progress).assertCountEquals(2)
        runOnIdle { current.value = tree("Slider", "0.6") }
        onAllNodes(progress).assertCountEquals(1)
    }
}
