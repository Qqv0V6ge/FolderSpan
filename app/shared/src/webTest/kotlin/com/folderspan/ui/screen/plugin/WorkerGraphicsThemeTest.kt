package com.folderspan.ui.screen.plugin

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import com.folderspan.plugin.graphics.host.PluginGraphicsTheme
import com.folderspan.plugin.graphics.host.decodeWorkerGraphicsTheme
import com.folderspan.plugin.graphics.host.encodeWorkerGraphicsTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WorkerGraphicsThemeTest {
    private fun theme(style: TextStyle) = PluginGraphicsTheme(
        Color.White, Color.Black, Color.Gray, listOf(Color.Blue), Color.Green,
        Color.Red, Color.White, Color.Blue, Color.Yellow, style, false,
    )

    @Test
    fun preservesMaterialTypographyAndNamedLineHeightStyles() {
        val material = theme(Typography().bodySmall)
        assertEquals(material, decodeWorkerGraphicsTheme(encodeWorkerGraphicsTheme(material)))
        val alignments = listOf(LineHeightStyle.Alignment.Top, LineHeightStyle.Alignment.Center,
            LineHeightStyle.Alignment.Proportional, LineHeightStyle.Alignment.Bottom)
        val trims = listOf(LineHeightStyle.Trim.FirstLineTop, LineHeightStyle.Trim.LastLineBottom,
            LineHeightStyle.Trim.Both, LineHeightStyle.Trim.None)
        val modes = listOf(LineHeightStyle.Mode.Fixed, LineHeightStyle.Mode.Minimum, LineHeightStyle.Mode.Tight)
        for (alignment in alignments) for (trim in trims) for (mode in modes) {
            val value = theme(material.textStyle.copy(lineHeightStyle = LineHeightStyle(alignment, trim, mode)))
            assertEquals(value, decodeWorkerGraphicsTheme(encodeWorkerGraphicsTheme(value)))
        }
        val unspecified = theme(TextStyle.Default)
        assertEquals(unspecified, decodeWorkerGraphicsTheme(encodeWorkerGraphicsTheme(unspecified)))
    }

    @Test
    fun stillRejectsFieldsWithoutATransferPolicy() {
        assertFailsWith<IllegalArgumentException> {
            encodeWorkerGraphicsTheme(theme(Typography().bodySmall.copy(shadow = Shadow(Color.Red))))
        }
        assertFailsWith<IllegalStateException> {
            encodeWorkerGraphicsTheme(theme(TextStyle(lineHeightStyle = LineHeightStyle(
                LineHeightStyle.Alignment(0.25f), LineHeightStyle.Trim.None,
            ))))
        }
    }
}
