package com.folderspan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.window.ApplicationScope
import com.folderspan.ui.tray.FolderSpanTrayIconFiles
import com.kdroid.composetray.menu.api.TrayMenuBuilder
import com.kdroid.composetray.tray.api.Tray
import com.kdroid.composetray.utils.IconRenderProperties

internal typealias DesktopTrayMenu = TrayMenuBuilder
internal typealias DesktopTrayIconRenderProperties = IconRenderProperties
internal val LocalDesktopAwtApplicationScope = staticCompositionLocalOf<ApplicationScope> { error("AWT application scope missing") }

@Suppress("DEPRECATION")
@Composable
internal fun DesktopTray(icon: FolderSpanTrayIconFiles, open: () -> Unit, menu: DesktopTrayMenu.() -> Unit) {
    with(LocalDesktopAwtApplicationScope.current) {
        Tray(iconPath = icon.iconPath, windowsIconPath = icon.windowsIconPath, tooltip = "FolderSpan", primaryAction = open, menuContent = menu)
    }
}
