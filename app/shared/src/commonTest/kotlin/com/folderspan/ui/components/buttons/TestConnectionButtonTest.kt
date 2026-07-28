package com.folderspan.ui.components.buttons

import com.folderspan.test.ChineseLocalizationTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestConnectionButtonTest : ChineseLocalizationTest() {
    @Test
    fun contentStateUsesIdleTextWhenNotTesting() {
        val state = testConnectionButtonContentState(isTesting = false)

        assertEquals("测试连接", state.text)
        assertFalse(state.showProgress)
    }

    @Test
    fun contentStateUsesTestingTextAndProgressWhenTesting() {
        val state = testConnectionButtonContentState(isTesting = true)

        assertEquals("测试中…", state.text)
        assertTrue(state.showProgress)
    }
}
