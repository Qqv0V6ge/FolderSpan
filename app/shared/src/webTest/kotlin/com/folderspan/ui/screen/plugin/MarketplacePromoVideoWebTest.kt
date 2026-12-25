package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MarketplacePromoVideoWebTest {
    @Test
    fun remoteVideoChecksBrowserSupportWithoutWaitingForTheFilePicker() = runComposeUiTest {
        var firstResult: Boolean? = null
        setContent {
            val media = pluginVideoPreviewMedia(requireLocalFiles = false)
            SideEffect { if (firstResult == null) firstResult = media != null }
        }
        runOnIdle { assertTrue(firstResult == true) }
    }
}
