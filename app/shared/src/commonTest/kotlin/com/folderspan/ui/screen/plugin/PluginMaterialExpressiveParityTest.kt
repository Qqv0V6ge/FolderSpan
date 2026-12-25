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
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMaterialExpressiveParityTest : PlatformUiTest() {
    @Test
    fun everyButtonSizeAndIconWidthUsesNativeExpressiveDefaults() =
        runComposeUiTest(testTimeout = 10.minutes) {
            val buttons =
                listOf(
                    "Button",
                    "ElevatedButton",
                    "FilledTonalButton",
                    "OutlinedButton",
                    "TextButton",
                    "ToggleButton",
                    "ElevatedToggleButton",
                    "TonalToggleButton",
                    "OutlinedToggleButton",
                )
            val icons =
                listOf(
                    "IconButton",
                    "FilledIconButton",
                    "FilledTonalIconButton",
                    "OutlinedIconButton",
                    "IconToggleButton",
                    "FilledIconToggleButton",
                    "FilledTonalIconToggleButton",
                    "OutlinedIconToggleButton",
                )
            var variant by mutableStateOf("Button")
            var size by mutableStateOf("small")
            var width by mutableStateOf("uniform")
            var dark by mutableStateOf(false)
            var enabled by mutableStateOf(true)
            var plugin by mutableStateOf(true)
            var checked by mutableStateOf(true)
            fun tree() =
                validatePluginUiTree(
                        buildJsonObject {
                            put("type", variant)
                            put("key", "button")
                            put("size", size)
                            put("enabled", enabled)
                            if (variant in icons || !variant.endsWith("ToggleButton"))
                                put("expressive", true)
                            if (variant in icons) put("widthOption", width)
                            if (variant.endsWith("ToggleButton")) {
                                put("checked", checked)
                                put("onCheckedChange", "change")
                            } else put("onClick", "click")
                            putJsonObject("slots") {
                                putJsonObject("content") {
                                    put("type", "Text")
                                    put("text", "Label")
                                }
                            }
                            putJsonArray("modifier") {
                                add(
                                    buildJsonObject {
                                        put("op", "semantics")
                                        putJsonObject("value") { put("testTag", "plugin") }
                                    }
                                )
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
                        Box(Modifier.width(600.dp).height(220.dp).clipToBounds()) {
                            if (plugin) PluginUiRenderer(tree(), emptyMap(), {})
                            else NativeButton(variant, size, width, enabled, checked)
                        }
                    }
                }
            }
            for (mode in listOf(false, true)) for (active in listOf(false, true)) {
                for (name in buttons + icons) for (sizeName in
                    listOf("extraSmall", "small", "medium", "large", "extraLarge")) {
                    for (widthName in
                        if (name in icons) listOf("narrow", "uniform", "wide")
                        else listOf("uniform")) {
                        for (selected in
                            if (name.endsWith("ToggleButton")) listOf(false, true)
                            else listOf(false)) {
                            runOnIdle {
                                variant = name
                                size = sizeName
                                width = widthName
                                dark = mode
                                enabled = active
                                plugin = true
                                checked = selected
                            }
                            val actual = onNodeWithTag("plugin").captureToImage().toPixelMap()
                            runOnIdle { plugin = false }
                            val expected = onNodeWithTag("native").captureToImage().toPixelMap()
                            val label =
                                "$name $sizeName $widthName enabled=$active dark=$mode checked=$selected"
                            assertEquals(expected.width, actual.width, "$label width")
                            assertEquals(expected.height, actual.height, "$label height")
                            var different = 0
                            val samples = mutableListOf<String>()
                            for (y in 0 until actual.height) for (x in 0 until actual.width) {
                                if (actual[x, y] != expected[x, y]) {
                                    different++
                                    if (samples.size < 8)
                                        samples +=
                                            "$x,$y actual=${actual[x, y]} expected=${expected[x, y]}"
                                }
                            }
                            assertTrue(
                                different < actual.width * actual.height * 0.005 + 2,
                                "$label differs at $different pixels: $samples",
                            )
                        }
                    }
                }
            }
        }

    @Composable
    private fun NativeButton(
        name: String,
        size: String,
        width: String,
        enabled: Boolean,
        checked: Boolean,
    ) {
        val modifier = Modifier.testTag("native")
        val height =
            when (size) {
                "extraSmall" -> ButtonDefaults.ExtraSmallContainerHeight
                "medium" -> ButtonDefaults.MediumContainerHeight
                "large" -> ButtonDefaults.LargeContainerHeight
                "extraLarge" -> ButtonDefaults.ExtraLargeContainerHeight
                else -> ButtonDefaults.MinHeight
            }
        if (name.contains("Icon")) {
            val widthOption =
                when (width) {
                    "narrow" -> IconButtonDefaults.IconButtonWidthOption.Narrow
                    "wide" -> IconButtonDefaults.IconButtonWidthOption.Wide
                    else -> IconButtonDefaults.IconButtonWidthOption.Uniform
                }
            val dimensions =
                when (size) {
                    "extraSmall" -> IconButtonDefaults.extraSmallContainerSize(widthOption)
                    "medium" -> IconButtonDefaults.mediumContainerSize(widthOption)
                    "large" -> IconButtonDefaults.largeContainerSize(widthOption)
                    "extraLarge" -> IconButtonDefaults.extraLargeContainerSize(widthOption)
                    else -> IconButtonDefaults.smallContainerSize(widthOption)
                }
            val shape =
                when {
                    name.startsWith("Filled") -> IconButtonDefaults.filledShape
                    name.startsWith("Outlined") -> IconButtonDefaults.outlinedShape
                    else -> IconButtonDefaults.standardShape
                }
            val actual = modifier.size(dimensions)
            when (name) {
                "IconButton" ->
                    IconButton(
                        onClick = {},
                        shapes = IconButtonDefaults.shapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
                "FilledIconButton" ->
                    FilledIconButton(
                        onClick = {},
                        shapes = IconButtonDefaults.shapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
                "FilledTonalIconButton" ->
                    FilledTonalIconButton(
                        onClick = {},
                        shapes = IconButtonDefaults.shapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
                "OutlinedIconButton" ->
                    OutlinedIconButton(
                        onClick = {},
                        shapes = IconButtonDefaults.shapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
                "IconToggleButton" ->
                    IconToggleButton(
                        checked = checked,
                        onCheckedChange = {},
                        shapes = IconButtonDefaults.toggleableShapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
                "FilledIconToggleButton" ->
                    FilledIconToggleButton(
                        checked = checked,
                        onCheckedChange = {},
                        shapes = IconButtonDefaults.toggleableShapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
                "FilledTonalIconToggleButton" ->
                    FilledTonalIconToggleButton(
                        checked = checked,
                        onCheckedChange = {},
                        shapes = IconButtonDefaults.toggleableShapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
                "OutlinedIconToggleButton" ->
                    OutlinedIconToggleButton(
                        checked = checked,
                        onCheckedChange = {},
                        shapes = IconButtonDefaults.toggleableShapes(shape = shape),
                        modifier = actual,
                        enabled = enabled,
                    ) {
                        Text("Label")
                    }
            }
        } else {
            val actual = modifier.heightIn(min = height)
            ProvideTextStyle(ButtonDefaults.textStyleFor(height)) {
                when (name) {
                    "Button" ->
                        Button(
                            onClick = {},
                            shapes = ButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "ElevatedButton" ->
                        ElevatedButton(
                            onClick = {},
                            shapes = ButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "FilledTonalButton" ->
                        FilledTonalButton(
                            onClick = {},
                            shapes = ButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "OutlinedButton" ->
                        OutlinedButton(
                            onClick = {},
                            shapes = ButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "TextButton" ->
                        TextButton(
                            onClick = {},
                            shapes = ButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "ToggleButton" ->
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = {},
                            shapes = ToggleButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "ElevatedToggleButton" ->
                        ElevatedToggleButton(
                            checked = checked,
                            onCheckedChange = {},
                            shapes = ToggleButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "TonalToggleButton" ->
                        TonalToggleButton(
                            checked = checked,
                            onCheckedChange = {},
                            shapes = ToggleButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                    "OutlinedToggleButton" ->
                        OutlinedToggleButton(
                            checked = checked,
                            onCheckedChange = {},
                            shapes = ToggleButtonDefaults.shapesFor(height),
                            modifier = actual,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.contentPaddingFor(height),
                        ) {
                            Text("Label")
                        }
                }
            }
        }
    }
}
