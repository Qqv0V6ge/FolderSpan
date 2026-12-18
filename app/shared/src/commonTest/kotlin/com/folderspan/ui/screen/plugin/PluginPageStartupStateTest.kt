package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginRunState
import com.folderspan.plugin.PluginLicenseFailure
import com.folderspan.ui.components.pagestate.PageViewState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PluginPageStartupStateTest {
    @Test
    fun authorizationRejectionWinsOverOldContentAndFirstFrameLoading() {
        for (reason in PluginLicenseFailure.entries) {
            val blocked = PluginRunState("blocked", authorizationFailure = reason)
            for (hasTree in listOf(false, true)) {
                assertIs<PageViewState.Error>(pluginPageViewState(true, null, null, blocked, true, hasTree), reason.code)
            }
        }
    }

    @Test
    fun aRunningRuntimeWaitsForItsFirstPageFrame() {
        for (phase in listOf(null, "starting", "running")) {
            assertEquals(PageViewState.Loading, pluginPageViewState(true, null, null,
                phase?.let(::PluginRunState), awaitingFirstFrame = true, hasTree = false))
        }
        assertIs<PageViewState.Empty>(pluginPageViewState(true, null, null, PluginRunState("running"), false, false))
        assertEquals(PageViewState.Content, pluginPageViewState(true, null, null, PluginRunState("running"), true, true))
    }

    @Test
    fun knownFailuresAndDisabledPluginsDoNotWaitForTheFirstFrame() {
        assertIs<PageViewState.Empty>(pluginPageViewState(false, null, null, PluginRunState("starting"), true, false))
        assertIs<PageViewState.Error>(pluginPageViewState(true, "unavailable", null, null, true, false))
        assertIs<PageViewState.Error>(pluginPageViewState(true, null, "open failed", PluginRunState("running"), true, false))
        assertIs<PageViewState.Error>(pluginPageViewState(true, null, null, PluginRunState("crashed"), true, false))
        assertIs<PageViewState.Error>(pluginPageViewState(true, null, null, PluginRunState("stopped"), true, false))
    }
}
