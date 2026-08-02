package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.download.normalizeWebRtcBrowserZipEntryPathOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WebRtcBrowserZipEntryPathTest {
    @Test
    fun canonicalRelativeArchivePathsAreAccepted() {
        assertEquals(
            "folder/nested/file.txt",
            normalizeWebRtcBrowserZipEntryPathOrNull("folder\\nested/file.txt"),
        )
        assertEquals("", normalizeWebRtcBrowserZipEntryPathOrNull("", allowEmpty = true))
    }

    @Test
    fun traversalAndAbsoluteArchivePathsAreRejected() {
        assertNull(normalizeWebRtcBrowserZipEntryPathOrNull("../escape.txt"))
        assertNull(normalizeWebRtcBrowserZipEntryPathOrNull("folder/../escape.txt"))
        assertNull(normalizeWebRtcBrowserZipEntryPathOrNull("folder/./file.txt"))
        assertNull(normalizeWebRtcBrowserZipEntryPathOrNull("/absolute/file.txt"))
        assertNull(normalizeWebRtcBrowserZipEntryPathOrNull("C:\\absolute\\file.txt"))
        assertNull(normalizeWebRtcBrowserZipEntryPathOrNull("folder//file.txt"))
    }
}
