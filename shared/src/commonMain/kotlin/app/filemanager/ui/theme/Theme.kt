package app.filemanager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.filemanager.service.data.SerializableColorScheme
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val lightScheme = lightColorScheme(
    primary = primaryLight,
    onPrimary = onPrimaryLight,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    secondary = secondaryLight,
    onSecondary = onSecondaryLight,
    secondaryContainer = secondaryContainerLight,
    onSecondaryContainer = onSecondaryContainerLight,
    tertiary = tertiaryLight,
    onTertiary = onTertiaryLight,
    tertiaryContainer = tertiaryContainerLight,
    onTertiaryContainer = onTertiaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = backgroundLight,
    onBackground = onBackgroundLight,
    surface = surfaceLight,
    onSurface = onSurfaceLight,
    surfaceVariant = surfaceVariantLight,
    onSurfaceVariant = onSurfaceVariantLight,
    outline = outlineLight,
    outlineVariant = outlineVariantLight,
    scrim = scrimLight,
    inverseSurface = inverseSurfaceLight,
    inverseOnSurface = inverseOnSurfaceLight,
    inversePrimary = inversePrimaryLight,
    surfaceDim = surfaceDimLight,
    surfaceBright = surfaceBrightLight,
    surfaceContainerLowest = surfaceContainerLowestLight,
    surfaceContainerLow = surfaceContainerLowLight,
    surfaceContainer = surfaceContainerLight,
    surfaceContainerHigh = surfaceContainerHighLight,
    surfaceContainerHighest = surfaceContainerHighestLight,
)

private val darkScheme = darkColorScheme(
    primary = primaryDark,
    onPrimary = onPrimaryDark,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    secondary = secondaryDark,
    onSecondary = onSecondaryDark,
    secondaryContainer = secondaryContainerDark,
    onSecondaryContainer = onSecondaryContainerDark,
    tertiary = tertiaryDark,
    onTertiary = onTertiaryDark,
    tertiaryContainer = tertiaryContainerDark,
    onTertiaryContainer = onTertiaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = backgroundDark,
    onBackground = onBackgroundDark,
    surface = surfaceDark,
    onSurface = onSurfaceDark,
    surfaceVariant = surfaceVariantDark,
    onSurfaceVariant = onSurfaceVariantDark,
    outline = outlineDark,
    outlineVariant = outlineVariantDark,
    scrim = scrimDark,
    inverseSurface = inverseSurfaceDark,
    inverseOnSurface = inverseOnSurfaceDark,
    inversePrimary = inversePrimaryDark,
    surfaceDim = surfaceDimDark,
    surfaceBright = surfaceBrightDark,
    surfaceContainerLowest = surfaceContainerLowestDark,
    surfaceContainerLow = surfaceContainerLowDark,
    surfaceContainer = surfaceContainerDark,
    surfaceContainerHigh = surfaceContainerHighDark,
    surfaceContainerHighest = surfaceContainerHighestDark,
)

@Composable
fun FileManagerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = true,
    overrideColorScheme: ColorScheme? = null,
    content: @Composable () -> Unit
) {
    val colorScheme = overrideColorScheme ?: when {
        dynamicColor -> dynamicColorScheme(darkTheme)
        else -> null
    } ?: when {
        darkTheme -> darkScheme
        else -> lightScheme
    }

    SystemAppearance(darkTheme, colorScheme)

    val platformFont = platformFontFamily()
    val typography = platformFont?.let { item ->  Typography.withFontFamily(item) } ?: Typography

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        content = content
    )
}

@Composable
expect fun SystemAppearance(isDark: Boolean, colorScheme: ColorScheme)

@Composable
expect fun dynamicColorScheme(darkTheme: Boolean): ColorScheme?

// ColorScheme 转换函数
fun ColorScheme.toSerializable(): SerializableColorScheme {
    return SerializableColorScheme(
        primary = primary.toArgb().toLong() and 0xFFFFFFFFL,
        onPrimary = onPrimary.toArgb().toLong() and 0xFFFFFFFFL,
        primaryContainer = primaryContainer.toArgb().toLong() and 0xFFFFFFFFL,
        onPrimaryContainer = onPrimaryContainer.toArgb().toLong() and 0xFFFFFFFFL,
        secondary = secondary.toArgb().toLong() and 0xFFFFFFFFL,
        onSecondary = onSecondary.toArgb().toLong() and 0xFFFFFFFFL,
        secondaryContainer = secondaryContainer.toArgb().toLong() and 0xFFFFFFFFL,
        onSecondaryContainer = onSecondaryContainer.toArgb().toLong() and 0xFFFFFFFFL,
        tertiary = tertiary.toArgb().toLong() and 0xFFFFFFFFL,
        onTertiary = onTertiary.toArgb().toLong() and 0xFFFFFFFFL,
        tertiaryContainer = tertiaryContainer.toArgb().toLong() and 0xFFFFFFFFL,
        onTertiaryContainer = onTertiaryContainer.toArgb().toLong() and 0xFFFFFFFFL,
        error = error.toArgb().toLong() and 0xFFFFFFFFL,
        onError = onError.toArgb().toLong() and 0xFFFFFFFFL,
        errorContainer = errorContainer.toArgb().toLong() and 0xFFFFFFFFL,
        onErrorContainer = onErrorContainer.toArgb().toLong() and 0xFFFFFFFFL,
        background = background.toArgb().toLong() and 0xFFFFFFFFL,
        onBackground = onBackground.toArgb().toLong() and 0xFFFFFFFFL,
        surface = surface.toArgb().toLong() and 0xFFFFFFFFL,
        onSurface = onSurface.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceVariant = surfaceVariant.toArgb().toLong() and 0xFFFFFFFFL,
        onSurfaceVariant = onSurfaceVariant.toArgb().toLong() and 0xFFFFFFFFL,
        outline = outline.toArgb().toLong() and 0xFFFFFFFFL,
        outlineVariant = outlineVariant.toArgb().toLong() and 0xFFFFFFFFL,
        scrim = scrim.toArgb().toLong() and 0xFFFFFFFFL,
        inverseSurface = inverseSurface.toArgb().toLong() and 0xFFFFFFFFL,
        inverseOnSurface = inverseOnSurface.toArgb().toLong() and 0xFFFFFFFFL,
        inversePrimary = inversePrimary.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceDim = surfaceDim.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceBright = surfaceBright.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceContainerLowest = surfaceContainerLowest.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceContainerLow = surfaceContainerLow.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceContainer = surfaceContainer.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceContainerHigh = surfaceContainerHigh.toArgb().toLong() and 0xFFFFFFFFL,
        surfaceContainerHighest = surfaceContainerHighest.toArgb().toLong() and 0xFFFFFFFFL
    )
}

fun SerializableColorScheme.toColorScheme(): ColorScheme {
    return lightColorScheme(
        primary = Color(primary.toInt()),
        onPrimary = Color(onPrimary.toInt()),
        primaryContainer = Color(primaryContainer.toInt()),
        onPrimaryContainer = Color(onPrimaryContainer.toInt()),
        secondary = Color(secondary.toInt()),
        onSecondary = Color(onSecondary.toInt()),
        secondaryContainer = Color(secondaryContainer.toInt()),
        onSecondaryContainer = Color(onSecondaryContainer.toInt()),
        tertiary = Color(tertiary.toInt()),
        onTertiary = Color(onTertiary.toInt()),
        tertiaryContainer = Color(tertiaryContainer.toInt()),
        onTertiaryContainer = Color(onTertiaryContainer.toInt()),
        error = Color(error.toInt()),
        onError = Color(onError.toInt()),
        errorContainer = Color(errorContainer.toInt()),
        onErrorContainer = Color(onErrorContainer.toInt()),
        background = Color(background.toInt()),
        onBackground = Color(onBackground.toInt()),
        surface = Color(surface.toInt()),
        onSurface = Color(onSurface.toInt()),
        surfaceVariant = Color(surfaceVariant.toInt()),
        onSurfaceVariant = Color(onSurfaceVariant.toInt()),
        outline = Color(outline.toInt()),
        outlineVariant = Color(outlineVariant.toInt()),
        scrim = Color(scrim.toInt()),
        inverseSurface = Color(inverseSurface.toInt()),
        inverseOnSurface = Color(inverseOnSurface.toInt()),
        inversePrimary = Color(inversePrimary.toInt()),
        surfaceDim = Color(surfaceDim.toInt()),
        surfaceBright = Color(surfaceBright.toInt()),
        surfaceContainerLowest = Color(surfaceContainerLowest.toInt()),
        surfaceContainerLow = Color(surfaceContainerLow.toInt()),
        surfaceContainer = Color(surfaceContainer.toInt()),
        surfaceContainerHigh = Color(surfaceContainerHigh.toInt()),
        surfaceContainerHighest = Color(surfaceContainerHighest.toInt())
    )
}

// 获取默认的 ColorScheme（用于服务端）
fun getDefaultColorScheme(isDark: Boolean): ColorScheme {
    return if (isDark) darkScheme else lightScheme
}

@Serializable
data class WidgetThemeSnapshot(
    @SerialName("updatedAtEpochMs")
    val updatedAtEpochMs: Long,
    @SerialName("themeMode")
    val themeMode: String,
    @SerialName("light")
    val light: SerializableColorScheme,
    @SerialName("dark")
    val dark: SerializableColorScheme,
    @SerialName("typography")
    val typography: WidgetTypographySnapshot? = null
)

@Serializable
data class WidgetTypographySnapshot(
    @SerialName("labelSmallSp")
    val labelSmallSp: Float,
    @SerialName("labelMediumSp")
    val labelMediumSp: Float,
    @SerialName("bodySmallSp")
    val bodySmallSp: Float,
    @SerialName("bodyMediumSp")
    val bodyMediumSp: Float
)

object WidgetThemeRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun read(): WidgetThemeSnapshot? {
        val raw = WidgetThemeStorage.readThemeJson() ?: return null
        return runCatching { json.decodeFromString<WidgetThemeSnapshot>(raw) }.getOrNull()
    }

    fun write(snapshot: WidgetThemeSnapshot) {
        val raw = json.encodeToString(snapshot)
        WidgetThemeStorage.writeThemeJson(raw)
    }

    fun clear() {
        WidgetThemeStorage.clear()
    }
}

expect object WidgetThemeStorage {
    fun readThemeJson(): String?
    fun writeThemeJson(json: String)
    fun clear()
}

@Serializable
data class WidgetSnapshot(
    @SerialName("updatedAtEpochMs")
    val updatedAtEpochMs: Long,
    @SerialName("isScanning")
    val isScanning: Boolean,
    @SerialName("devices")
    val devices: List<WidgetSnapshotDevice>
)

@Serializable
data class WidgetSnapshotDevice(
    @SerialName("id")
    val id: String,
    @SerialName("name")
    val name: String,
    @SerialName("pathSeparator")
    val pathSeparator: String,
    @SerialName("host")
    val host: String,
    @SerialName("port")
    val port: Int,
    @SerialName("type")
    val type: String,
    @SerialName("connectType")
    val connectType: String,
    @SerialName("transportType")
    val transportType: String = "Http"
)
