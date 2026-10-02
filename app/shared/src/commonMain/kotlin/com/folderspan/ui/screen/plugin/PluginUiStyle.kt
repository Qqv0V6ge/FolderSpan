package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.*

internal val LocalPluginViewportWidth = compositionLocalOf { 0.0 }
internal fun JsonObject.string(name: String, fallback: String = "") = (this[name] as? JsonPrimitive)?.content ?: fallback
internal fun JsonObject.number(name: String, fallback: Float = 0f) = (this[name] as? JsonPrimitive)?.floatOrNull ?: fallback
internal fun JsonObject.flag(name: String, fallback: Boolean = false) = (this[name] as? JsonPrimitive)?.booleanOrNull ?: fallback
internal fun pluginColor(value: String, colors: ColorScheme, fallback: Color = colors.onSurface): Color = when (value) {
    "primary" -> colors.primary; "secondary" -> colors.secondary; "tertiary" -> colors.tertiary
    "error" -> colors.error; "onSurfaceVariant" -> colors.onSurfaceVariant; "surface" -> colors.surface
    "surfaceVariant" -> colors.surfaceVariant; "outline" -> colors.outline; "transparent" -> Color.Transparent
    else -> if (value.startsWith('#')) {
        val hex = value.drop(1).let { if (it.length <= 4) it.map { c -> "$c$c" }.joinToString("") else it }
        val rgb = hex.take(6).toLong(16)
        val alpha = if (hex.length == 8) hex.takeLast(2).toLong(16) else 255L
        Color((alpha shl 24) or rgb)
    } else fallback
}
internal class PluginStyle(val props: JsonObject, private val colors: ColorScheme, private val inheritedColor: Color, private val defaultShape: Shape) {
    val shape get() = shape(defaultShape)
    fun shape(fallback: Shape): Shape = if ("borderRadius" in props) RoundedCornerShape(props.number("borderRadius").dp) else fallback
    val color get() = pluginColor(props.string("color"), colors, inheritedColor)
    val background get() = pluginColor(props.string("backgroundColor"), colors, colors.surface)
    val overflow get() = if (props.string("textOverflow") == "ellipsis") TextOverflow.Ellipsis else TextOverflow.Clip
    val maxLines get() = props.number("maxLines", Int.MAX_VALUE.toFloat()).toInt().coerceAtLeast(1)
    private fun spacing(key: String) = when (props.string(key)) {
        "xs" -> 4.dp; "sm" -> 8.dp; "md" -> 16.dp; "lg" -> 24.dp; "xl" -> 32.dp; else -> props.number(key).dp
    }
    fun gap(axis: String = "gap") = if (axis in props) spacing(axis) else spacing("gap")
    fun textStyle(base: TextStyle): TextStyle = base.copy(
        color = if ("color" in props) color else base.color,
        fontSize = if ("fontSize" in props) props.number("fontSize").sp else base.fontSize,
        fontWeight = if ("fontWeight" in props) FontWeight(props.number("fontWeight").toInt()) else base.fontWeight,
        lineHeight = if ("lineHeight" in props) props.number("lineHeight").sp else base.lineHeight,
        letterSpacing = if ("letterSpacing" in props) props.number("letterSpacing").sp else base.letterSpacing,
        textAlign = when (props.string("textAlign")) { "center" -> TextAlign.Center; "end" -> TextAlign.End; "start" -> TextAlign.Start; else -> base.textAlign },
    )
    fun modifier(width: Dp, height: Dp): Modifier {
        fun length(key: String, parent: Dp): Dp? {
            val value = props[key] as? JsonPrimitive ?: return null
            if (!value.isString) return value.float.dp
            if (value.content == "auto") return null
            if (value.content.endsWith('%')) {
                require(parent.value.isFinite()) { "sx.$key percentage requires a bounded parent" }
                return parent * (value.content.dropLast(1).toFloat() / 100f)
            }
            return null
        }
        val minWidth = length("minWidth", width) ?: 0.dp; val maxWidth = length("maxWidth", width) ?: Dp.Infinity
        val minHeight = length("minHeight", height) ?: 0.dp; val maxHeight = length("maxHeight", height) ?: Dp.Infinity
        require(minWidth <= maxWidth && minHeight <= maxHeight) { "Contradictory sx dimensions" }
        val w = length("width", width)?.coerceIn(minWidth, maxWidth)
        val h = length("height", height)?.coerceIn(minHeight, maxHeight)
        var modifier = Modifier.absolutePadding(left = props.number("marginLeft", props.number("margin")).dp, top = props.number("marginTop", props.number("margin")).dp,
            right = props.number("marginRight", props.number("margin")).dp, bottom = props.number("marginBottom", props.number("margin")).dp)
            .widthIn(minWidth, maxWidth).heightIn(minHeight, maxHeight)
        w?.let { modifier = modifier.width(it) }; h?.let { modifier = modifier.height(it) }
        if ("opacity" in props) modifier = modifier.alpha(props.number("opacity"))
        if ("boxShadow" in props) modifier = modifier.shadow(props.number("boxShadow").dp, shape, clip = false)
        if ("borderRadius" in props) modifier = modifier.clip(shape)
        if ("backgroundColor" in props) modifier = modifier.background(background, shape)
        if ("borderWidth" in props) modifier = modifier.border(props.number("borderWidth").dp, pluginColor(props.string("borderColor"), colors, colors.outline), shape)
        return modifier.absolutePadding(left = props["paddingLeft"]?.let { props.number("paddingLeft").dp } ?: spacing("padding"),
            top = props["paddingTop"]?.let { props.number("paddingTop").dp } ?: spacing("padding"),
            right = props["paddingRight"]?.let { props.number("paddingRight").dp } ?: spacing("padding"),
            bottom = props["paddingBottom"]?.let { props.number("paddingBottom").dp } ?: spacing("padding"))
    }
}
