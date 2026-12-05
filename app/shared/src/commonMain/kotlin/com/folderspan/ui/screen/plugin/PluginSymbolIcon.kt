package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.Canvas
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import com.folderspan.composeapp.generated.resources.*
import org.jetbrains.compose.resources.Font

@Composable
internal fun PluginSymbolIcon(
    glyph: String,
    style: String,
    filled: Boolean,
    modifier: Modifier,
    contentDescription: String?,
    tint: Color = LocalContentColor.current,
) {
    val resource =
        when (style) {
            "rounded" ->
                if (filled) Res.font.material_symbols_rounded_filled
                else Res.font.material_symbols_rounded_outlined
            "sharp" ->
                if (filled) Res.font.material_symbols_sharp_filled
                else Res.font.material_symbols_sharp_outlined
            else ->
                if (filled) Res.font.material_symbols_outlined_filled
                else Res.font.material_symbols_outlined_outlined
        }
    val family = FontFamily(Font(resource))
    val measurer = rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription?.let { this.contentDescription = it } }) {
        val text =
            measurer.measure(
                glyph,
                TextStyle(color = tint, fontFamily = family, fontSize = size.minDimension.toSp()),
            )
        drawText(
            text,
            topLeft =
                Offset((size.width - text.size.width) / 2, (size.height - text.size.height) / 2),
        )
    }
}
