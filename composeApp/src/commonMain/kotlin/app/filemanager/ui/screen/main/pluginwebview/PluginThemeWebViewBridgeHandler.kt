package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.ui.state.main.ToolboxPluginState
import app.filemanager.ui.state.main.ColorSchemes
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.ui.theme.toSerializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private object PluginThemeBridgeState : KoinComponent {
    val mainState: MainState by inject()
    val pluginState: ToolboxPluginState by inject()
}

internal suspend fun handleThemeRequest(
    sessionContext: PluginWebViewSessionContext?,
    request: PluginBridgeRequest,
): PluginBridgeResponse {
    ensureBridgeCapability(sessionContext, PluginBridgeCapability.Theme, PluginThemeBridgeState.pluginState)
    val schemes =
        PluginThemeBridgeState.mainState.currentColorSchemes.value
            ?: ColorSchemes(
                light = getDefaultColorScheme(isDark = false),
                dark = getDefaultColorScheme(isDark = true),
            )
    val isDarkTheme = PluginThemeBridgeState.mainState.currentDarkTheme.value

    return when (request.action) {
        "getLightTheme" -> colorSchemeResponse(schemes.light.toSerializable())
        "getDarkTheme" -> colorSchemeResponse(schemes.dark.toSerializable())
        "getCurrentTheme" -> colorSchemeResponse(
            if (isDarkTheme) schemes.dark.toSerializable() else schemes.light.toSerializable(),
        )
        "getCurrentThemeMode" -> stringResponse(if (isDarkTheme) "dark" else "light")
        else -> errorResponse("不支持的 Theme 方法: ${request.action}")
    }
}
