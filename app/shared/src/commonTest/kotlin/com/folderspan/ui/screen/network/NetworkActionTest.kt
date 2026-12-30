package com.folderspan.ui.screen.network

import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetworkActionTest {
    @Test
    fun saveCanBeRetriedWhileTheFailureIsVisible() = runTest {
        val snackbar = SnackbarHostState()
        val first = launchNetworkAction(snackbar) { error("Save failed") }
        yield()
        val message = checkNotNull(snackbar.currentSnackbarData)
        assertEquals("Save failed", message.visuals.message)

        var saved = false
        launchNetworkAction(snackbar) { saved = true }.join()
        assertTrue(saved)
        message.dismiss()
        first.join()
    }

    @Test
    fun leavingTheFormDoesNotShowAnError() = runTest {
        val snackbar = SnackbarHostState()
        val job = launchNetworkAction(snackbar) { throw CancellationException() }
        job.join()
        assertTrue(job.isCancelled)
        assertNull(snackbar.currentSnackbarData)
    }
}
