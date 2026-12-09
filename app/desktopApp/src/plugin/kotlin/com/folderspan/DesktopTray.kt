package com.folderspan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import com.folderspan.ui.tray.FolderSpanTrayIconFiles
import dev.nucleusframework.tray.Tray
import dev.nucleusframework.tray.menu.KeyShortcut
import dev.nucleusframework.tray.menu.TrayMenuBuilder
import dev.nucleusframework.tray.utils.IconRenderProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal typealias DesktopTrayMenu = TrayMenuBuilder
internal typealias DesktopTrayIconRenderProperties = IconRenderProperties

@Composable
internal fun desktopTrayAvailable(): Boolean {
    val linux = System.getProperty("os.name").startsWith("Linux", ignoreCase = true)
    val available by produceState(initialValue = !linux) {
        if (linux) value = withContext(Dispatchers.IO) { hasLinuxStatusNotifierHost() }
    }
    return available
}

@Suppress("DEPRECATION")
@Composable
internal fun DesktopTray(icon: FolderSpanTrayIconFiles, open: () -> Unit, menu: DesktopTrayMenu.() -> Unit) {
    val scope = rememberCoroutineScope()
    Tray(
        iconPath = icon.iconPath,
        windowsIconPath = icon.windowsIconPath,
        tooltip = "FolderSpan",
        primaryAction = open,
        menuContent = { TaoTrayMenu(this, scope).menu() },
    )
}

// Nucleus dispatches menu clicks from native workers, not the Compose event loop.
private class TaoTrayMenu(
    private val menu: TrayMenuBuilder,
    private val scope: CoroutineScope,
) : TrayMenuBuilder by menu {
    override fun Item(label: String, isEnabled: Boolean, shortcut: KeyShortcut?, onClick: () -> Unit) =
        menu.Item(label, isEnabled, shortcut) { scope.launch { onClick() } }

    override fun CheckableItem(
        label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit,
        isEnabled: Boolean, shortcut: KeyShortcut?,
    ) = menu.CheckableItem(label, checked, { checkedNow -> scope.launch { onCheckedChange(checkedNow) } }, isEnabled, shortcut)

    override fun SubMenu(label: String, isEnabled: Boolean, submenuContent: (TrayMenuBuilder.() -> Unit)?) =
        menu.SubMenu(label, isEnabled) { submenuContent?.invoke(TaoTrayMenu(this, scope)) }

    override fun dispose() = Unit // Composition disposal removes the native icon.
}
