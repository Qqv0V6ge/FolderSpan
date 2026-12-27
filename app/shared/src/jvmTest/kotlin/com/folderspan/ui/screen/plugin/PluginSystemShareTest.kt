package com.folderspan.ui.screen.plugin

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PluginSystemShareTest {
    @Test
    fun desktopDoesNotFallBackToOpeningOrCopying() = runBlocking {
        assertFalse(PluginSystemShare.textSupported)
        assertFalse(PluginSystemShare.fileSupported)
        assertEquals("unsupported", PluginSystemShare.shareText("hello"))
        assertEquals("unsupported", PluginSystemShare.shareFile("report.txt", byteArrayOf(1)))
    }
}
