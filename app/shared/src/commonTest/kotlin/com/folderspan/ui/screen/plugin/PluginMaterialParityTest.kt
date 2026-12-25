@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMaterialParityTest : PlatformUiTest() {
    @Test
    fun buttonsChipsFieldsAndSelectionControlsMatchNativePixelsAndBounds() =
        runComposeUiTest(testTimeout = 5.minutes) {
            var variant by mutableStateOf("Button")
            var disabled by mutableStateOf(false)
            var dark by mutableStateOf(false)
            var isPlugin by mutableStateOf(true)
            val events = mutableListOf<PluginNodeEvent>()
            fun tree() =
                validatePluginUiTree(
                        buildJsonObject {
                            put("type", if (variant.endsWith("ListItem")) "ListItem" else variant)
                            put("key", "component")
                            if (
                                !variant.endsWith("FloatingActionButton") &&
                                    variant != "ListItem" &&
                                    variant != "Badge" &&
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
                                "Badge" ->
                                    putJsonObject("slots") {
                                        putJsonObject("content") {
                                            put("type", "Text")
                                            put("text", "Label")
                                        }
                                    }
                                "TriStateCheckbox" -> {
                                    put("state", "indeterminate")
                                    put("onClick", "click")
                                }
                                "Slider",
                                "RangeSlider" -> {
                                    if (variant == "Slider") put("value", 0.4)
                                    else
                                        put(
                                            "value",
                                            JsonArray(
                                                listOf(JsonPrimitive(0.2), JsonPrimitive(0.8))
                                            ),
                                        )
                                    put("onValueChange", "change")
                                }
                                "IconToggleButton",
                                "FilledIconToggleButton",
                                "FilledTonalIconToggleButton",
                                "OutlinedIconToggleButton",
                                "ToggleButton",
                                "ElevatedToggleButton",
                                "TonalToggleButton",
                                "OutlinedToggleButton" -> {
                                    put("checked", true)
                                    put("onCheckedChange", "change")
                                    putJsonObject("slots") {
                                        putJsonObject("content") {
                                            put("type", "Text")
                                            put("text", "Label")
                                        }
                                    }
                                }

                                "CircularWavyProgressIndicator",
                                "LinearWavyProgressIndicator" -> {
                                    put("progress", 0.4)
                                    put("waveSpeed", 0)
                                }
                                "CircularProgressIndicator",
                                "LinearProgressIndicator" -> put("progress", 0.4)
                                "ListItem",
                                "ClickableListItem",
                                "SelectedListItem",
                                "CheckedListItem" -> {
                                    if (variant == "CheckedListItem") {
                                        put("checked", true)
                                        put("onCheckedChange", "change")
                                    } else if (
                                        variant != "ListItem" &&
                                            !variant.endsWith("ProgressIndicator")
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
                                    if (
                                        variant == "FilterChip" ||
                                            variant == "ElevatedFilterChip" ||
                                            variant == "InputChip"
                                    )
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
                    // Match the renderer page ambient before comparing Native component defaults.
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                        Box(Modifier.width(400.dp).height(180.dp).clipToBounds()) {
                            if (isPlugin) PluginUiRenderer(tree(), emptyMap(), events::add)
                            else {
                                val modifier = Modifier.testTag("native")
                                when (variant) {
                                    "Badge" -> Badge(modifier) { Text("Label") }
                                    "TriStateCheckbox" ->
                                        TriStateCheckbox(
                                            ToggleableState.Indeterminate,
                                            {},
                                            modifier,
                                            enabled = !disabled,
                                        )
                                    "Slider" -> Slider(0.4f, {}, modifier, enabled = !disabled)
                                    "RangeSlider" ->
                                        RangeSlider(0.2f..0.8f, {}, modifier, enabled = !disabled)
                                    "ElevatedAssistChip" ->
                                        ElevatedAssistChip(
                                            {},
                                            { Text("Label") },
                                            modifier,
                                            enabled = !disabled,
                                        )
                                    "ElevatedSuggestionChip" ->
                                        ElevatedSuggestionChip(
                                            {},
                                            { Text("Label") },
                                            modifier,
                                            enabled = !disabled,
                                        )
                                    "ElevatedFilterChip" ->
                                        ElevatedFilterChip(
                                            false,
                                            {},
                                            { Text("Label") },
                                            modifier,
                                            enabled = !disabled,
                                        )
                                    "Card" -> Card({}, modifier, enabled = !disabled) { Text("Label") }
                                    "ElevatedCard" ->
                                        ElevatedCard({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "OutlinedCard" ->
                                        OutlinedCard({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "IconButton" ->
                                        IconButton({}, modifier, enabled = !disabled) { Text("Label") }
                                    "FilledIconButton" ->
                                        FilledIconButton({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "FilledTonalIconButton" ->
                                        FilledTonalIconButton({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "OutlinedIconButton" ->
                                        OutlinedIconButton({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "IconToggleButton" ->
                                        IconToggleButton(true, {}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "FilledIconToggleButton" ->
                                        FilledIconToggleButton(
                                            true,
                                            {},
                                            modifier,
                                            enabled = !disabled,
                                        ) {
                                            Text("Label")
                                        }
                                    "FilledTonalIconToggleButton" ->
                                        FilledTonalIconToggleButton(
                                            true,
                                            {},
                                            modifier,
                                            enabled = !disabled,
                                        ) {
                                            Text("Label")
                                        }
                                    "OutlinedIconToggleButton" ->
                                        OutlinedIconToggleButton(
                                            true,
                                            {},
                                            modifier,
                                            enabled = !disabled,
                                        ) {
                                            Text("Label")
                                        }
                                    "ToggleButton",
                                    "ElevatedToggleButton",
                                    "TonalToggleButton",
                                    "OutlinedToggleButton" ->
                                        ProvideTextStyle(
                                            ButtonDefaults.textStyleFor(ButtonDefaults.MinHeight)
                                        ) {
                                            when (variant) {
                                                "ToggleButton" ->
                                                    ToggleButton(
                                                        true,
                                                        {},
                                                        modifier,
                                                        enabled = !disabled,
                                                    ) {
                                                        Text("Label")
                                                    }
                                                "ElevatedToggleButton" ->
                                                    ElevatedToggleButton(
                                                        true,
                                                        {},
                                                        modifier,
                                                        enabled = !disabled,
                                                    ) {
                                                        Text("Label")
                                                    }
                                                "TonalToggleButton" ->
                                                    TonalToggleButton(
                                                        true,
                                                        {},
                                                        modifier,
                                                        enabled = !disabled,
                                                    ) {
                                                        Text("Label")
                                                    }
                                                else ->
                                                    OutlinedToggleButton(
                                                        true,
                                                        {},
                                                        modifier,
                                                        enabled = !disabled,
                                                    ) {
                                                        Text("Label")
                                                    }
                                            }
                                        }
                                    "CircularProgressIndicator" ->
                                        CircularProgressIndicator(
                                            progress = { 0.4f },
                                            modifier = modifier,
                                        )
                                    "LinearProgressIndicator" ->
                                        LinearProgressIndicator(
                                            progress = { 0.4f },
                                            modifier = modifier,
                                        )
                                    "CircularWavyProgressIndicator" ->
                                        CircularWavyProgressIndicator(
                                            progress = { 0.4f },
                                            modifier = modifier,
                                            waveSpeed = 0.dp,
                                        )
                                    "LinearWavyProgressIndicator" ->
                                        LinearWavyProgressIndicator(
                                            progress = { 0.4f },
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
                                        ListItem(
                                            headlineContent = { Text("Label") },
                                            modifier = modifier,
                                        )
                                    "ClickableListItem" ->
                                        ListItem(
                                            onClick = {},
                                            modifier = modifier,
                                            enabled = !disabled,
                                        ) {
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
                                    "Button" ->
                                        Button({}, modifier, enabled = !disabled) { Text("Label") }
                                    "ElevatedButton" ->
                                        ElevatedButton({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "FilledTonalButton" ->
                                        FilledTonalButton({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "OutlinedButton" ->
                                        OutlinedButton({}, modifier, enabled = !disabled) {
                                            Text("Label")
                                        }
                                    "TextButton" ->
                                        TextButton({}, modifier, enabled = !disabled) { Text("Label") }
                                    "AssistChip" ->
                                        AssistChip({}, { Text("Label") }, modifier, enabled = !disabled)
                                    "SuggestionChip" ->
                                        SuggestionChip(
                                            {},
                                            { Text("Label") },
                                            modifier,
                                            enabled = !disabled,
                                        )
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
                                    "RadioButton" ->
                                        RadioButton(false, {}, modifier, enabled = !disabled)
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
            }
            for (mode in listOf(false, true)) for (isDisabled in listOf(false, true)) for (name in
                listOf(
                    "Badge",
                    "TriStateCheckbox",
                    "Slider",
                    "RangeSlider",
                    "ElevatedAssistChip",
                    "ElevatedSuggestionChip",
                    "ElevatedFilterChip",
                    "Card",
                    "ElevatedCard",
                    "OutlinedCard",
                    "IconButton",
                    "FilledIconButton",
                    "FilledTonalIconButton",
                    "OutlinedIconButton",
                    "IconToggleButton",
                    "FilledIconToggleButton",
                    "FilledTonalIconToggleButton",
                    "OutlinedIconToggleButton",
                    "ToggleButton",
                    "ElevatedToggleButton",
                    "TonalToggleButton",
                    "OutlinedToggleButton",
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
                            name == "Badge" ||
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
                runOnIdle { isPlugin = true }
                if (
                    name !in
                        setOf(
                            "Badge",
                            "ListItem",
                            "Slider",
                            "RangeSlider",
                            "TextField",
                            "OutlinedTextField",
                        ) && !name.endsWith("ProgressIndicator")
                ) {
                    events.clear()
                    onNodeWithTag("plugin").performClick()
                    if (isDisabled) assertTrue(events.isEmpty(), "$name disabled click")
                    else {
                        assertEquals(1, events.size, "$name click count")
                        val changesChecked =
                            name in setOf("Switch", "Checkbox", "CheckedListItem") ||
                                name.endsWith("ToggleButton")
                        assertEquals(
                            if (changesChecked) "onCheckedChange" else "onClick",
                            events.single().eventName,
                            name,
                        )
                        assertEquals(
                            if (changesChecked) JsonPrimitive(name in setOf("Switch", "Checkbox"))
                            else JsonNull,
                            events.single().value,
                            "$name native event value",
                        )
                    }
                }
            }
        }

    @Test
    fun appBarsNavigationAndDividersMatchNativePixelsAndBounds() = runComposeUiTest {
        var variant by mutableStateOf("TopAppBar")
        var dark by mutableStateOf(false)
        var isPlugin by mutableStateOf(true)
        fun text() = buildJsonObject {
            put("type", "Text")
            put("text", "Label")
        }
        fun tree() =
            validatePluginUiTree(
                    buildJsonObject {
                        put("type", variant)
                        put("key", "component")
                        putJsonArray("modifier") {
                            add(
                                buildJsonObject {
                                    put("op", "semantics")
                                    putJsonObject("value") { put("testTag", "plugin") }
                                }
                            )
                        }
                        if (variant.endsWith("TopAppBar"))
                            putJsonObject("slots") { put("title", text()) }
                        else if (variant == "BottomAppBar")
                            putJsonObject("slots") { put("content", text()) }
                        else if (
                            variant in
                                listOf("NavigationBar", "ShortNavigationBar", "NavigationRail")
                        ) {
                            putJsonArray("children") {
                                add(
                                    buildJsonObject {
                                        put("type", variant + "Item")
                                        put("key", "item")
                                        put("selected", true)
                                        put("onClick", "select")
                                        putJsonObject("slots") {
                                            put("icon", text())
                                            put("label", text())
                                        }
                                    }
                                )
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
                // Match the renderer page ambient before comparing Native component defaults.
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    Box(Modifier.width(400.dp).height(600.dp)) {
                        if (isPlugin) PluginUiRenderer(tree(), emptyMap(), {})
                        else {
                            val modifier = Modifier.testTag("native")
                            when (variant) {
                                "TopAppBar" -> TopAppBar({ Text("Label") }, modifier)
                                "CenterAlignedTopAppBar" ->
                                    CenterAlignedTopAppBar({ Text("Label") }, modifier)
                                "MediumTopAppBar" -> MediumTopAppBar({ Text("Label") }, modifier)
                                "LargeTopAppBar" -> LargeTopAppBar({ Text("Label") }, modifier)
                                "MediumFlexibleTopAppBar" ->
                                    MediumFlexibleTopAppBar({ Text("Label") }, modifier)
                                "LargeFlexibleTopAppBar" ->
                                    LargeFlexibleTopAppBar({ Text("Label") }, modifier)
                                "BottomAppBar" -> BottomAppBar(modifier) { Text("Label") }
                                "NavigationBar" ->
                                    NavigationBar(modifier) {
                                        NavigationBarItem(
                                            true,
                                            {},
                                            { Text("Label") },
                                            label = { Text("Label") },
                                        )
                                    }
                                "ShortNavigationBar" ->
                                    ShortNavigationBar(modifier) {
                                        ShortNavigationBarItem(
                                            true,
                                            {},
                                            { Text("Label") },
                                            label = { Text("Label") },
                                        )
                                    }
                                "NavigationRail" ->
                                    NavigationRail(modifier) {
                                        NavigationRailItem(
                                            true,
                                            {},
                                            { Text("Label") },
                                            label = { Text("Label") },
                                        )
                                    }
                                "HorizontalDivider" -> HorizontalDivider(modifier)
                                "VerticalDivider" -> VerticalDivider(modifier)
                            }
                        }
                    }
                }
            }
        }
        for (mode in listOf(false, true)) for (name in
            listOf(
                "TopAppBar",
                "CenterAlignedTopAppBar",
                "MediumTopAppBar",
                "LargeTopAppBar",
                "MediumFlexibleTopAppBar",
                "LargeFlexibleTopAppBar",
                "BottomAppBar",
                "NavigationBar",
                "ShortNavigationBar",
                "NavigationRail",
                "HorizontalDivider",
                "VerticalDivider",
            )) {
            runOnIdle {
                variant = name
                dark = mode
                isPlugin = true
            }
            val actual = onNodeWithTag("plugin").captureToImage().toPixelMap()
            runOnIdle { isPlugin = false }
            val expected = onNodeWithTag("native").captureToImage().toPixelMap()
            assertEquals(expected.width, actual.width, "$name width")
            assertEquals(expected.height, actual.height, "$name height")
            var mismatches = 0
            for (y in 0 until actual.height) for (x in 0 until actual.width) {
                if (actual[x, y] != expected[x, y]) mismatches++
            }
            assertTrue(
                mismatches < actual.width * actual.height * 0.005 + 2,
                "$name differs at $mismatches pixels, dark=$mode",
            )
        }
    }
}
