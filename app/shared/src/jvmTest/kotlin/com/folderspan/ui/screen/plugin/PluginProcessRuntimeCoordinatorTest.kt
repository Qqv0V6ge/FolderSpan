package com.folderspan.ui.screen.plugin

import com.folderspan.PluginWindowTarget
import com.folderspan.plugin.PluginDevelopmentOpenPage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PluginProcessRuntimeCoordinatorTest {
    @Test
    fun waitsForConsentAndKeepsRuntimeUntilProcessShutdown() = runTest {
        val consent = MutableStateFlow(false)
        val foreground = mutableListOf<Boolean>()
        var starts = 0
        var stops = 0
        val coordinator = PluginProcessRuntimeCoordinator(backgroundScope, consent) { active, ready ->
            starts++
            ready()
            try {
                active.collect { foreground += it }
            } finally {
                stops++
            }
        }

        coordinator.ensureStarted()
        coordinator.ensureStarted()
        coordinator.setHostForeground("main", true)
        runCurrent()
        assertEquals(0, starts)
        consent.value = true
        runCurrent()
        assertEquals(1, starts)
        assertEquals(listOf(true), foreground)

        coordinator.setHostForeground("standalone", true)
        coordinator.removeHost("main")
        runCurrent()
        assertEquals(listOf(true), foreground)
        coordinator.removeHost("standalone")
        runCurrent()
        assertEquals(listOf(true, false), foreground)
        assertEquals(0, stops)

        coordinator.shutdown()
        coordinator.ensureStarted()
        runCurrent()
        assertEquals(1, starts)
        assertEquals(1, stops)
    }

    @Test
    fun blockedDevelopmentWindowCanBeRetriedFromAUserGesture() {
        val pages = PendingPluginDevelopmentPages()
        val page = PluginDevelopmentOpenPage("project", "plugin", "page")
        val previous = PluginWindowLaunchDispatcher.openOverride
        try {
            PluginWindowLaunchDispatcher.openOverride = { false }
            assertFalse(pages.open(page))
            assertEquals(mapOf("project" to page), pages.pages.value)
            PluginWindowLaunchDispatcher.openOverride = {
                assertEquals(PluginWindowTarget("plugin", "page", "project"), it)
                true
            }
            assertTrue(pages.open(page))
            assertTrue(pages.pages.value.isEmpty())
        } finally {
            PluginWindowLaunchDispatcher.openOverride = previous
        }
    }
}
