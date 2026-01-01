package app.filemanager.ui.state.settings

/**
 * 主题模式设置
 */
enum class ThemeMode(
    val title: String,
    val description: String
) {
    System("跟随系统", "根据系统外观自动切换浅色/深色主题"),
    Light("浅色模式", "始终使用浅色主题"),
    Dark("深色模式", "始终使用深色主题")
}

/**
 * 安全解析字符串到 [ThemeMode]
 */
fun String?.toThemeMode(default: ThemeMode = ThemeMode.System): ThemeMode {
    return runCatching { ThemeMode.valueOf(this ?: default.name) }.getOrElse { default }
}
