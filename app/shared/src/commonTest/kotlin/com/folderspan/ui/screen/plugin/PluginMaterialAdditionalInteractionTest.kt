package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalTestApi::class)
class PluginMaterialAdditionalInteractionTest : PlatformUiTest() {
    @Test
    fun bothSegmentedRowsKeepSelectionAndDisabledEventsIndependent() =
        runMaterialCases(listOf(false, true)) { multiple ->
            runComposeUiTest {
                val selected = mutableStateOf(0)
                val events = mutableListOf<PluginNodeEvent>()
                fun tree() =
                    validatePluginUiTree(
                            Json.parseToJsonElement(
                                """{"type":"${if (multiple) "MultiChoice" else "SingleChoice"}SegmentedButtonRow","children":[${
                    (0..2).joinToString(",") { index ->
                        """{"type":"SegmentedButton","key":"segment-$index","${if (multiple) "checked" else "selected"}":${selected.value == index},"enabled":${index != 2},"${if (multiple) "onCheckedChange" else "onClick"}":"choose-$index","slots":{"label":{"type":"Text","text":"Choice $index"}}}"""
                    }
                }]}"""
                            ),
                            emptySet(),
                        )
                        .copy(generation = 1)
                setContent {
                    MaterialTheme {
                        Box(Modifier.size(500.dp, 300.dp)) {
                            PluginUiRenderer(tree(), emptyMap(), events::add)
                        }
                    }
                }
                if (multiple) onNodeWithText("Choice 0").assertIsOn()
                else onNodeWithText("Choice 0").assertIsSelected()
                onNodeWithText("Choice 1").performClick()
                assertEquals("choose-1", events.single().handlerId)
                assertEquals(if (multiple) JsonPrimitive(true) else JsonNull, events.single().value)
                runOnIdle { selected.value = 1 }
                if (multiple) {
                    onNodeWithText("Choice 0").assertIsOff()
                    onNodeWithText("Choice 1").assertIsOn()
                } else {
                    onNodeWithText("Choice 0").assertIsNotSelected()
                    onNodeWithText("Choice 1").assertIsSelected()
                }
                onNodeWithText("Choice 2").assertIsNotEnabled().performClick()
                assertEquals(1, events.size)
            }
        }

    @Test
    fun everySplitStyleAndSizeDispatchesToTheCorrectHalf() = runComposeUiTest {
        val current = mutableStateOf("filled")
        val size = mutableStateOf("small")
        val enabled = mutableStateOf(true)
        val events = mutableListOf<PluginNodeEvent>()
        fun tree() =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{
            "type":"SplitButtonLayout","slots":{
                "leadingButton":{"type":"SplitButtonLeadingButton","key":"leading","variant":"${current.value}","size":"${size.value}","enabled":${enabled.value},"onClick":"leading","slots":{"content":{"type":"Text","text":"Leading"}}},
                "trailingButton":{"type":"SplitButtonTrailingButton","key":"trailing","variant":"${current.value}","size":"${size.value}","checked":false,"enabled":${enabled.value},"onClick":"trailing","slots":{"content":{"type":"Text","text":"Trailing"}}}
            }}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        setContent {
            MaterialTheme {
                Box(Modifier.size(800.dp, 400.dp)) {
                    PluginUiRenderer(tree(), emptyMap(), events::add)
                }
            }
        }
        for (variant in listOf("filled", "tonal", "outlined", "elevated")) {
            for (height in listOf("extraSmall", "small", "medium", "large", "extraLarge")) {
                for (active in listOf(true, false)) {
                    runOnIdle {
                        current.value = variant
                        size.value = height
                        enabled.value = active
                        events.clear()
                    }
                    val leading = onNodeWithText("Leading")
                    val trailing = onNodeWithText("Trailing")
                    if (!active) {
                        leading.assertIsNotEnabled()
                        trailing.assertIsNotEnabled()
                    }
                    leading.performClick()
                    trailing.performClick()
                    assertEquals(
                        if (active) listOf("leading", "trailing") else emptyList(),
                        events.map { it.handlerId },
                        "$variant/$height/$active",
                    )
                }
            }
        }
    }

    @Test
    fun fabMenuOnlyExposesItemsWhenExpandedAndKeepsToggleAndItemCallbacksSeparate() =
        runComposeUiTest {
            val expanded = mutableStateOf(false)
            val events = mutableListOf<PluginNodeEvent>()
            fun tree() =
                validatePluginUiTree(
                        Json.parseToJsonElement(
                            """{
            "type":"FloatingActionButtonMenu","expanded":${expanded.value},
            "slots":{"button":{"type":"ToggleFloatingActionButton","checked":${expanded.value},"onCheckedChange":"toggle","slots":{"content":{"type":"Text","text":"Menu"}}}},
            "children":[{"type":"FloatingActionButtonMenuItem","onClick":"item","slots":{"text":{"type":"Text","text":"Action"},"icon":{"type":"Text","text":"Icon"}}}]
        }"""
                        ),
                        emptySet(),
                    )
                    .copy(generation = 1)
            setContent {
                MaterialTheme {
                    Box(Modifier.size(500.dp, 500.dp)) {
                        PluginUiRenderer(tree(), emptyMap(), events::add)
                    }
                }
            }
            onNodeWithText("Action").assertDoesNotExist()
            onNodeWithText("Menu").performClick()
            assertEquals("toggle", events.single().handlerId)
            assertEquals(JsonPrimitive(true), events.single().value)
            runOnIdle { expanded.value = true }
            onNodeWithText("Action").assertIsDisplayed().performClick()
            assertEquals("item", events.last().handlerId)
            runOnIdle { expanded.value = false }
            onNodeWithText("Action").assertDoesNotExist()
        }

    @Test
    fun bothFloatingToolbarsRetainContentAndDispatchTheirExpandedSlots() =
        runMaterialCases(listOf(false, true)) { vertical ->
            runComposeUiTest {
                val expanded = mutableStateOf(false)
                val events = mutableListOf<PluginNodeEvent>()
                fun button(label: String) =
                    """{"type":"IconButton","onClick":"$label","slots":{"content":{"type":"Text","text":"$label"}}}"""
                fun tree() =
                    validatePluginUiTree(
                            Json.parseToJsonElement(
                                """{
                "type":"${if (vertical) "Vertical" else "Horizontal"}FloatingToolbar","expanded":${expanded.value},
                "slots":{"content":${button("Content")},"leadingContent":${button("Leading")},"trailingContent":${button("Trailing")}}
            }"""
                            ),
                            emptySet(),
                        )
                        .copy(generation = 1)
                setContent {
                    MaterialTheme {
                        Box(Modifier.size(700.dp, 700.dp)) {
                            PluginUiRenderer(tree(), emptyMap(), events::add)
                        }
                    }
                }
                onNodeWithText("Content").assertIsDisplayed().performClick()
                runOnIdle { expanded.value = true }
                onNodeWithText("Leading").assertIsDisplayed().performClick()
                onNodeWithText("Trailing").assertIsDisplayed().performClick()
                assertEquals(listOf("Content", "Leading", "Trailing"), events.map { it.handlerId })
            }
        }
}
