package com.folderspan.ui.screen.plugin

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginSystemShareTest {
    @Test
    fun androidRejectsInvalidTextAndNeverCreatesAFile() = runBlocking {
        assertTrue(PluginSystemShare.textSupported)
        assertFalse(PluginSystemShare.fileSupported)
        assertEquals("failed", PluginSystemShare.shareText(" "))
        assertEquals("unsupported", PluginSystemShare.shareFile("report.txt", byteArrayOf(1)))
    }
}
