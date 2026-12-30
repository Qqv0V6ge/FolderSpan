package com.folderspan.ui.screen.network

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.network.Network
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NetworkConnectionTestActionTest {
    private class Probe(private val list: suspend () -> Result<List<FileSimpleInfo>>) :
        Network("probe", "/", "FTP", "fixture.invalid", "", "") {
        var closes = 0

        override suspend fun getList(path: String, requestId: String?, batchId: String?): Result<List<FileSimpleInfo>> {
            assertEquals("/", path)
            return list()
        }

        override suspend fun close() {
            yield()
            closes++
        }
    }

    @Test
    fun successClosesBeforeDisplayingResult() = runBlocking {
        val probe = Probe { Result.success(emptyList()) }
        var inspected = false
        val message = testNetworkConnection(probe) {
            assertEquals(0, probe.closes)
            inspected = true
        }
        assertTrue(inspected)
        assertEquals(1, probe.closes)
        assertEquals(AppStrings.ui_connection_successful, message)
    }

    @Test
    fun failedHandshakeClosesWithoutInspection() = runBlocking {
        val probe = Probe { Result.failure(IllegalStateException("TLS failed")) }
        val message = testNetworkConnection(probe) { error("unexpected inspection") }
        assertTrue(message.contains("TLS failed"))
        assertEquals(1, probe.closes)
    }

    @Test
    fun leavingPageCancelsWithoutShowingFailureAndStillCloses() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val probe = Probe {
            started.complete(Unit)
            awaitCancellation()
        }
        val job = launch {
            testNetworkConnection(probe) { error("unexpected inspection") }
            error("cancelled test produced a result")
        }
        started.await()
        job.cancelAndJoin()
        assertEquals(1, probe.closes)
    }
}
