package app.filemanager.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeContent
import com.materialkolor.scheme.SchemeTonalSpot

private const val HEX_ALPHA_LENGTH = 8
private const val HEX_RGB_LENGTH = 6

/**
 * 将十六进制颜色字符串解析为 [Color]。支持 #RRGGBB 与 #AARRGGBB。
 */
fun parseHexColor(value: String?): Color? {
    if (value.isNullOrBlank()) return null
    val normalized = value.trim().removePrefix("#")
    val hexLength = normalized.length
    val longValue = normalized.toLongOrNull(16) ?: return null
    val argb = when (hexLength) {
        HEX_RGB_LENGTH -> 0xFF000000 or longValue
        HEX_ALPHA_LENGTH -> longValue
        else -> return null
    }
    return Color(argb.toInt())
}

/**
 * 自定义配色设置，使用单一种子颜色生成完整的 Material 3 调色板。
 *
 * @param seed 主题种子色
 * @param contentBased 是否基于内容生成（对应 Material You Content 方案）
 */
data class CustomColorScheme(
    val seed: Color,
    val contentBased: Boolean = false
)

/**
 * 使用 Material 3 Tonal Palette 算法生成符合规范的配色。
 */
fun ColorScheme.withCustomColors(
    customColors: CustomColorScheme,
    darkTheme: Boolean
): ColorScheme {
    val argb = customColors.seed.toArgb()
    val seedHct = Hct.fromInt(argb)
    val scheme: DynamicScheme = if (customColors.contentBased) {
        SchemeContent(seedHct, darkTheme, contrastLevel = 0.0)
    } else {
        SchemeTonalSpot(seedHct, darkTheme, contrastLevel = 0.0)
    }
    val tokens = MaterialDynamicColors()

    fun toColor(role: (MaterialDynamicColors) -> DynamicColor): Color {
        return role(tokens).getArgb(scheme).let { Color(it) }
    }

    return copy(
        primary = toColor { it.primary() },
        onPrimary = toColor { it.onPrimary() },
        primaryContainer = toColor { it.primaryContainer() },
        onPrimaryContainer = toColor { it.onPrimaryContainer() },
        inversePrimary = toColor { it.inversePrimary() },
        secondary = toColor { it.secondary() },
        onSecondary = toColor { it.onSecondary() },
        secondaryContainer = toColor { it.secondaryContainer() },
        onSecondaryContainer = toColor { it.onSecondaryContainer() },
        tertiary = toColor { it.tertiary() },
        onTertiary = toColor { it.onTertiary() },
        tertiaryContainer = toColor { it.tertiaryContainer() },
        onTertiaryContainer = toColor { it.onTertiaryContainer() },
        background = toColor { it.background() },
        onBackground = toColor { it.onBackground() },
        surface = toColor { it.surface() },
        onSurface = toColor { it.onSurface() },
        surfaceVariant = toColor { it.surfaceVariant() },
        onSurfaceVariant = toColor { it.onSurfaceVariant() },
        surfaceTint = toColor { it.surfaceTint() },
        inverseSurface = toColor { it.inverseSurface() },
        inverseOnSurface = toColor { it.inverseOnSurface() },
        error = toColor { it.error() },
        onError = toColor { it.onError() },
        errorContainer = toColor { it.errorContainer() },
        onErrorContainer = toColor { it.onErrorContainer() },
        outline = toColor { it.outline() },
        outlineVariant = toColor { it.outlineVariant() },
        scrim = toColor { it.scrim() },
        surfaceBright = toColor { it.surfaceBright() },
        surfaceDim = toColor { it.surfaceDim() },
        surfaceContainerLowest = toColor { it.surfaceContainerLowest() },
        surfaceContainerLow = toColor { it.surfaceContainerLow() },
        surfaceContainer = toColor { it.surfaceContainer() },
        surfaceContainerHigh = toColor { it.surfaceContainerHigh() },
        surfaceContainerHighest = toColor { it.surfaceContainerHighest() },
        primaryFixed = toColor { it.primaryFixed() },
        primaryFixedDim = toColor { it.primaryFixedDim() },
        onPrimaryFixed = toColor { it.onPrimaryFixed() },
        onPrimaryFixedVariant = toColor { it.onPrimaryFixedVariant() },
        secondaryFixed = toColor { it.secondaryFixed() },
        secondaryFixedDim = toColor { it.secondaryFixedDim() },
        onSecondaryFixed = toColor { it.onSecondaryFixed() },
        onSecondaryFixedVariant = toColor { it.onSecondaryFixedVariant() },
        tertiaryFixed = toColor { it.tertiaryFixed() },
        tertiaryFixedDim = toColor { it.tertiaryFixedDim() },
        onTertiaryFixed = toColor { it.onTertiaryFixed() },
        onTertiaryFixedVariant = toColor { it.onTertiaryFixedVariant() },
    )
}
