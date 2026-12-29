package com.folderspan.ui.state.settings

import strings.AppStrings

/**
 * 主题模式设置
 */
enum class ThemeMode {
    System, Light, Dark;

    val title: String
        get() = when (this) {
            System -> AppStrings.language_system_title
            Light -> AppStrings.ui_light_mode
            Dark -> AppStrings.ui_dark_mode
        }

    val description: String
        get() = when (this) {
            System -> AppStrings.ui_automatically_switch_light_dark_themes_based_system_appearance
            Light -> AppStrings.ui_always_use_light_theme
            Dark -> AppStrings.ui_always_use_dark_theme
        }
}

/**
 * 安全解析字符串到 [ThemeMode]
 */
fun String?.toThemeMode(default: ThemeMode = ThemeMode.System): ThemeMode {
    return runCatching { ThemeMode.valueOf(this ?: default.name) }.getOrElse { default }
}
