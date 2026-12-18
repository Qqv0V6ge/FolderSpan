package com.folderspan.ui.components.appbar

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PathSwitchDirectoryDispatchTest {
    @Test
    fun directoryEnumerationDoesNotBlockTheEventDispatchThread() = runComposeUiTest {
        val onEventThread = AtomicReference<Boolean?>()
        setContent {
            MaterialTheme {
                PathSwitchContainer("acceptance", "/", false, emptyList(), {
                    onEventThread.set(SwingUtilities.isEventDispatchThread())
                    Result.success(emptyList())
                }, onClick = {}, onSelected = {})
            }
        }
        waitUntil(timeoutMillis = 5_000) { onEventThread.get() != null }
        assertEquals(false, onEventThread.get())
    }
}
