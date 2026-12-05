package com.folderspan.ui.screen.plugin

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.folderspan.pluginDevtoolsTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginDevtoolsThemeTest {
    @Test
    fun exportsActualSoftwareColorsAndResolvedDarkMode() {
        val colors = lightColorScheme(primary = Color(0xff123456), surface = Color(0xfff8f1e8), outline = Color(0xff01020a))
        val theme = pluginDevtoolsTheme(colors, dark = true)
        assertEquals(JsonPrimitive(true), theme["dark"])
        val tokens = theme.getValue("colors").jsonObject
        assertEquals(JsonPrimitive("#123456"), tokens["primary"])
        assertEquals(JsonPrimitive("#f8f1e8"), tokens["surface"])
        assertEquals(JsonPrimitive("#01020a"), tokens["outline"])
        assertEquals(24, tokens.size)
        assertTrue(tokens.values.all { Regex("#[0-9a-f]{6}").matches(it.jsonPrimitive.content) })
        assertEquals(JsonPrimitive(false), pluginDevtoolsTheme(colors, dark = false)["dark"])
    }
}
