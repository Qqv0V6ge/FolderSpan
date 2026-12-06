package com.folderspan

import com.folderspan.DesktopCloseAction.*
import com.folderspan.DesktopCloseEvent.*
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopWindowLifecycleTest {
    @Test
    fun trayKeepsProcessAliveEvenAfterMainAndAllPluginsClose() {
        assertEquals(HideMainWindow, desktopCloseAction(MainWindowClosed, true, true, 2))
        assertEquals(HideMainWindow, desktopCloseAction(MainWindowClosed, true, true, 0))
        assertEquals(KeepRunning, desktopCloseAction(PluginWindowsChanged, true, false, 0))
        assertEquals(ExitApplication, desktopCloseAction(TrayExit, true, false, 2))
    }

    @Test
    fun withoutTrayClosingMainHidesItUntilLastPluginWindowCloses() {
        assertEquals(HideMainWindow, desktopCloseAction(MainWindowClosed, false, true, 2))
        assertEquals(KeepRunning, desktopCloseAction(PluginWindowsChanged, false, false, 1))
        assertEquals(ExitApplication, desktopCloseAction(PluginWindowsChanged, false, false, 0))
    }

    @Test
    fun withoutTrayOnlyClosingMainExitsWhenNoPluginWindowsRemain() {
        assertEquals(KeepRunning, desktopCloseAction(PluginWindowsChanged, false, true, 0))
        assertEquals(ExitApplication, desktopCloseAction(MainWindowClosed, false, true, 0))
    }
}
