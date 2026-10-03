@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMaterialParityTest {
    @Test
    fun buttonsChipsFieldsAndSelectionControlsMatchNativePixelsAndBounds() = runComposeUiTest {
        var variant by mutableStateOf("Button")
        var disabled by mutableStateOf(false)
        var dark by mutableStateOf(false)
        var isPlugin by mutableStateOf(true)
        fun tree() =
            validatePluginUiTree(
                    buildJsonObject {
                        put("type", if (variant.endsWith("ListItem")) "ListItem" else variant)
                        put("key", "component")
                        if (
                            !variant.endsWith("FloatingActionButton") &&
                                variant != "ListItem" &&
                                !variant.endsWith("ProgressIndicator")
                        )
                            put("enabled", !disabled)
                        putJsonArray("modifier") {
                            add(
                                buildJsonObject {
                                    put("op", "semantics")
                                    putJsonObject("value") { put("testTag", "plugin") }
                                }
                            )
                        }
                        when (variant) {
                            "CircularWavyProgressIndicator",
                            "LinearWavyProgressIndicator" -> {
                                put("progress", .4)
                                put("waveSpeed", 0)
                            }
                            "CircularProgressIndicator",
                            "LinearProgressIndicator" -> put("progress", .4)
                            "ListItem",
                            "ClickableListItem",
                            "SelectedListItem",
                            "CheckedListItem" -> {
                                if (variant == "CheckedListItem") {
                                    put("checked", true)
                                    put("onCheckedChange", "change")
                                } else if (
                                    variant != "ListItem" && !variant.endsWith("ProgressIndicator")
                                ) {
                                    put("onClick", "click")
                                    if (variant == "SelectedListItem") put("selected", true)
                                }
                                putJsonObject("slots") {
                                    putJsonObject("headlineContent") {
                                        put("type", "Text")
                                        put("text", "Label")
                                    }
                                }
                            }
                            "Switch",
                            "Checkbox" -> {
                                put("checked", false)
                                put("onCheckedChange", "change")
                            }
                            "RadioButton" -> {
                                put("selected", false)
                                put("onClick", "click")
                            }
                            "TextField",
                            "OutlinedTextField" -> {
                                put("value", "Text")
                                put("onValueChange", "change")
                                putJsonObject("slots") {
                                    putJsonObject("label") {
                                        put("type", "Text")
                                        put("text", "Label")
                                    }
                                }
                            }
                            else -> {
                                put("onClick", "click")
                                if (variant == "FilterChip" || variant == "InputChip")
                                    put("selected", false)
                                putJsonObject("slots") {
                                    putJsonObject(
                                        if (variant.endsWith("Chip")) "label" else "content"
                                    ) {
                                        put("type", "Text")
                                        put("text", "Label")
                                    }
                                }
                            }
                        }
                    },
                    emptySet(),
                )
                .copy(generation = 1)
        setContent {
            MaterialExpressiveTheme(
                colorScheme = if (dark) darkColorScheme() else lightColorScheme()
            ) {
                Box(Modifier.width(400.dp).height(180.dp)) {
                    if (isPlugin) PluginUiRenderer(tree(), emptyMap(), {})
                    else {
                        val modifier = Modifier.testTag("native")
                        when (variant) {
                            "CircularProgressIndicator" ->
                                CircularProgressIndicator(progress = { .4f }, modifier = modifier)
                            "LinearProgressIndicator" ->
                                LinearProgressIndicator(progress = { .4f }, modifier = modifier)
                            "CircularWavyProgressIndicator" ->
                                CircularWavyProgressIndicator(
                                    progress = { .4f },
                                    modifier = modifier,
                                    waveSpeed = 0.dp,
                                )
                            "LinearWavyProgressIndicator" ->
                                LinearWavyProgressIndicator(
                                    progress = { .4f },
                                    modifier = modifier,
                                    waveSpeed = 0.dp,
                                )
                            "FloatingActionButton" ->
                                FloatingActionButton({}, modifier) { Text("Label") }
                            "SmallFloatingActionButton" ->
                                SmallFloatingActionButton({}, modifier) { Text("Label") }
                            "MediumFloatingActionButton" ->
                                MediumFloatingActionButton({}, modifier) { Text("Label") }
                            "LargeFloatingActionButton" ->
                                LargeFloatingActionButton({}, modifier) { Text("Label") }
                            "ListItem" ->
                                ListItem(headlineContent = { Text("Label") }, modifier = modifier)
                            "ClickableListItem" ->
                                ListItem(onClick = {}, modifier = modifier, enabled = !disabled) {
                                    Text("Label")
                                }
                            "SelectedListItem" ->
                                ListItem(
                                    selected = true,
                                    onClick = {},
                                    modifier = modifier,
                                    enabled = !disabled,
                                ) {
                                    Text("Label")
                                }
                            "CheckedListItem" ->
                                ListItem(
                                    checked = true,
                                    onCheckedChange = {},
                                    modifier = modifier,
                                    enabled = !disabled,
                                ) {
                                    Text("Label")
                                }
                            "Button" -> Button({}, modifier, enabled = !disabled) { Text("Label") }
                            "ElevatedButton" ->
                                ElevatedButton({}, modifier, enabled = !disabled) { Text("Label") }
                            "FilledTonalButton" ->
                                FilledTonalButton({}, modifier, enabled = !disabled) {
                                    Text("Label")
                                }
                            "OutlinedButton" ->
                                OutlinedButton({}, modifier, enabled = !disabled) { Text("Label") }
                            "TextButton" ->
                                TextButton({}, modifier, enabled = !disabled) { Text("Label") }
                            "AssistChip" ->
                                AssistChip({}, { Text("Label") }, modifier, enabled = !disabled)
                            "SuggestionChip" ->
                                SuggestionChip({}, { Text("Label") }, modifier, enabled = !disabled)
                            "FilterChip" ->
                                FilterChip(
                                    false,
                                    {},
                                    { Text("Label") },
                                    modifier,
                                    enabled = !disabled,
                                )
                            "InputChip" ->
                                InputChip(
                                    false,
                                    {},
                                    { Text("Label") },
                                    modifier,
                                    enabled = !disabled,
                                )
                            "Checkbox" -> Checkbox(false, {}, modifier, enabled = !disabled)
                            "Switch" -> Switch(false, {}, modifier, enabled = !disabled)
                            "RadioButton" -> RadioButton(false, {}, modifier, enabled = !disabled)
                            "TextField" ->
                                TextField(
                                    "Text",
                                    {},
                                    modifier,
                                    enabled = !disabled,
                                    label = { Text("Label") },
                                    textStyle = LocalTextStyle.current,
                                )
                            "OutlinedTextField" ->
                                OutlinedTextField(
                                    "Text",
                                    {},
                                    modifier,
                                    enabled = !disabled,
                                    label = { Text("Label") },
                                    textStyle = LocalTextStyle.current,
                                )
                        }
                    }
                }
            }
        }
        for (mode in listOf(false, true)) for (isDisabled in listOf(false, true)) for (name in
            listOf(
                "CircularProgressIndicator",
                "LinearProgressIndicator",
                "CircularWavyProgressIndicator",
                "LinearWavyProgressIndicator",
                "FloatingActionButton",
                "SmallFloatingActionButton",
                "MediumFloatingActionButton",
                "LargeFloatingActionButton",
                "ListItem",
                "ClickableListItem",
                "SelectedListItem",
                "CheckedListItem",
                "Button",
                "ElevatedButton",
                "FilledTonalButton",
                "OutlinedButton",
                "TextButton",
                "AssistChip",
                "SuggestionChip",
                "FilterChip",
                "InputChip",
                "Checkbox",
                "Switch",
                "RadioButton",
                "TextField",
                "OutlinedTextField",
            )) {
            if (
                isDisabled &&
                    (name.endsWith("FloatingActionButton") ||
                        name == "ListItem" ||
                        name.endsWith("ProgressIndicator"))
            )
                continue
            runOnIdle {
                variant = name
                disabled = isDisabled
                dark = mode
                isPlugin = true
            }
            val actual = onNodeWithTag("plugin").captureToImage().toPixelMap()
            runOnIdle { isPlugin = false }
            val expected = onNodeWithTag("native").captureToImage().toPixelMap()
            assertEquals(expected.width, actual.width, "$name width")
            assertEquals(expected.height, actual.height, "$name height")
            var mismatches = 0
            for (y in 0 until actual.height) for (x in 0 until actual.width) if (
                actual[x, y] != expected[x, y]
            )
                mismatches++
            assertTrue(
                mismatches < actual.width * actual.height * 0.005 + 2,
                "$name differs at $mismatches pixels, disabled=$isDisabled dark=$mode",
            )
        }
    }
}
