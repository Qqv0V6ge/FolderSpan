package com.folderspan.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopShutdownTest {
    @Test
    fun waitingForBlockedFinalizerIsBounded() = runTest {
        val release = CompletableDeferred<Unit>()
        val service = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { release.await() }
            }
        }
        try {
            assertFalse(stopDesktopRuntime(service, timeoutMillis = 100))
            assertTrue(service.isCancelled)
        } finally {
            release.complete(Unit)
        }
        assertTrue(stopDesktopRuntime(service))
    }
}
