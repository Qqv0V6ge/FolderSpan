package com.folderspan

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assume.assumeTrue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopPluginWindowControllerTest {
    private val installed = PluginWindowTarget("org.example.tool", "main")

    @BeforeTest
    fun requirePluginModule() {
        assumeTrue("Requires the optional plugin module", runCatching { Class.forName("com.folderspan.plugin.PluginRuntimeManager") }.isSuccess)
    }

    @AfterTest
    fun closeWindows() = closeAllDesktopPluginWindows()

    @Test
    fun differentEntriesCoexistAndReopeningAnEntryOnlyRequestsFocus() {
        assertTrue(openStandalonePluginPage(installed))
        val anotherPage = installed.copy(pageId = "inspector")
        val anotherPlugin = installed.copy(pluginId = "org.example.other")
        assertTrue(openStandalonePluginPage(anotherPage))
        assertTrue(openStandalonePluginPage(anotherPlugin))
        val initial = desktopPluginWindows.value
        assertEquals(listOf(installed, anotherPage, anotherPlugin), initial.map { it.target })

        assertTrue(openStandalonePluginPage(installed))
        val reopened = desktopPluginWindows.value
        assertEquals(initial.map { it.instanceId }, reopened.map { it.instanceId })
        assertEquals(listOf(1L, 0L, 0L), reopened.map { it.focusRequests })
    }

    @Test
    fun closingAndReopeningGetsFreshWindowStateAndIgnoresStaleClose() {
        assertTrue(openStandalonePluginPage(installed))
        val old = desktopPluginWindows.value.single()
        assertTrue(openStandalonePluginPage(installed))
        closeStandalonePluginPage(installed)
        assertTrue(desktopPluginWindows.value.isEmpty())

        assertTrue(openStandalonePluginPage(installed))
        val fresh = desktopPluginWindows.value.single()
        assertNotEquals(old.instanceId, fresh.instanceId)
        assertEquals(0L, fresh.focusRequests)
        assertEquals(DpSize(960.dp, 680.dp), desktopPluginInitialWindowSize(1f))
        assertEquals(DpSize(1440.dp, 1020.dp), desktopPluginInitialWindowSize(1.5f))
        closeDesktopPluginWindow(old)
        assertEquals(listOf(fresh), desktopPluginWindows.value)
        closeDesktopPluginWindow(fresh)
        assertTrue(desktopPluginWindows.value.isEmpty())
    }

    @Test
    fun closeProjectOnlyRemovesWindowsForThatExactProject() {
        assertTrue(openStandalonePluginPage(installed))
        val dev = installed.copy(projectId = "dev")
        val otherDev = installed.copy(projectId = "dev-next")
        assertTrue(openStandalonePluginPage(dev))
        assertTrue(openStandalonePluginPage(dev.copy(pageId = "inspector")))
        assertTrue(openStandalonePluginPage(otherDev))

        closeStandalonePluginProject("dev")
        assertEquals(listOf(installed, otherDev), desktopPluginWindows.value.map { it.target })
        closeAllDesktopPluginWindows()
        assertTrue(desktopPluginWindows.value.isEmpty())
    }
}
