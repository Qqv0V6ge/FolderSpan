package com.folderspan.service.webui

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WebUiRememberedLoginTest {
    @Test
    fun replacesAndForgetsTheKeyWithoutSendingLogoutToTheSameWindow() = runTest {
        assertNull(WebUiRememberedLogin.read())
        var notifications = 0
        val stop = WebUiRememberedLogin.listenLogout { notifications++ }
        try {
            WebUiRememberedLogin.save("test-first")
            assertEquals("test-first", WebUiRememberedLogin.read())
            WebUiRememberedLogin.save("test-second")
            assertEquals("test-second", WebUiRememberedLogin.read())
        } finally {
            try {
                WebUiRememberedLogin.clear()
            } finally {
                stop()
            }
        }
        assertNull(WebUiRememberedLogin.read())
        assertEquals(0, notifications)
    }
}
