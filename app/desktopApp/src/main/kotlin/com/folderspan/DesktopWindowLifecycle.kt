package com.folderspan

internal enum class DesktopCloseEvent { MainWindowClosed, PluginWindowsChanged, TrayExit }

internal enum class DesktopCloseAction { KeepRunning, HideMainWindow, ExitApplication }

internal fun desktopCloseAction(
    event: DesktopCloseEvent,
    isTraySupported: Boolean,
    isMainWindowVisible: Boolean,
    openPluginWindowCount: Int,
): DesktopCloseAction {
    val canRunWithoutMainWindow = isTraySupported || openPluginWindowCount > 0
    return when (event) {
        DesktopCloseEvent.MainWindowClosed ->
            if (canRunWithoutMainWindow) DesktopCloseAction.HideMainWindow else DesktopCloseAction.ExitApplication
        DesktopCloseEvent.PluginWindowsChanged ->
            if (isMainWindowVisible || canRunWithoutMainWindow) DesktopCloseAction.KeepRunning else DesktopCloseAction.ExitApplication
        DesktopCloseEvent.TrayExit -> DesktopCloseAction.ExitApplication
    }
}
