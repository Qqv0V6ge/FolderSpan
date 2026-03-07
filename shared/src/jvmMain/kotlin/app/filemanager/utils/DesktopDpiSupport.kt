package app.filemanager.utils

import java.awt.Toolkit
import kotlin.math.abs
import kotlin.math.roundToInt

object DesktopDpiSupport {
    const val FORCED_SCALE = 1f
    private const val SCALE_EPSILON = 0.05f
    private const val UI_SCALE_PROPERTY = "sun.java2d.uiScale"

    fun applyDesktopUiScaleProperty(
        uiScalePropertyValue: String? = System.getProperty(UI_SCALE_PROPERTY)
    ) {
        val forcedScaleText = formatScale(FORCED_SCALE)
        System.setProperty(UI_SCALE_PROPERTY, forcedScaleText)

        if (uiScalePropertyValue.isNullOrBlank()) {
            LogKit.i("桌面 UI 缩放(强制) 设置为 $forcedScaleText")
        } else {
            LogKit.i("桌面 UI 缩放(强制) 覆盖 $uiScalePropertyValue -> $forcedScaleText")
        }
    }

    fun readScreenDpi(): Int? {
        return runCatching { Toolkit.getDefaultToolkit().screenResolution }.getOrNull()
    }

    fun resolveDensityOverride(
        currentDensity: Float,
        screenDpi: Int? = null,
        osName: String = System.getProperty("os.name").orEmpty()
    ): Float? {
        val detectedDpi = screenDpi ?: readScreenDpi()
        LogKit.i(
            "Compose 缩放检测: os=$osName, dpi=${detectedDpi ?: "unknown"}, current=${formatScale(currentDensity)}, target=${formatScale(FORCED_SCALE)}"
        )

        if (!shouldOverrideScale(currentScale = currentDensity, targetScale = FORCED_SCALE)) {
            LogKit.i("Compose 缩放检测: 当前无需覆盖 density")
            return null
        }
        return FORCED_SCALE
    }

    internal fun shouldOverrideScale(currentScale: Float, targetScale: Float): Boolean {
        if (!currentScale.isFinite() || !targetScale.isFinite()) return false
        return abs(targetScale - currentScale) > SCALE_EPSILON
    }

    internal fun formatScale(scale: Float): String {
        val normalized = normalizeScale(scale)
        val rounded = normalized.roundToInt().toFloat()
        return if (abs(normalized - rounded) <= 0.001f) {
            rounded.roundToInt().toString()
        } else {
            normalized.toString()
        }
    }

    private fun normalizeScale(scale: Float): Float {
        return (scale * 100f).roundToInt() / 100f
    }
}
