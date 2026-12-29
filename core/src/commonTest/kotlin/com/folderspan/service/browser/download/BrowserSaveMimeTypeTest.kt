package com.folderspan.service.browser.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowserSaveMimeTypeTest {
    @Test
    fun onlyValidMediaTypesReachTheBrowserPicker() {
        assertEquals("text/plain", browserSaveMimeType("text/plain; charset=utf-8"))
        assertEquals("application/vnd.folderspan+json", browserSaveMimeType("application/vnd.folderspan+json"))
        assertNull(browserSaveMimeType(".txt"))
        assertNull(browserSaveMimeType("text/"))
        assertNull(browserSaveMimeType("text/*"))
        assertNull(browserSaveMimeType(null))
    }
}
