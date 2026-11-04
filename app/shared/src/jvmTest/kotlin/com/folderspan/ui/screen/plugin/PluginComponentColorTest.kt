package com.folderspan.ui.screen.plugin

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import com.folderspan.plugin.validatePluginUiTree
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginComponentColorTest {
    @Test
    fun cardAndIconAndToggleContentFollowsOverriddenBackgroundInBothThemes() = runComposeUiTest {
        val variants = listOf("Card", "ElevatedCard", "OutlinedCard", "ToggleButton", "ElevatedToggleButton",
            "TonalToggleButton", "OutlinedToggleButton", "IconButton", "FilledIconButton", "FilledTonalIconButton",
            "OutlinedIconButton", "IconToggleButton", "FilledIconToggleButton", "FilledTonalIconToggleButton",
            "OutlinedIconToggleButton")
        var variant by mutableStateOf("Card")
        var checked by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var dark by mutableStateOf(false)
        var background by mutableStateOf<String?>(null)
        var explicit by mutableStateOf(false)
        var explicitDisabled by mutableStateOf(false)
        setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                val tree = validatePluginUiTree(buildJsonObject {
                    put("type", variant)
                    put("enabled", enabled)
                    if (variant.endsWith("ToggleButton")) {
                        put("checked", checked)
                        put("onCheckedChange", "change")
                    } else put("onClick", "click")
                    putJsonObject("colors") {
                        background?.let { put(if (checked) "checkedContainerColor" else "containerColor", it) }
                        if (explicit) put(if (checked) "checkedContentColor" else "contentColor", "tertiary")
                        if (explicitDisabled) put("disabledContentColor", "error")
                    }
                    putJsonObject("slots") { putJsonObject("content") { put("type", "Text"); put("text", "标签") } }
                }, emptySet())
                PluginUiRenderer(tree, emptyMap(), {})
            }
        }
        fun textColor(): Color {
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText("标签", useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            return layouts.single().layoutInput.style.color
        }
        for (isDark in listOf(false, true)) for (type in variants) {
            for (selected in if (type.endsWith("ToggleButton")) listOf(false, true) else listOf(false)) {
                runOnIdle { dark = isDark; variant = type; checked = selected; enabled = true
                    background = null; explicit = false; explicitDisabled = false }
                val defaults = textColor()
                runOnIdle { enabled = false }
                val disabledDefaults = textColor()
                val scheme = if (isDark) darkColorScheme() else lightColorScheme()
                for (container in listOf("primary", "surfaceVariant", "#123456", "transparent")) {
                    runOnIdle { background = container; enabled = true; explicit = false }
                    val expected = when (container) {
                        "primary" -> scheme.onPrimary
                        "surfaceVariant" -> scheme.onSurfaceVariant
                        else -> defaults
                    }
                    assertEquals(expected, textColor(), "$type/$selected/$isDark/$container")
                    runOnIdle { explicit = true }
                    assertEquals(scheme.tertiary, textColor(), "$type explicit")
                }
                runOnIdle { enabled = false }
                assertEquals(disabledDefaults, textColor(), "$type disabled")
                runOnIdle { explicitDisabled = true }
                assertEquals(scheme.error, textColor(), "$type explicit disabled")
            }
        }
    }
}
