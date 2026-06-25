package app.filemanager.utils

import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import kotlin.math.abs
import kotlin.math.roundToInt

object DesktopDpiSupport {
    private const val BASELINE_DPI = 96f
    private const val MIN_REASONABLE_DPI = 72
    private const val MAX_REASONABLE_DPI = 768
    private const val MIN_REASONABLE_SCALE = 0.75f
    private const val MAX_REASONABLE_SCALE = 4f
    private const val SCALE_EPSILON = 0.05f
    private const val UI_SCALE_PROPERTY = "sun.java2d.uiScale"

    fun applyDesktopUiScaleProperty(
        uiScalePropertyValue: String? = System.getProperty(UI_SCALE_PROPERTY),
        systemScale: Float? = readSystemScale()
    ) {
        if (!uiScalePropertyValue.isNullOrBlank()) {
            LogKit.i("桌面 UI 缩放: 使用现有 JVM 配置 uiScale=$uiScalePropertyValue")
            return
        }

        LogKit.i("桌面缩放自动检测: scale=${systemScale?.let(::formatScale) ?: "unknown"}")

        val targetScale = systemScale ?: return
        if (!shouldOverrideScale(currentScale = 1f, targetScale = targetScale)) {
            LogKit.i("桌面 UI 缩放: 系统缩放为 ${formatScale(targetScale)}，无需覆盖 JVM 缩放")
            return
        }

        val scaleText = formatScale(targetScale)
        System.setProperty(UI_SCALE_PROPERTY, scaleText)
        LogKit.i("桌面 UI 缩放(自动) 设置为 $scaleText")
    }

    fun readSystemScale(): Float? {
        val osName = System.getProperty("os.name").orEmpty()
        val linuxDetection = LinuxDesktopDpiSupport.detectSystemScale(osName = osName)
        val windowsDetection = WindowsDesktopDpiSupport.detectSystemScale(osName = osName)
        val macDetection = MacDesktopDpiSupport.detectSystemScale(osName = osName)
        val transformScale = readGraphicsTransformScale()
        val screenDpi = readScreenDpi()
        val dpiScale = screenDpi?.let(::scaleFromDpi)
        val platformScale = linuxDetection?.selectedScale
            ?: windowsDetection?.selectedScale
            ?: macDetection?.selectedScale
        val systemScale = platformScale ?: selectSystemScale(
            transformScale = transformScale,
            dpiScale = dpiScale
        )

        val platformFields = linuxDetection?.asLogFields()
            ?: windowsDetection?.asLogFields()
            ?: macDetection?.asLogFields()
            ?: "platform=unsupported"
        LogKit.i(
            "桌面缩放检测: os=$osName, $platformFields, " +
                "transform=${transformScale?.let(::formatScale) ?: "unknown"}, " +
                "dpi=${screenDpi ?: "unknown"}, dpiScale=${dpiScale?.let(::formatScale) ?: "unknown"}, " +
                "selected=${systemScale?.let(::formatScale) ?: "unknown"}"
        )
        return systemScale
    }

    fun readSystemScaleOrDefault(): Float {
        return readSystemScale() ?: 1f
    }

    fun readScreenDpi(): Int? {
        return runCatching { Toolkit.getDefaultToolkit().screenResolution }
            .getOrNull()
            ?.takeIf { item -> item in MIN_REASONABLE_DPI..MAX_REASONABLE_DPI }
    }

    fun resolveDensityOverride(
        currentDensity: Float,
        systemScale: Float? = readSystemScale(),
        osName: String = System.getProperty("os.name").orEmpty()
    ): Float? {
        LogKit.i(
            "Compose 缩放检测: os=$osName, current=${formatScale(currentDensity)}, target=${systemScale?.let(::formatScale) ?: "unknown"}"
        )

        val targetScale = systemScale ?: return null
        if (!shouldOverrideScale(currentScale = currentDensity, targetScale = targetScale)) {
            LogKit.i("Compose 缩放检测: 当前无需覆盖 density")
            return null
        }
        return targetScale
    }

    internal fun selectSystemScale(transformScale: Float?, dpiScale: Float?): Float? {
        return transformScale
            ?.takeIf { scale -> shouldOverrideScale(currentScale = 1f, targetScale = scale) }
            ?: dpiScale
            ?: transformScale
    }

    internal fun readGraphicsTransformScale(): Float? {
        return runCatching {
            val configuration = GraphicsEnvironment
                .getLocalGraphicsEnvironment()
                .defaultScreenDevice
                .defaultConfiguration
            val scaleX = configuration.defaultTransform.scaleX.toFloat()
            val scaleY = configuration.defaultTransform.scaleY.toFloat()
            sanitizeScale(maxOf(scaleX, scaleY))
        }.getOrNull()
    }

    internal fun scaleFromDpi(screenDpi: Int): Float? {
        return scaleFromRawDpi(screenDpi.toFloat())
    }

    internal fun scaleFromRawDpi(screenDpi: Float): Float? {
        if (!screenDpi.isFinite()) return null
        if (screenDpi < MIN_REASONABLE_DPI || screenDpi > MAX_REASONABLE_DPI) return null
        return sanitizeScale(screenDpi / BASELINE_DPI)
    }

    internal fun sanitizeScale(scale: Float): Float? {
        if (!scale.isFinite()) return null
        val normalized = normalizeScale(scale)
        return normalized.takeIf { item -> item in MIN_REASONABLE_SCALE..MAX_REASONABLE_SCALE }
    }

    internal fun shouldOverrideScale(currentScale: Float, targetScale: Float): Boolean {
        if (!currentScale.isFinite() || !targetScale.isFinite()) return false
        return abs(targetScale - 1f) > SCALE_EPSILON && abs(targetScale - currentScale) > SCALE_EPSILON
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

    internal fun isLinuxOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean {
        return osName.contains("linux", ignoreCase = true)
    }

    internal fun isWindowsOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean {
        return osName.contains("windows", ignoreCase = true)
    }

    internal fun isMacOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean {
        return osName.contains("mac", ignoreCase = true) || osName.contains("darwin", ignoreCase = true)
    }

    private fun normalizeScale(scale: Float): Float {
        return (scale * 100f).roundToInt() / 100f
    }
}
