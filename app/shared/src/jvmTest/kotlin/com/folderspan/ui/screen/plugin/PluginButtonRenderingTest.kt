package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.validatePluginUiTree
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
class PluginButtonRenderingTest {
    private val variants = listOf("Button", "ElevatedButton", "FilledTonalButton", "OutlinedButton", "TextButton")

    @Test
    fun overriddenBackgroundUsesMatchingThemeContentUnlessExplicitlySet() = runComposeUiTest {
        var variant by mutableStateOf("Button")
        var background by mutableStateOf<String?>(null)
        var foreground by mutableStateOf<String?>(null)
        var enabled by mutableStateOf(true)
        var dark by mutableStateOf(false)
        var expected = Color.Unspecified
        setContent {
            val scheme = if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = scheme) {
                val defaults = when (variant) {
                    "ElevatedButton" -> ButtonDefaults.elevatedButtonColors()
                    "FilledTonalButton" -> ButtonDefaults.filledTonalButtonColors()
                    "OutlinedButton" -> ButtonDefaults.outlinedButtonColors()
                    "TextButton" -> ButtonDefaults.textButtonColors()
                    else -> ButtonDefaults.buttonColors()
                }
                expected = when {
                    !enabled -> defaults.disabledContentColor
                    foreground != null -> scheme.tertiary
                    background == "secondary" -> scheme.onSecondary
                    background == "surfaceVariant" -> scheme.onSurfaceVariant
                    background == "primary" -> scheme.onPrimary
                    else -> defaults.contentColor
                }
                val tree = validatePluginUiTree(buildJsonObject {
                    put("type", variant)
                    put("onClick", "click")
                    put("enabled", enabled)
                    putJsonObject("colors") {
                        background?.let { put("containerColor", it) }
                        foreground?.let { put("contentColor", it) }
                    }
                    putJsonObject("slots") { putJsonObject("content") { put("type", "Text"); put("text", "选项") } }
                }, emptySet())
                PluginUiRenderer(tree, emptyMap(), {})
            }
        }
        for (isDark in listOf(false, true)) for (type in variants) {
            for (container in listOf(null, "secondary", "surfaceVariant", "primary", "#123456", "transparent")) {
                for (explicit in listOf(false, true)) {
                    runOnIdle { dark = isDark; variant = type; background = container; foreground = if (explicit) "tertiary" else null; enabled = true }
                    val layouts = mutableListOf<TextLayoutResult>()
                    onNodeWithText("选项", useUnmergedTree = true)
                        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                    runOnIdle { assertEquals(expected, layouts.single().layoutInput.style.color, "$type/$container/$isDark/$explicit") }
                }
            }
            runOnIdle { enabled = false; background = "secondary"; foreground = "tertiary" }
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText("选项", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            runOnIdle { assertEquals(expected, layouts.single().layoutInput.style.color, "$type disabled") }
        }
    }

    @Test
    fun expressiveButtonsKeepTextWhenHeightIsConstrained() = runComposeUiTest {
        var variant by mutableStateOf("Button")
        var size by mutableStateOf("large")
        var dark by mutableStateOf(false)
        var explicitPadding by mutableStateOf(false)
        setContent {
            val scheme = if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = scheme) {
                Box(Modifier.size(390.dp, 100.dp).background(scheme.surface).testTag("preview")) {
                    val tree = validatePluginUiTree(buildJsonObject {
                        put("type", variant)
                        put("size", size)
                        if (explicitPadding) putJsonObject("contentPadding") { put("bottom", 16) }
                        if (variant.endsWith("ToggleButton")) {
                            put("checked", true)
                            put("onCheckedChange", "change")
                        } else put("onClick", "click")
                        putJsonArray("modifier") {
                            add(buildJsonObject { put("op", "fillMaxWidth"); put("fraction", 1) })
                            add(buildJsonObject { put("op", "height"); put("value", 56) })
                        }
                        putJsonObject("slots") { putJsonObject("content") {
                            put("type", "Text"); put("text", "生成文件"); put("typography", "titleMedium")
                        } }
                    }, emptySet())
                    PluginUiRenderer(tree, emptyMap(), {})
                }
            }
        }
        val toggles = listOf("ToggleButton", "ElevatedToggleButton", "TonalToggleButton", "OutlinedToggleButton")
        for (isDark in listOf(false, true)) for (type in variants + toggles) {
            for (buttonSize in listOf("small", "medium", "large", "extraLarge")) {
                runOnIdle { dark = isDark; variant = type; size = buttonSize }
                val layouts = mutableListOf<TextLayoutResult>()
                onNodeWithText("生成文件", useUnmergedTree = true).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                assertTrue(layouts.single().size.height > 0, "$type/$buttonSize text has no height")
                assertFalse(layouts.single().didOverflowHeight, "$type/$buttonSize text is clipped")
            }
            if (type == "Button") {
                val output = Path.of("build/reports/plugin-button-rendering").also(Files::createDirectories)
                Files.write(output.resolve("${if (isDark) "dark" else "light"}.png"),
                    encodeImage(onNodeWithTag("preview").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
            }
            runOnIdle { explicitPadding = true }
            val bounds = onNodeWithText("生成文件", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(40f, bounds.top.value + bounds.bottom.value, 1f, "$type explicit padding")
            runOnIdle { explicitPadding = false }
        }
    }
}
